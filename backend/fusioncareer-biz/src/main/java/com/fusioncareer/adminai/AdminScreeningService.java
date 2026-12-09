package com.fusioncareer.adminai;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.*;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class AdminScreeningService {
  private final AdminStore db;
  private final AdminPermissionService permissions;
  private final AdminAiProperties config;
  private final AdminJobQuery jobs;

  @Transactional(isolation = Isolation.REPEATABLE_READ)
  public Map<String, Object> create(long actor, Map<String, Object> body) {
    db.fields(body, "filters", "requestId");
    var grant = permissions.require(actor, "admin.job.read");
    var filters = (Map<String, Object>) body.getOrDefault("filters", Map.of());
    var query = jobs.build(actor, "admin.job.read", filters);
    long count =
        Optional.ofNullable(
                db.jdbc.queryForObject(
                    "SELECT COUNT(*) FROM fc_job_post j WHERE " + query.where(),
                    Long.class,
                    query.args().toArray()))
            .orElse(0L);
    if (count > Math.min(500, config.getMaxScreeningItems()))
      throw new AdminAiException(422, "FILTER_TOO_BROAD", "匹配数量超过500，请缩小筛选条件");
    long id = db.id();
    Instant expiry = Instant.now().plusSeconds(config.getPlanTtlSeconds());
    var meta =
        Map.of(
            "filters",
            filters,
            "totalMatched",
            count,
            "itemCount",
            count,
            "capturedAt",
            Instant.now().toString(),
            "filterSchemaVersion",
            1);
    db.jdbc.update(
        "INSERT INTO fc_admin_screening_set(id,operator_id,grant_version,data_json,expires_at)"
            + " VALUES(?,?,?,?,?)",
        id,
        actor,
        AdminStore.number(grant.get("version")),
        db.json(meta),
        Timestamp.from(expiry));
    for (var row :
        db.jdbc.queryForList(
            "SELECT j.* FROM fc_job_post j WHERE " + query.where() + " ORDER BY j.id",
            query.args().toArray())) {
      var snapshot = AdminStore.publicJob(row);
      snapshot.replaceAll(
          (k, v) ->
              v instanceof String s
                  ? s.replaceAll("(?<![0-9])1[3-9][0-9]{9}(?![0-9])", "[手机号]")
                      .replaceAll("[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}", "[邮箱]")
                  : v);
      long jid = AdminStore.number(row.get("id"));
      snapshot.put("ruleErrors", jobs.publishErrors(row));
      db.jdbc.update(
          "INSERT INTO"
              + " fc_admin_screening_item(set_id,job_id,expected_version,snapshot_hash,snapshot_json)"
              + " VALUES(?,?,?,?,?)",
          id,
          jid,
          AdminStore.number(row.get("version")),
          db.hash(snapshot),
          db.encrypt("screening:" + id + ":" + jid, snapshot));
    }
    return read(actor, id);
  }

  private Map<String, Object> authorize(long actor, long id) {
    var grant = permissions.require(actor, "admin.job.read");
    var set = db.required("SELECT * FROM fc_admin_screening_set WHERE id=?", id);
    if (AdminStore.number(set.get("operator_id")) != actor
        || AdminStore.number(set.get("grant_version")) != AdminStore.number(grant.get("version")))
      throw AdminAiException.forbidden();
    if (!AdminStore.instant(set.get("expires_at")).isAfter(Instant.now()))
      throw new AdminAiException(410, "SCREENING_EXPIRED", "筛选集已过期");
    for (var row :
        db.jdbc.queryForList(
            "SELECT j.* FROM fc_admin_screening_item i JOIN fc_job_post j ON j.id=i.job_id WHERE"
                + " i.set_id=?",
            id)) permissions.requireJob(actor, "admin.job.read", row);
    if (db.jdbc.queryForObject(
            "SELECT COUNT(*) FROM fc_admin_screening_item i LEFT JOIN fc_job_post j ON"
                + " j.id=i.job_id WHERE i.set_id=? AND j.id IS NULL",
            Long.class,
            id)
        > 0) throw AdminAiException.forbidden();
    return set;
  }

  public Map<String, Object> read(long actor, long id) {
    var set = authorize(actor, id);
    var result = db.map(set.get("data_json"));
    result.put("id", Long.toString(id));
    result.put("setId", Long.toString(id));
    result.put("screeningSetId", Long.toString(id));
    result.put("expiresAt", AdminStore.instant(set.get("expires_at")).toString());
    result.put(
        "evaluatedCount",
        db.jdbc.queryForObject(
            "SELECT COUNT(*) FROM fc_admin_screening_item WHERE set_id=? AND findings_json IS NOT"
                + " NULL",
            Long.class,
            id));
    return result;
  }

  public Map<String, Object> items(long actor, long id, int page, int size) {
    authorize(actor, id);
    size = Math.min(100, Math.max(1, size));
    page = Math.max(1, page);
    List<Map<String, Object>> rows =
        db.jdbc.queryForList(
            "SELECT * FROM fc_admin_screening_item WHERE set_id=? ORDER BY job_id LIMIT ? OFFSET ?",
            id,
            size,
            (page - 1) * size);
    List<Map<String, Object>> out = new ArrayList<>();
    for (var row : rows) {
      long jid = AdminStore.number(row.get("job_id"));
      var snap = db.decrypt("screening:" + id + ":" + jid, row.get("snapshot_json"));
      var current = db.one("SELECT * FROM fc_job_post WHERE id=?", jid);
      if (current == null) throw AdminAiException.forbidden();
      permissions.requireJob(actor, "admin.job.read", current);
      var item = new LinkedHashMap<String, Object>(snap);
      item.put("snapshot", snap);
      item.put("jobId", Long.toString(jid));
      item.put("version", row.get("expected_version").toString());
      item.put("resourceVersion", row.get("expected_version").toString());
      item.put("snapshotHash", row.get("snapshot_hash"));
      item.put(
          "stale",
          current == null
              || AdminStore.number(current.get("version"))
                  != AdminStore.number(row.get("expected_version")));
      if (row.get("findings_json") != null) item.put("findings", db.map(row.get("findings_json")));
      out.add(item);
    }
    long total =
        db.jdbc.queryForObject(
            "SELECT COUNT(*) FROM fc_admin_screening_item WHERE set_id=?", Long.class, id);
    return db.page(out, total, page, size);
  }

  @Transactional
  public Map<String, Object> findings(long actor, Map<String, Object> body) {
    db.fields(body, "setId", "findings");
    long id = AdminStore.number(body.get("setId"));
    authorize(actor, id);
    var findings = db.maps(body.get("findings"));
    if (findings.isEmpty() || findings.size() > 20) throw AdminAiException.invalid("FINDING_LIMIT");
    var seen = new HashSet<Long>();
    for (var f : findings) {
      db.fields(f, "jobId", "resourceVersion", "verdict", "score", "reason", "evidence");
      long jid = AdminStore.number(f.get("jobId"));
      if (!seen.add(jid)) throw AdminAiException.invalid("DUPLICATE_FINDING");
      var current = db.required("SELECT * FROM fc_job_post WHERE id=? FOR SHARE", jid);
      permissions.requireJob(actor, "admin.job.read", current);
      var row =
          db.required(
              "SELECT * FROM fc_admin_screening_item WHERE set_id=? AND job_id=? FOR UPDATE",
              id,
              jid);
      if (AdminStore.number(f.get("resourceVersion"))
              != AdminStore.number(row.get("expected_version"))
          || AdminStore.number(current.get("version"))
              != AdminStore.number(row.get("expected_version")))
        throw AdminAiException.conflict("FINDING_VERSION_CONFLICT");
      if (!Set.of("RECOMMEND_PUBLISH", "RECOMMEND_UNPUBLISH", "NEEDS_REVIEW", "KEEP")
          .contains(f.get("verdict"))) throw AdminAiException.invalid("INVALID_VERDICT");
      AdminStore.requiredText(f.get("reason"), 1000);
      if (!(f.get("score") instanceof Number score)
          || !Double.isFinite(score.doubleValue())
          || score.doubleValue() < 0
          || score.doubleValue() > 100) throw AdminAiException.invalid("INVALID_SCORE");
      var snap = db.decrypt("screening:" + id + ":" + jid, row.get("snapshot_json"));
      var evidenceItems = db.maps(f.get("evidence"));
      if (evidenceItems.size() > 8) throw AdminAiException.invalid("EVIDENCE_LIMIT");
      for (var evidence : evidenceItems) {
        db.fields(evidence, "fieldPath", "snapshotHash", "start", "end", "quote");
        if (!Objects.equals(evidence.get("snapshotHash"), row.get("snapshot_hash")))
          throw AdminAiException.invalid("EVIDENCE_HASH");
        String field = AdminStore.text(evidence.get("fieldPath"));
        if (!(snap.get(field) instanceof String text)
            || Set.of("id", "jobId", "version", "recordKind", "createdAt", "updatedAt")
                .contains(field)) throw AdminAiException.invalid("EVIDENCE_FIELD");
        int start = (int) AdminStore.number(evidence.get("start")),
            end = (int) AdminStore.number(evidence.get("end"));
        if (start < 0
            || end <= start
            || end > text.length()
            || !text.substring(start, end).equals(evidence.get("quote")))
          throw AdminAiException.invalid("INVALID_EVIDENCE");
      }
      db.jdbc.update(
          "UPDATE fc_admin_screening_item SET findings_json=? WHERE set_id=? AND job_id=?",
          db.json(
              new LinkedHashMap<String, Object>(f) {
                {
                  put("sourceMetadata", AdminProvenance.current());
                }
              }),
          id,
          jid);
    }
    return read(actor, id);
  }
}
