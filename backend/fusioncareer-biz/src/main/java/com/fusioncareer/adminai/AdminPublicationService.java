package com.fusioncareer.adminai;

import com.fusioncareer.dto.req.JobPostRequest;
import com.fusioncareer.entity.JobPostEntity;
import com.fusioncareer.enums.JobPostStatus;
import com.fusioncareer.service.JobPostService;
import java.sql.Timestamp;
import java.time.*;
import java.util.*;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronizationManager;

@Service
@RequiredArgsConstructor
public class AdminPublicationService {
  private final AdminStore db;
  private final AdminAiProperties config;
  private final AdminPermissionService permissions;
  private final AdminDedup dedup;
  private final AdminJobQuery jobs;
  private final JobPostService jobService;

  private static String permission(String command, String operation) {
    return "admin.job." + ("PUBLISH".equals(command) ? "publish" : "unpublish") + "." + operation;
  }

  private void proposalEnabled() {
    permissions.enabled();
    if (!config.isProposeEnabled()) throw new AdminAiException(503, "PROPOSE_DISABLED", "管理提案暂未开放");
  }

  private List<Map<String, Object>> requestItems(Map<String, Object> body) {
    var input = db.maps(body.get("items"));
    if (input.isEmpty() || input.size() > Math.min(100, config.getMaxBatchItems()))
      throw AdminAiException.invalid("BATCH_LIMIT");
    var seen = new HashSet<Long>();
    for (var i : input) {
      db.fields(i, "jobId", "expectedVersion");
      long id = AdminStore.number(i.get("jobId"));
      if (id <= 0 || !seen.add(id)) throw AdminAiException.invalid("DUPLICATE_JOB");
      AdminStore.number(i.get("expectedVersion"));
    }
    return input.stream()
        .sorted(Comparator.comparingLong(x -> AdminStore.number(x.get("jobId"))))
        .toList();
  }

  private Map<String, Object> job(long id, boolean lock) {
    return db.required("SELECT * FROM fc_job_post WHERE id=?" + (lock ? " FOR UPDATE" : ""), id);
  }

  private List<Map<String, Object>> rows(long id) {
    return rows(id, false);
  }

  private List<Map<String, Object>> rows(long id, boolean current) {
    return db.jdbc.queryForList(
        "SELECT * FROM fc_admin_change_item WHERE change_set_id=? ORDER BY job_id"
            + (current ? " FOR UPDATE" : ""),
        id);
  }

  @Transactional
  public Map<String, Object> propose(long actor, Map<String, Object> body) {
    return buildProposal(actor, body, null);
  }

