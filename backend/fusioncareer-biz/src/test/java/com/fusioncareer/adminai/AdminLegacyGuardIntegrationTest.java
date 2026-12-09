package com.fusioncareer.adminai;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import cn.dev33.satoken.stp.StpUtil;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

@SpringBootTest(
    properties = {
      "admin-ai.enabled=true",
      "admin-ai.propose-enabled=true",
      "admin-ai.apply-enabled=true",
      "admin-ai.analytics-enabled=true",
      "internal-service.maintenance-token=local-maintenance-test",
      "admin-ai.service-token=local-admin-service-token-for-guard-tests",
      "admin-ai.context-secret=local-admin-context-secret-for-guard-tests"
    })
@ActiveProfiles("test")
@AutoConfigureMockMvc
@Transactional
class AdminLegacyGuardIntegrationTest {
  @Autowired MockMvc mvc;
  @Autowired AdminStore db;
  @Autowired ObjectMapper mapper;
  @Autowired AdminAnalyticsService analytics;
  @Autowired AdminPublicationService publication;
  @Autowired AdminChatService chat;
  long actor;
  String token;

  @BeforeEach
  void prepare() {
    actor = db.id();
    db.jdbc.update(
        "INSERT INTO fc_user(id,username,role,status) VALUES(?,?,2,1)", actor, "guard-" + actor);
    db.jdbc.update(
        "INSERT INTO fc_admin_permission_grant(user_id,grant_json,enabled,version) VALUES(?,?,1,1)",
        actor,
        db.json(
            Map.of(
                "permissions",
                AdminPermissionService.PERMISSIONS,
                "scope",
                Map.of("global", true))));
    token = StpUtil.getStpLogic().createLoginSession(actor);
  }

  long job(int status) {
    long id = db.id();
    db.jdbc.update(
        "INSERT INTO"
            + " fc_job_post(id,source_type,company_name,position_name,job_category,recruit_type,status,version,record_kind,application_deadline)"
            + " VALUES(?,1,'guard-company','guard-position',4,1,?,0,'NORMAL',?)",
        id,
        status,
        LocalDate.now(AdminStore.ZONE).plusDays(20));
    return id;
  }

  @Test
  void oldCreateCannotPublishButDraftAndVersionedContentUpdatesAreAudited() throws Exception {
    String published =
        db.json(
            Map.of(
                "companyName",
                "guard",
                "positionName",
                "new",
                "sourceType",
                "PLATFORM",
                "jobCategory",
                "ENTERPRISE",
                "recruitType",
                "BIG_INTERNSHIP",
                "status",
                "PUBLISHED"));
    mvc.perform(
            post("/admin/job-post")
                .header("Fusion-Token", token)
                .contentType(MediaType.APPLICATION_JSON)
                .content(published))
        .andExpect(status().isUnprocessableEntity());
    String result =
        mvc.perform(
                post("/admin/job-post")
                    .header("Fusion-Token", token)
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(published.replace("PUBLISHED", "OFFLINE")))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.version").value("0"))
            .andExpect(jsonPath("$.data.status").value("OFFLINE"))
            .andReturn()
            .getResponse()
            .getContentAsString();
    long id = mapper.readTree(result).path("data").path("id").asLong();
    mvc.perform(
            put("/admin/job-post/" + id)
                .header("Fusion-Token", token)
                .contentType(MediaType.APPLICATION_JSON)
                .content(db.json(Map.of("expectedVersion", "0", "positionName", "edited"))))
        .andExpect(status().isOk());
    mvc.perform(get("/admin/job-post/" + id).header("Fusion-Token", token))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.data.version").value("1"));
    mvc.perform(
            put("/admin/job-post/" + id)
                .header("Fusion-Token", token)
                .contentType(MediaType.APPLICATION_JSON)
                .content(db.json(Map.of("expectedVersion", "0", "positionName", "stale"))))
        .andExpect(status().isConflict());
    assertThat(
            db.jdbc.queryForObject(
                "SELECT COUNT(*) FROM fc_admin_audit_event WHERE resource_type='JOB_POST' AND"
                    + " resource_id=?",
                Integer.class,
                id))
        .isEqualTo(2);
  }

  @Test
  void publishedContentAndRecycleDoNotBypassConfirmation() throws Exception {
    long id = job(1);
    mvc.perform(
            put("/admin/job-post/" + id)
                .header("Fusion-Token", token)
                .contentType(MediaType.APPLICATION_JSON)
                .content(db.json(Map.of("expectedVersion", "0", "jobDesc", "bypass"))))
        .andExpect(status().isConflict());
    mvc.perform(
            delete("/admin/job-post/" + id)
                .param("expectedVersion", "0")
                .header("Fusion-Token", token))
        .andExpect(status().isConflict());
    assertThat(db.jdbc.queryForObject("SELECT version FROM fc_job_post WHERE id=?", Long.class, id))
        .isZero();
    assertThat(
            db.jdbc.queryForObject("SELECT status FROM fc_job_post WHERE id=?", Integer.class, id))
        .isEqualTo(1);
  }

