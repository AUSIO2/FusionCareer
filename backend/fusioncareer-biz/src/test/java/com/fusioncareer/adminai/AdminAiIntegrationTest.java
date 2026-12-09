package com.fusioncareer.adminai;

import static org.assertj.core.api.Assertions.*;

import com.fusioncareer.dto.req.JobPostRequest;
import com.fusioncareer.enums.*;
import java.time.*;
import java.util.*;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

@SpringBootTest(
    properties = {
      "admin-ai.enabled=true",
      "admin-ai.propose-enabled=true",
      "admin-ai.apply-enabled=true",
      "admin-ai.analytics-enabled=true",
      "admin-ai.context-secret=local-admin-context-32-bytes-for-test",
      "admin-ai.service-token=local-admin-service-token-32-bytes-for-test"
    })
@ActiveProfiles("test")
@Transactional
class AdminAiIntegrationTest {
  @Autowired AdminStore db;
  @Autowired AdminPublicationService publication;
  @Autowired AdminScreeningService screening;
  @Autowired AdminAnalyticsService analytics;
  @Autowired AdminPermissionService permissions;
  @Autowired AdminContextService contexts;
  @Autowired AdminChatService chat;
  long actor;

  @BeforeEach
  void prepare() {
    actor = db.id();
    db.jdbc.update(
        "INSERT INTO fc_user(id,username,role,status) VALUES(?,?,1,1)", actor, "admin-" + actor);
    db.jdbc.update(
        "INSERT INTO fc_admin_permission_grant(user_id,grant_json,enabled,version) VALUES(?,?,1,1)",
        actor,
        db.json(
            Map.of(
                "permissions",
                AdminPermissionService.PERMISSIONS,
                "scope",
                Map.of("global", true))));
  }

  long job() {
    long id = db.id();
    db.jdbc.update(
        "INSERT INTO"
            + " fc_job_post(id,source_type,company_name,position_name,job_category,recruit_type,status,version,record_kind,application_deadline)"
            + " VALUES(?,1,'测试单位','测试岗位',4,1,0,0,'NORMAL',?)",
        id,
        LocalDate.now(AdminStore.ZONE).plusDays(30));
    return id;
  }

  Map<String, Object> item(long id, long version) {
    return Map.of("jobId", Long.toString(id), "expectedVersion", Long.toString(version));
  }

  Map<String, Object> propose(String command, List<Map<String, Object>> items, String key) {
    return publication.propose(
        actor,
        Map.of("command", command, "items", items, "reason", "人工确认测试", "idempotencyKey", key));
  }

  Map<String, Object> approve(Map<String, Object> set, String key) {
    return publication.approve(
        actor,
        AdminStore.number(set.get("changeSetId")),
        Map.of(
            "planHash",
            set.get("planHash"),
            "decision",
            "APPROVE",
            "comment",
            "确认",
            "idempotencyKey",
            key));
  }

  int state(long job) {
    return db.jdbc.queryForObject("SELECT status FROM fc_job_post WHERE id=?", Integer.class, job);
  }