  private Map<String, Object> buildProposal(
      long actor, Map<String, Object> body, Long sourceChangeSetId) {
    proposalEnabled();
    db.fields(body, "command", "screeningSetId", "items", "reason", "idempotencyKey", "skillId");
    String command = AdminStore.text(body.get("command"));
    if (!Set.of("PUBLISH", "UNPUBLISH").contains(command))
      throw AdminAiException.invalid("INVALID_COMMAND");
    var grant = permissions.requireCurrent(actor, permission(command, "propose"));
    permissions.require(actor, "admin.job.read");
    String userKey = AdminStore.requiredText(body.get("idempotencyKey"), 128);
    String key =
        sourceChangeSetId == null
            ? userKey
            : db.hash(Map.of("sourceChangeSetId", sourceChangeSetId, "key", userKey));
    Long prior = dedup.find(actor, "PROPOSE", key, body);
    if (prior != null) return read(actor, prior);
    var input = requestItems(body);
    String reason = AdminStore.requiredText(body.get("reason"), 1000);
    long id = db.id();
    var itemPlans = new ArrayList<Map<String, Object>>();
    for (var i : input) {
      long jobId = AdminStore.number(i.get("jobId"));
      var j = job(jobId, true);
      permissions.requireJob(actor, permission(command, "propose"), j);
      long version = AdminStore.number(j.get("version"));
      if (version != AdminStore.number(i.get("expectedVersion")))
        throw AdminAiException.conflict("VERSION_CONFLICT");
      int before = (int) AdminStore.number(j.get("status"));
      int after = command.equals("PUBLISH") ? 1 : 0;
      if (before != (command.equals("PUBLISH") ? 0 : 1))
        throw AdminAiException.invalid("INVALID_TRANSITION");
      if (!"NORMAL".equals(j.get("record_kind")))
        throw AdminAiException.invalid("NOT_NORMAL_RECORD");
      if (command.equals("PUBLISH") && !jobs.publishErrors(j).isEmpty())
        throw AdminAiException.invalid("PUBLISH_VALIDATION_FAILED");
      if (body.get("screeningSetId") != null) {
        long set = AdminStore.number(body.get("screeningSetId"));
        var ss = db.required("SELECT * FROM fc_admin_screening_set WHERE id=?", set);
        if (AdminStore.number(ss.get("operator_id")) != actor
            || !AdminStore.instant(ss.get("expires_at")).isAfter(Instant.now()))
          throw AdminAiException.conflict("SCREENING_EXPIRED");
        var si =
            db.required(
                "SELECT * FROM fc_admin_screening_item WHERE set_id=? AND job_id=?", set, jobId);
        if (AdminStore.number(si.get("expected_version")) != version)
          throw AdminAiException.conflict("SCREENING_STALE");
      }
      var snapshot = AdminStore.publicJob(j);
      var plan = new LinkedHashMap<String, Object>();
      plan.put("jobId", Long.toString(jobId));
      plan.put("expectedVersion", Long.toString(version));
      plan.put("beforeStatus", before);
      plan.put("afterStatus", after);
      plan.put("contentHash", db.hash(snapshot));
      plan.put("questionnaireDigest", jobs.questionnaireDigest(jobId));
      itemPlans.add(plan);
    }
    Instant expires = Instant.now().plusSeconds(config.getPlanTtlSeconds());
    var plan =
        Map.of(
            "command",
            command,
            "items",
            itemPlans,
            "reason",
            reason,
            "proposedBy",
            Long.toString(actor),
            "grantVersion",
            grant.get("version"),
            "policyVersion",
            1,
            "expiresAt",
            expires.toString());
    var sealedPlan = new LinkedHashMap<String, Object>(plan);
    sealedPlan.put("sourceMetadata", AdminProvenance.current());
    if (sourceChangeSetId != null) {
      sealedPlan.put("revertsChangeSetId", sourceChangeSetId.toString());
      sealedPlan.put("revertsItemIds", itemPlans.stream().map(i -> i.get("jobId")).toList());
    }
    plan = sealedPlan;
    String hash = db.hash(plan);
    db.jdbc.update(
        "INSERT INTO"
            + " fc_admin_change_set(id,command,status,proposed_by,plan_hash,grant_version,plan_json,reason,expires_at,reverts_id)"
            + " VALUES(?,?,'PENDING_REVIEW',?,?,?,?,?,?,?)",
        id,
        command,
        actor,
        hash,
        AdminStore.number(grant.get("version")),
        db.json(plan),
        reason,
        Timestamp.from(expires),
        sourceChangeSetId);
    for (var item : itemPlans) {
      long jid = AdminStore.number(item.get("jobId"));
      db.jdbc.update(
          "INSERT INTO"
              + " fc_admin_change_item(change_set_id,job_id,expected_version,before_status,after_status,snapshot_json)"
              + " VALUES(?,?,?,?,?,?)",
          id,
          jid,
          AdminStore.number(item.get("expectedVersion")),
          item.get("beforeStatus"),
          item.get("afterStatus"),
          db.encrypt(
              "change:" + id + ":" + jid,
              Map.of("snapshot", AdminStore.publicJob(job(jid, false)), "plan", item)));
    }
    dedup.done(actor, "PROPOSE", key, id, "PENDING_REVIEW");
    return read(actor, id);
  }

  private Map<String, Object> authorize(long actor, long id, boolean lock) {
    var grant = lock ? permissions.requireCurrent(actor, null) : permissions.require(actor, null);
    var set =
        db.required(
            "SELECT * FROM fc_admin_change_set WHERE id=?" + (lock ? " FOR UPDATE" : ""), id);
    var granted = (Collection<?>) grant.getOrDefault("permissions", List.of());
    boolean ownImportReceipt =
        "IMPORT_PUBLISH".equals(set.get("command"))
            && AdminStore.number(set.get("proposed_by")) == actor
            && granted.contains("admin.job.import.publish");
    if (!granted.contains("admin.change.read") && !ownImportReceipt)
      throw AdminAiException.forbidden();
    if (!granted.contains("admin.job.read")) throw AdminAiException.forbidden();
    for (var i : rows(id, lock))
      if (!permissions.covers(grant, job(AdminStore.number(i.get("job_id")), lock)))
        throw AdminAiException.forbidden();
    return set;
  }