  @Test
  void missingExpectedVersionIsRejectedAndImplicitCookieConfirmationIsForbidden() throws Exception {
    long id = job(0);
    mvc.perform(
            put("/admin/job-post/" + id)
                .header("Fusion-Token", token)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"jobDesc\":\"missing version\"}"))
        .andExpect(status().is(428));
    mvc.perform(
            put("/admin/job-post/" + id)
                .cookie(new jakarta.servlet.http.Cookie("Fusion-Token", token))
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"expectedVersion\":\"0\"}"))
        .andExpect(status().isForbidden());
    mvc.perform(
            put("/admin/job-post/" + id)
                .header("Fusion-Token", token)
                .header("Origin", "https://outside.invalid")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"expectedVersion\":\"0\"}"))
        .andExpect(status().isForbidden());
  }

  @Test
  void internalServiceTokenCannotBeUsedAsAdminToolOrMaintenanceCredential() throws Exception {
    long id = job(1);
    mvc.perform(
            post("/internal/admin-ai/tools/search_admin_jobs")
                .header("X-Internal-Token", "test-internal")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"filters\":{}}"))
        .andExpect(status().isForbidden());
    mvc.perform(
            delete("/internal/job-post/" + id)
                .param("expectedVersion", "0")
                .header("X-Internal-Token", "test-internal"))
        .andExpect(status().isForbidden());
    mvc.perform(
            delete("/internal/job-post/" + id)
                .param("expectedVersion", "0")
                .header("X-Internal-Token", "test-internal")
                .header("X-Maintenance-Token", "local-maintenance-test"))
        .andExpect(status().isConflict());
  }

  @Test
  void questionnaireMutationIncrementsParentAndHistoricalAnswersPreventReplacement()
      throws Exception {
    long id = job(0);
    mvc.perform(
            post("/admin/questionnaire/questions/batch/" + id)
                .param("expectedVersion", "0")
                .header("Fusion-Token", token)
                .contentType(MediaType.APPLICATION_JSON)
                .content("[]"))
        .andExpect(status().isOk());
    assertThat(db.jdbc.queryForObject("SELECT version FROM fc_job_post WHERE id=?", Long.class, id))
        .isEqualTo(1L);
    db.jdbc.update(
        "INSERT INTO"
            + " fc_questionnaire_answer(id,job_post_id,user_id,answers,submission_status,deleted_at)"
            + " VALUES(?,?,?,'[]',0,NOW())",
        db.id(),
        id,
        actor);
    mvc.perform(
            delete("/admin/questionnaire/questions/" + id)
                .param("expectedVersion", "1")
                .header("Fusion-Token", token))
        .andExpect(status().isConflict());
    assertThat(db.jdbc.queryForObject("SELECT version FROM fc_job_post WHERE id=?", Long.class, id))
        .isEqualTo(1L);
  }

  @Test
  void scopeAppliesToLegacyListAndEditingCannotMoveAJobOutsideScope() throws Exception {
    long mine = job(0);
    db.jdbc.update(
        "UPDATE fc_admin_permission_grant SET grant_json=? WHERE user_id=?",
        db.json(
            Map.of(
                "permissions",
                AdminPermissionService.PERMISSIONS,
                "scope",
                Map.of(
                    "sourceTypes", List.of("PLATFORM"), "jobCategories", List.of("ENTERPRISE")))),
        actor);
    mvc.perform(
            put("/admin/job-post/" + mine)
                .header("Fusion-Token", token)
                .contentType(MediaType.APPLICATION_JSON)
                .content(db.json(Map.of("expectedVersion", "0", "sourceType", "CRAWL"))))
        .andExpect(status().isForbidden());
    mvc.perform(
            get("/admin/job-post/list").param("sourceType", "CRAWL").header("Fusion-Token", token))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.data.total").value("0"));
  }

  @Test
  void grantReadReturnsExpirationAndSelfConfigurationNeedsOnlyOneSuperadmin() throws Exception {
    Instant until = Instant.parse("2030-01-01T00:00:00Z");
    mvc.perform(
            put("/admin/access/users/" + actor + "/grant")
                .header("Fusion-Token", token)
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    db.json(
                        Map.of(
                            "expectedGrantVersion",
                            "1",
                            "permissions",
                            List.of("admin.ai.use", "admin.job.read"),
                            "scope",
                            Map.of("type", "GLOBAL"),
                            "enabled",
                            true,
                            "validUntil",
                            until.toString(),
                            "reason",
                            "本地自配置测试"))))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.data.version").value("2"))
        .andExpect(jsonPath("$.data.validUntil").value(until.toString()));
    assertThat(
            db.jdbc.queryForObject(
                "SELECT COUNT(*) FROM fc_admin_audit_event WHERE resource_type='ADMIN_GRANT' AND"
                    + " resource_id=?",
                Integer.class,
                actor))
        .isEqualTo(1);
  }

  @Test
  void cityMembershipDoesNotInflateTotalAndDeadlineRulesMatchVisibility() {
    long visible = job(1), expired = job(1);
    String keyword = "city-contract-" + actor;
    db.jdbc.update(
        "UPDATE fc_job_post SET company_name=?,city_codes='[\"310100\",\"440100\"]' WHERE id=?",
        keyword,
        visible);
    db.jdbc.update(
        "UPDATE fc_job_post SET company_name=?,application_deadline=? WHERE id=?",
        keyword,
        LocalDate.now(AdminStore.ZONE).minusDays(1),
        expired);
    var result =
        analytics.query(
            actor,
            Map.of(
                "metrics",
                List.of("visible_jobs"),
                "dimensions",
                List.of("cityCode"),
                "filters",
                Map.of("keyword", keyword)));
    assertThat(AdminStore.number(((Map<?, ?>) result.get("totals")).get("visible_jobs")))
        .isEqualTo(1);
    assertThat(result.get("nonAdditive")).isEqualTo(true);
    long bucketSum =
        db.maps(result.get("buckets")).stream()
            .mapToLong(
                bucket -> AdminStore.number(((Map<?, ?>) bucket.get("values")).get("visible_jobs")))
            .sum();
    assertThat(bucketSum).isEqualTo(2);
    assertThat(result.get("captureStartedAt")).isNotNull();
  }

  @Test
  void importPublicationEventsRespectShanghaiDateRangeAndCountOnce() {
    var request = new com.fusioncareer.dto.req.JobPostRequest();
    request.setSourceType(com.fusioncareer.enums.SourceType.PLATFORM);
    request.setJobCategory(com.fusioncareer.enums.JobCategory.ENTERPRISE);
    request.setRecruitType(com.fusioncareer.enums.RecruitType.BIG_INTERNSHIP);
    request.setCompanyName("event-contract-" + actor);
    request.setPositionName("导入发布事件测试");
    request.setApplicationDeadline(LocalDate.now(AdminStore.ZONE).plusDays(30));
    publication.importPublished(actor, List.of(request), "event-import", "fake-file-hash");
    var result =
        analytics.query(
            actor,
            Map.of(
                "metrics",
                List.of("publish_events"),
                "filters",
                Map.of("keyword", request.getCompanyName()),
                "from",
                LocalDate.now(AdminStore.ZONE).toString(),
                "to",
                LocalDate.now(AdminStore.ZONE).plusDays(1).toString()));
    assertThat(AdminStore.number(((Map<?, ?>) result.get("totals")).get("publish_events")))
        .isEqualTo(1);
    assertThat(result.get("coverageStartAt")).isInstanceOf(String.class);
  }

  @Test
  void readingSessionRecoversExpiredRunWithoutRejectingItsDurableProposal() {
    long id = job(0);
    var plan =
        publication.propose(
            actor,
            Map.of(
                "command",
                "PUBLISH",
                "items",
                List.of(Map.of("jobId", Long.toString(id), "expectedVersion", "0")),
                "reason",
                "租约回收测试",
                "idempotencyKey",
                "recover-plan"));
    db.jdbc.update(
        "INSERT INTO fc_admin_ai_session(operator_id,epoch,active_run_id,lease_until,grant_version)"
            + " VALUES(?,1,'expired-run',?,1)",
        actor,
        java.sql.Timestamp.from(Instant.now().minusSeconds(10)));
    db.jdbc.update(
        "INSERT INTO"
            + " fc_admin_ai_message(id,operator_id,epoch,run_id,request_id,role,status,content,dependencies_json,grant_version)"
            + " VALUES(?,?,1,'expired-run','request','assistant','STREAMING','','{}',1)",
        db.id(),
        actor);
    assertThat(chat.session(actor).get("activeRunId")).isNull();
    assertThat(
            db.jdbc.queryForObject(
                "SELECT status FROM fc_admin_ai_message WHERE operator_id=?", String.class, actor))
        .isEqualTo("FAILED");
    assertThat(publication.read(actor, AdminStore.number(plan.get("changeSetId"))).get("status"))
        .isEqualTo("PENDING_REVIEW");
  }
}