  @Test
  void singleAdminCanApproveIdempotentlyAndRevertWithoutDeletingHistory() {
    long job = job();
    var plan = propose("PUBLISH", List.of(item(job, 0)), "p1");
    var applied = approve(plan, "a1");
    assertThat(applied.get("status")).isEqualTo("APPLIED");
    assertThat(state(job)).isEqualTo(1);
    assertThat(approve(plan, "a1").get("status")).isEqualTo("APPLIED");
    assertThat(
            db.jdbc.queryForObject(
                "SELECT COUNT(*) FROM fc_admin_audit_event WHERE resource_id=?",
                Integer.class,
                job))
        .isEqualTo(1);
    long id = AdminStore.number(plan.get("changeSetId"));
    assertThat(publication.revertPreview(actor, id).get("canRevert")).isEqualTo(true);
    var inverse =
        publication.revert(
            actor,
            id,
            Map.of("items", List.of(item(job, 1)), "reason", "撤销发布", "idempotencyKey", "r1"));
    approve(inverse, "a2");
    assertThat(state(job)).isZero();
    var retried =
        publication.revert(
            actor,
            id,
            Map.of("items", List.of(item(job, 1)), "reason", "撤销发布", "idempotencyKey", "r1"));
    assertThat(retried.get("changeSetId")).isEqualTo(inverse.get("changeSetId"));
    assertThat(retried.get("status")).isEqualTo("APPLIED");
    var stored =
        db.required(
            "SELECT plan_hash,plan_json,reverts_id FROM fc_admin_change_set WHERE id=?",
            AdminStore.number(inverse.get("changeSetId")));
    var canonical = db.map(stored.get("plan_json"));
    assertThat(canonical.get("revertsChangeSetId")).isEqualTo(Long.toString(id));
    assertThat(canonical.get("revertsItemIds")).isEqualTo(List.of(Long.toString(job)));
    assertThat(db.hash(canonical)).isEqualTo(stored.get("plan_hash"));
    assertThat(AdminStore.number(stored.get("reverts_id"))).isEqualTo(id);
    assertThat(
            db.jdbc.queryForObject("SELECT version FROM fc_job_post WHERE id=?", Long.class, job))
        .isEqualTo(2L);
    assertThat(publication.read(actor, id).get("status")).isEqualTo("APPLIED");
  }

  @Test
  void lastItemConflictMakesEntireBatchStaleWithoutAnyWrite() {
    long a = job(), b = job();
    var plan = propose("PUBLISH", List.of(item(a, 0), item(b, 0)), "batch");
    db.jdbc.update("UPDATE fc_job_post SET version=version+1 WHERE id=?", b);
    assertThat(approve(plan, "approve").get("status")).isEqualTo("STALE");
    assertThat(state(a)).isZero();
    assertThat(state(b)).isZero();
    assertThat(
            db.jdbc.queryForObject(
                "SELECT COUNT(*) FROM fc_admin_approval WHERE change_set_id=?",
                Integer.class,
                AdminStore.number(plan.get("changeSetId"))))
        .isZero();
  }

  @Test
  void abaAndLaterContentEditsRejectAutomaticRevert() {
    long id = job();
    var p = propose("PUBLISH", List.of(item(id, 0)), "p");
    approve(p, "a");
    db.jdbc.update("UPDATE fc_job_post SET version=3 WHERE id=?", id);
    assertThat(
            publication
                .revertPreview(actor, AdminStore.number(p.get("changeSetId")))
                .get("canRevert"))
        .isEqualTo(false);
    assertThatThrownBy(
            () ->
                publication.revert(
                    actor,
                    AdminStore.number(p.get("changeSetId")),
                    Map.of("items", List.of(item(id, 3)), "reason", "回退", "idempotencyKey", "r")))
        .isInstanceOf(AdminAiException.class);
  }

  @Test
  void importIsDirectPublishedAtomicAndDuplicateSafeWithOfflineCompensation() {
    var request = new JobPostRequest();
    request.setSourceType(SourceType.PLATFORM);
    request.setCompanyName("导入单位");
    request.setPositionName("导入岗位");
    request.setJobCategory(JobCategory.ENTERPRISE);
    request.setRecruitType(RecruitType.values()[0]);
    request.setApplicationDeadline(LocalDate.now(AdminStore.ZONE).plusDays(30));
    var imported = publication.importPublished(actor, List.of(request), "file-key", "abc123");
    assertThat(imported.get("status")).isEqualTo("APPLIED");
    var items = db.maps(imported.get("items"));
    long job = AdminStore.number(items.get(0).get("jobId"));
    assertThat(state(job)).isEqualTo(1);
    assertThat(items.get(0).get("appliedVersion")).isEqualTo("0");
    assertThat(
            publication
                .importPublished(actor, List.of(request), "file-key", "abc123")
                .get("changeSetId"))
        .isEqualTo(imported.get("changeSetId"));
    assertThat(
            db.jdbc.queryForObject(
                "SELECT event_type FROM fc_admin_audit_event WHERE resource_id=?",
                String.class,
                job))
        .isEqualTo("CREATE_AND_PUBLISH");
    var inverse =
        publication.revert(
            actor,
            AdminStore.number(imported.get("changeSetId")),
            Map.of(
                "items",
                List.of(item(job, 0)),
                "reason",
                "撤回导入可见性",
                "idempotencyKey",
                "import-revert"));
    approve(inverse, "confirm-import-revert");
    assertThat(state(job)).isZero();
    assertThat(
            db.jdbc.queryForObject(
                "SELECT COUNT(*) FROM fc_job_post WHERE id=?", Integer.class, job))
        .isEqualTo(1);
  }