  public Map<String, Object> read(long actor, long id) {
    boolean current =
        TransactionSynchronizationManager.isActualTransactionActive()
            && !TransactionSynchronizationManager.isCurrentTransactionReadOnly();
    var row = authorize(actor, id, current);
    var result = summary(row);
    var items = new ArrayList<Map<String, Object>>();
    for (var i : rows(id, current)) {
      long jid = AdminStore.number(i.get("job_id"));
      var snapshot = db.decrypt("change:" + id + ":" + jid, i.get("snapshot_json"));
      var item = new LinkedHashMap<String, Object>();
      item.put("jobId", Long.toString(jid));
      item.put(
          "expectedVersion",
          i.get("expected_version") == null ? null : i.get("expected_version").toString());
      item.put(
          "appliedVersion",
          i.get("applied_version") == null ? null : i.get("applied_version").toString());
      item.put("beforeStatus", i.get("before_status"));
      item.put("afterStatus", i.get("after_status"));
      item.put("snapshot", snapshot.get("snapshot"));
      items.add(item);
    }
    result.put("items", items);
    result.put("itemCount", items.size());
    result.put(
        "approvals",
        db.jdbc.queryForList(
            "SELECT reviewer_id,decision,comment,created_at FROM fc_admin_approval WHERE"
                + " change_set_id=?"
                + (current ? " FOR UPDATE" : ""),
            id));
    return result;
  }

  private Map<String, Object> summary(Map<String, Object> r) {
    var m = new LinkedHashMap<String, Object>();
    for (String k :
        List.of(
            "id",
            "command",
            "status",
            "proposed_by",
            "plan_hash",
            "reason",
            "expires_at",
            "applied_at",
            "reverts_id")) {
      Object v = r.get(k);
      if (v instanceof Timestamp t) v = t.toInstant().toString();
      if (v != null && Set.of("id", "proposed_by", "reverts_id").contains(k)) v = v.toString();
      String camel =
          switch (k) {
            case "proposed_by" -> "proposedBy";
            case "plan_hash" -> "planHash";
            case "expires_at" -> "expiresAt";
            case "applied_at" -> "appliedAt";
            case "reverts_id" -> "revertsChangeSetId";
            default -> k;
          };
      m.put(camel, v);
    }
    m.put("changeSetId", r.get("id").toString());
    m.put("requiresHumanConfirmation", "PENDING_REVIEW".equals(r.get("status")));
    m.put("approvalMode", "SINGLE_ADMIN");
    return m;
  }

  public Map<String, Object> list(long actor, int page, int size) {
    permissions.require(actor, "admin.change.read");
    size = Math.min(100, Math.max(1, size));
    page = Math.max(1, page);
    var visible = new ArrayList<Map<String, Object>>();
    for (var r :
        db.jdbc.queryForList("SELECT * FROM fc_admin_change_set ORDER BY id DESC LIMIT 1000")) {
      try {
        authorize(actor, AdminStore.number(r.get("id")), false);
        visible.add(summary(r));
      } catch (AdminAiException ignored) {
      }
    }
    int from = Math.min(visible.size(), (page - 1) * size);
    return db.page(
        visible.subList(from, Math.min(visible.size(), from + size)), visible.size(), page, size);
  }

  @Transactional
  public Map<String, Object> approve(long actor, long id, Map<String, Object> body) {
    permissions.enabled();
    if (!config.isApplyEnabled()) throw new AdminAiException(503, "APPLY_DISABLED", "管理执行暂未开放");
    db.fields(body, "planHash", "decision", "comment", "idempotencyKey");
    String key = AdminStore.requiredText(body.get("idempotencyKey"), 128);
    var set = authorize(actor, id, false);
    String command = set.get("command").toString();
    if (!Set.of("PUBLISH", "UNPUBLISH").contains(command))
      throw AdminAiException.invalid("ALREADY_APPLIED");
    long proposer = AdminStore.number(set.get("proposed_by"));
    permissions.lock(actor, proposer);
    var reviewer = permissions.requireCurrent(actor, permission(command, "approve"));
    var initiator = permissions.requireCurrent(proposer, permission(command, "propose"));
    var request = new LinkedHashMap<String, Object>(body);
    request.put("changeSetId", Long.toString(id));
    Long prior = dedup.find(actor, "APPROVAL", key, request);
    if (prior != null) return read(actor, prior);
    set = authorize(actor, id, true);
    if (!AdminStore.text(body.get("planHash")).equals(set.get("plan_hash")))
      throw AdminAiException.conflict("PLAN_HASH_MISMATCH");
    if ("APPLIED".equals(set.get("status"))) {
      dedup.done(actor, "APPROVAL", key, id, "APPLIED");
      return read(actor, id);
    }
    if (!"PENDING_REVIEW".equals(set.get("status")))
      throw AdminAiException.conflict("PLAN_TERMINAL");
    String decision = AdminStore.text(body.get("decision"));
    if (!Set.of("APPROVE", "REJECT").contains(decision))
      throw AdminAiException.invalid("INVALID_DECISION");
    String comment = AdminStore.text(body.get("comment"));
    if (comment.length() > 1000 || decision.equals("REJECT") && comment.isBlank())
      throw AdminAiException.invalid("REASON_REQUIRED");
    if (!AdminStore.instant(set.get("expires_at")).isAfter(Instant.now()))
      return terminate(actor, key, id, "EXPIRED");
    if (AdminStore.number(initiator.get("version")) != AdminStore.number(set.get("grant_version")))
      return terminate(actor, key, id, "STALE");
    var items = rows(id, true);
    var current = new LinkedHashMap<Long, Map<String, Object>>();
    for (var i : items) {
      long jid = AdminStore.number(i.get("job_id"));
      var j = job(jid, true);
      if (!permissions.covers(reviewer, j) || !permissions.covers(initiator, j))
        throw AdminAiException.forbidden();
      var saved = db.decrypt("change:" + id + ":" + jid, i.get("snapshot_json"));
      var plan = (Map<?, ?>) saved.get("plan");
      if (AdminStore.number(j.get("version")) != AdminStore.number(i.get("expected_version"))
          || AdminStore.number(j.get("status")) != AdminStore.number(i.get("before_status"))
          || !Objects.equals(plan.get("contentHash"), db.hash(AdminStore.publicJob(j)))
          || !Objects.equals(plan.get("questionnaireDigest"), jobs.questionnaireDigest(jid)))
        return terminate(actor, key, id, "STALE");
      if (command.equals("PUBLISH") && !jobs.publishErrors(j).isEmpty())
        return terminate(actor, key, id, "STALE");
      current.put(jid, j);
    }
    if (decision.equals("APPROVE")) {
      for (var i : items) {
        long jid = AdminStore.number(i.get("job_id")),
            version = AdminStore.number(i.get("expected_version"));
        if (db.jdbc.update(
                "UPDATE fc_job_post SET status=?,version=version+1,updated_at=CURRENT_TIMESTAMP"
                    + " WHERE id=? AND version=? AND status=?",
                i.get("after_status"),
                jid,
                version,
                i.get("before_status"))
            != 1) throw AdminAiException.conflict("VERSION_CONFLICT");
        db.jdbc.update(
            "UPDATE fc_admin_change_item SET applied_version=? WHERE change_set_id=? AND job_id=?",
            version + 1,
            id,
            jid);
        db.jdbc.update(
            "INSERT INTO"
                + " fc_admin_audit_event(id,actor_id,origin,resource_id,from_version,to_version,change_set_id,event_type,snapshot_json)"
                + " VALUES(?,?,?,?,?,?,?,?,?)",
            db.id(),
            actor,
            "ADMIN_CHANGE",
            jid,
            version,
            version + 1,
            id,
            command,
            db.encrypt(
                "event:" + jid + ":" + (version + 1),
                Map.of("before", current.get(jid), "after", job(jid, false))));
      }
    }
    String state = decision.equals("APPROVE") ? "APPLIED" : "REJECTED";
    db.jdbc.update(
        "INSERT INTO"
            + " fc_admin_approval(id,change_set_id,reviewer_id,decision,plan_hash,grant_version,comment)"
            + " VALUES(?,?,?,?,?,?,?)",
        db.id(),
        id,
        actor,
        decision,
        set.get("plan_hash"),
        AdminStore.number(reviewer.get("version")),
        comment);
    db.jdbc.update(
        "UPDATE fc_admin_change_set SET status=?,applied_at=? WHERE id=?",
        state,
        state.equals("APPLIED") ? Timestamp.from(Instant.now()) : null,
        id);
    dedup.done(actor, "APPROVAL", key, id, state);
    return read(actor, id);
  }