  @Test
  void scopeCannotBeExpandedByFiltersAndSameKeyCannotChangeIntent() {
    long id = job();
    propose("PUBLISH", List.of(item(id, 0)), "same");
    assertThatThrownBy(
            () ->
                publication.propose(
                    actor,
                    Map.of(
                        "command",
                        "PUBLISH",
                        "items",
                        List.of(item(id, 0)),
                        "reason",
                        "changed",
                        "idempotencyKey",
                        "same")))
        .isInstanceOf(AdminAiException.class);
    db.jdbc.update(
        "UPDATE fc_admin_permission_grant SET grant_json=? WHERE user_id=?",
        db.json(
            Map.of(
                "permissions",
                AdminPermissionService.PERMISSIONS,
                "scope",
                Map.of("sourceTypes", List.of("CRAWL"), "jobCategories", List.of("ENTERPRISE")))),
        actor);
    assertThatThrownBy(() -> propose("PUBLISH", List.of(item(id, 0)), "out-of-scope"))
        .isInstanceOf(AdminAiException.class);
    var set = screening.create(actor, Map.of("filters", Map.of("sourceType", "PLATFORM")));
    assertThat(AdminStore.number(set.get("itemCount"))).isZero();
  }

  @Test
  void cancellingInferenceKeepsPendingBusinessProposal() {
    long id = job();
    var plan = propose("PUBLISH", List.of(item(id, 0)), "pending");
    db.jdbc.update(
        "INSERT INTO fc_admin_ai_session(operator_id,epoch,grant_version,active_run_id,lease_until)"
            + " VALUES(?,1,1,'run',?)",
        actor,
        java.sql.Timestamp.from(Instant.now().plusSeconds(60)));
    chat.cancel(actor);
    assertThat(publication.read(actor, AdminStore.number(plan.get("changeSetId"))).get("status"))
        .isEqualTo("PENDING_REVIEW");
  }

  @Test
  void contextFailsClosedAfterGrantVersionChanges() {
    db.jdbc.update(
        "INSERT INTO fc_admin_ai_session(operator_id,epoch,grant_version,active_run_id,lease_until)"
            + " VALUES(?,1,1,'run',?)",
        actor,
        java.sql.Timestamp.from(Instant.now().plusSeconds(60)));
    String token = contexts.issue(actor, "run", 1, "request");
    assertThat(contexts.verify(token, "search_admin_jobs").actor()).isEqualTo(actor);
    permissions.invalidate(actor);
    assertThatThrownBy(() -> contexts.verify(token, "search_admin_jobs"))
        .isInstanceOf(AdminAiException.class);
  }

  @Test
  void aggregationCountsJobsOnceAndSuppressesSmallPersonalGroups() {
    long id = job();
    db.jdbc.update(
        "INSERT INTO fc_questionnaire_answer(id,job_post_id,user_id,answers,submission_status)"
            + " VALUES(?,?,?,'[]',1)",
        db.id(),
        id,
        db.id());
    db.jdbc.update(
        "INSERT INTO"
            + " fc_job_favorite(user_id,job_post_id,position_name_snapshot,company_name_snapshot)"
            + " VALUES(?,?,'岗位','单位')",
        db.id(),
        id);
    var result =
        analytics.query(
            actor,
            Map.of(
                "metrics",
                List.of("active_applications", "current_favorites"),
                "filters",
                Map.of("keyword", "测试单位")));
    var totals = (Map<?, ?>) result.get("totals");
    assertThat(totals.get("active_applications")).isEqualTo(Map.of("suppressed", true));
    assertThat(totals.get("current_favorites")).isEqualTo(Map.of("suppressed", true));
  }
}