  private Map<String, Object> terminate(long actor, String key, long id, String state) {
    db.jdbc.update(
        "UPDATE fc_admin_change_set SET status=? WHERE id=? AND status='PENDING_REVIEW'",
        state,
        id);
    dedup.done(actor, "APPROVAL", key, id, state);
    return read(actor, id);
  }

  @Transactional
  public Map<String, Object> cancel(long actor, long id, Map<String, Object> body) {
    db.fields(body, "expectedPlanHash", "idempotencyKey", "reason");
    var set = authorize(actor, id, false);
    if (AdminStore.number(set.get("proposed_by")) != actor) throw AdminAiException.forbidden();
    permissions.requireCurrent(actor, "admin.change.read");
    String key = AdminStore.requiredText(body.get("idempotencyKey"), 128);
    var request = new LinkedHashMap<>(body);
    request.put("changeSetId", id);
    Long prior = dedup.find(actor, "CANCEL", key, request);
    if (prior != null) return read(actor, prior);
    set = authorize(actor, id, true);
    if (!Objects.equals(body.get("expectedPlanHash"), set.get("plan_hash")))
      throw AdminAiException.conflict("PLAN_HASH_MISMATCH");
    if (!"PENDING_REVIEW".equals(set.get("status")))
      throw AdminAiException.conflict("PLAN_TERMINAL");
    db.jdbc.update("UPDATE fc_admin_change_set SET status='CANCELLED' WHERE id=?", id);
    dedup.done(actor, "CANCEL", key, id, "CANCELLED");
    return read(actor, id);
  }

  public Map<String, Object> revertPreview(long actor, long id) {
    var set = authorize(actor, id, false);
    if (!"APPLIED".equals(set.get("status"))) throw AdminAiException.invalid("NOT_APPLIED");
    String inverse = "UNPUBLISH".equals(set.get("command")) ? "PUBLISH" : "UNPUBLISH";
    permissions.require(actor, permission(inverse, "propose"));
    var result = new ArrayList<Map<String, Object>>();
    for (var i : rows(id)) {
      var j = job(AdminStore.number(i.get("job_id")), false);
      boolean can =
          Objects.equals(
                  AdminStore.text(j.get("version")), AdminStore.text(i.get("applied_version")))
              && AdminStore.number(j.get("status")) == AdminStore.number(i.get("after_status"));
      var item = new LinkedHashMap<String, Object>();
      item.put("jobId", i.get("job_id").toString());
      item.put("currentVersion", j.get("version").toString());
      item.put("canRevert", can);
      item.put("beforeStatus", j.get("status"));
      item.put("afterStatus", inverse.equals("PUBLISH") ? 1 : 0);
      if (!can) item.put("conflict", "VERSION_CONFLICT");
      result.add(item);
    }
    return Map.of(
        "items",
        result,
        "canRevert",
        result.stream().allMatch(i -> Boolean.TRUE.equals(i.get("canRevert"))),
        "command",
        inverse,
        "conflicts",
        result.stream().filter(i -> !Boolean.TRUE.equals(i.get("canRevert"))).toList());
  }

  @Transactional
  public Map<String, Object> revert(long actor, long id, Map<String, Object> body) {
    db.fields(body, "items", "reason", "idempotencyKey");
    permissions.requireCurrent(actor, "admin.change.read");
    String key = AdminStore.requiredText(body.get("idempotencyKey"), 128);
    var dedupRequest = new LinkedHashMap<String, Object>(body);
    dedupRequest.put("sourceChangeSetId", Long.toString(id));
    Long prior = dedup.find(actor, "REVERT", key, dedupRequest);
    if (prior != null) return read(actor, prior);
    var source = authorize(actor, id, true);
    if (!"APPLIED".equals(source.get("status"))) throw AdminAiException.invalid("NOT_APPLIED");
    String inverse = "UNPUBLISH".equals(source.get("command")) ? "PUBLISH" : "UNPUBLISH";
    permissions.requireCurrent(actor, permission(inverse, "propose"));
    var selected = requestItems(body);
    var original = new HashMap<Long, Map<String, Object>>();
    rows(id, true).forEach(i -> original.put(AdminStore.number(i.get("job_id")), i));
    for (var i : selected) {
      long jid = AdminStore.number(i.get("jobId"));
      var old = original.get(jid);
      if (old == null
          || AdminStore.number(i.get("expectedVersion"))
              != AdminStore.number(old.get("applied_version")))
        throw AdminAiException.conflict("REVERT_CONFLICT");
      var current = job(jid, true);
      if (AdminStore.number(current.get("version")) != AdminStore.number(old.get("applied_version"))
          || AdminStore.number(current.get("status")) != AdminStore.number(old.get("after_status")))
        throw AdminAiException.conflict("REVERT_CONFLICT");
    }
    var request = new LinkedHashMap<String, Object>(body);
    request.put("command", inverse);
    var output = buildProposal(actor, request, id);
    long resultId = AdminStore.number(output.get("changeSetId"));
    dedup.done(actor, "REVERT", key, resultId, AdminStore.text(output.get("status")));
    return output;
  }

  @Transactional
  public Map<String, Object> importPublished(
      long actor, List<JobPostRequest> requests, String key, String fileHash) {
    permissions.enabled();
    if (!config.isApplyEnabled()) throw new AdminAiException(503, "APPLY_DISABLED", "发布暂未开放");
    var grant = permissions.requireCurrent(actor, "admin.job.import.publish");
    permissions.require(actor, "admin.job.read");
    if (requests.isEmpty() || requests.size() > Math.min(100, config.getMaxBatchItems()))
      throw AdminAiException.invalid("BATCH_LIMIT");
    var request = Map.of("fileHash", fileHash, "templateVersion", 1);
    Long prior = dedup.find(actor, "IMPORT", key, request);
    if (prior != null) return importResult(actor, prior);
    long id = db.id();
    String reason = "人工导入并发布";
    Instant now = Instant.now();
    var plan =
        Map.of(
            "command",
            "IMPORT_PUBLISH",
            "fileHash",
            fileHash,
            "actor",
            Long.toString(actor),
            "requestsHash",
            db.hash(requests));
    String hash = db.hash(plan);
    db.jdbc.update(
        "INSERT INTO"
            + " fc_admin_change_set(id,command,status,proposed_by,plan_hash,grant_version,plan_json,reason,expires_at,applied_at)"
            + " VALUES(?,'IMPORT_PUBLISH','APPLIED',?,?,?,?,?,?,?)",
        id,
        actor,
        hash,
        AdminStore.number(grant.get("version")),
        db.json(plan),
        reason,
        Timestamp.from(now),
        Timestamp.from(now));
    for (var r : requests) {
      r.setStatus(JobPostStatus.PUBLISHED);
      var temp = new JobPostEntity();
      temp.setSourceType(r.getSourceType());
      temp.setJobCategory(r.getJobCategory());
      permissions.requireJob(actor, "admin.job.import.publish", temp);
      var response =
          JobPostWriteContext.trusted(actor, "IMPORT", id, () -> jobService.createJobPost(r));
      long jid = response.getId();
      var j = job(jid, false);
      if (!jobs.publishErrors(j).isEmpty())
        throw AdminAiException.invalid("PUBLISH_VALIDATION_FAILED");
      db.jdbc.update(
          "INSERT INTO"
              + " fc_admin_change_item(change_set_id,job_id,expected_version,applied_version,before_status,after_status,snapshot_json)"
              + " VALUES(?,?,NULL,0,NULL,1,?)",
          id,
          jid,
          db.encrypt(
              "change:" + id + ":" + jid,
              Map.of(
                  "snapshot",
                  AdminStore.publicJob(j),
                  "beforeExists",
                  false,
                  "afterExists",
                  true)));
    }
    db.jdbc.update(
        "INSERT INTO"
            + " fc_admin_approval(id,change_set_id,reviewer_id,decision,plan_hash,grant_version,comment)"
            + " VALUES(?,?,?,'CONFIRMED_IMPORT',?,?,?)",
        db.id(),
        id,
        actor,
        hash,
        AdminStore.number(grant.get("version")),
        reason);
    dedup.done(actor, "IMPORT", key, id, "APPLIED");
    return importResult(actor, id);
  }

  private Map<String, Object> importResult(long actor, long id) {
    var r = read(actor, id);
    var result = new LinkedHashMap<String, Object>(r);
    result.put("successCount", ((List<?>) r.get("items")).size());
    var imported = db.maps(r.get("items"));
    for (var item : imported) item.put("version", item.get("appliedVersion"));
    result.put("items", imported);
    return result;
  }

  public Map<String, Object> events(long actor, long id) {
    authorize(actor, id, false);
    return Map.of(
        "items",
        db.jdbc.queryForList(
            "SELECT id,actor_id,origin,resource_id,from_version,to_version,event_type,created_at"
                + " FROM fc_admin_audit_event WHERE change_set_id=? ORDER BY id",
            id));
  }
}
