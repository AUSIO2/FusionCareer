package com.fusioncareer;

import cn.dev33.satoken.stp.StpInterface;
import cn.dev33.satoken.stp.StpUtil;
import com.fusioncareer.config.FudanOAuth2Properties;
import com.fusioncareer.client.PythonServiceClient;
import com.fusioncareer.dto.req.JobPostRequest;
import com.fusioncareer.dto.res.JobStructureResponse;
import com.fusioncareer.entity.UserEntity;
import com.fusioncareer.entity.UserProfileEntity;
import com.fusioncareer.enums.JobCategory;
import com.fusioncareer.enums.JobPostStatus;
import com.fusioncareer.enums.RecruitType;
import com.fusioncareer.enums.SourceType;
import com.fusioncareer.enums.UserRole;
import com.fusioncareer.enums.UserStatus;
import com.fusioncareer.service.FudanSsoService;
import com.fusioncareer.service.ResumeService;
import com.fusioncareer.service.SsoProfileSyncService;
import com.fusioncareer.service.UserService;
import com.fusioncareer.service.UserProfileService;
import com.fusioncareer.service.JobPostService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.AfterEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.boot.test.mock.mockito.SpyBean;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpMethod;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.web.client.RestTemplate;
import org.springframework.web.util.UriComponentsBuilder;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.doThrow;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class FudanSsoTest {

    private static final Path USER_INFO_SCHEMA_CAPTURE_MARKER =
            Path.of("/tmp/fusioncareer-uis-userinfo-schema.once");

    @Autowired
    private MockMvc readMockMvc;

    @Autowired
    private FudanSsoService readSsoService;

    @Autowired
    private FudanOAuth2Properties readSsoProperties;

    @Autowired
    private UserService readUserService;

    @Autowired
    private UserProfileService readProfileService;

    @Autowired
    private ResumeService readResumeService;

    @SpyBean
    private SsoProfileSyncService readProfileSyncService;

    @Autowired
    private StpInterface readRoleProvider;

    @Autowired
    private JobPostService readJobService;

    @Autowired
    private JdbcTemplate activityJdbc;

    @MockBean
    private RestTemplate readRestClient;

    @MockBean
    private PythonServiceClient readPythonClient;

    @AfterEach
    void cleanSsoUsers() throws Exception {
        Files.deleteIfExists(USER_INFO_SCHEMA_CAPTURE_MARKER);
        List<UserEntity> readUsers = readUserService.lambdaQuery()
                .likeRight(UserEntity::getStudentId, "test-")
                .or()
                .likeRight(UserEntity::getStudentId, "202600")
                .list();
        List<Long> readIds = readUsers.stream().map(UserEntity::getId).toList();
        readIds.forEach(StpUtil::logout);
        if (!readIds.isEmpty()) {
            readIds.forEach(id -> activityJdbc.update("DELETE FROM fc_user_activity_log WHERE user_id=?", id));
            readProfileService.removeByIds(readIds);
            readResumeService.removeByIds(readIds);
            readUserService.removeByIds(readIds);
        }
    }

    @Test
    void createState() {
        String createFirstState = readSsoService.createState();
        String createSecondState = readSsoService.createState();
        String readUrl = readSsoService.buildLoginUrl(createFirstState);

        assertThat(createFirstState).isNotBlank().isNotEqualTo(createSecondState);
        assertThat(readUrl).contains("state=" + createFirstState);
        assertThat(readUrl).contains("client_id=test-client");
        assertThat(readUrl).contains("redirect_uri=http://127.0.0.1:19100/fudan/callback");
    }

    @Test
    void rejectState() throws Exception {
        MvcResult readLogin = readMockMvc.perform(get("/fudan/login"))
                .andExpect(status().is3xxRedirection())
                .andReturn();
        MockHttpSession updateSession = (MockHttpSession) readLogin.getRequest().getSession(false);
        String readState = readState(readLogin);

        readMockMvc.perform(get("/fudan/callback")
                        .param("code", "test-code")
                        .param("state", "wrong-state")
                        .session(updateSession))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("http://127.0.0.1:5173/#/login?error=sso_login_failed"));

        readMockMvc.perform(get("/fudan/callback")
                        .param("code", "test-code")
                        .param("state", readState)
                        .session(updateSession))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("http://127.0.0.1:5173/#/login?error=sso_login_failed"));
        verifyNoInteractions(readRestClient);
    }

    @Test
    void hideToken() throws Exception {
        String readUrl = loginUser("test-hide");
        assertThat(readUrl).startsWith("http://127.0.0.1:5173/#/home?token=");
        assertThat(readUrl.substring(0, readUrl.indexOf('#'))).doesNotContain("token=");
    }

    @Test
    void persistEachSuccessfulSsoLoginSeparatelyFromVisits() throws Exception {
        UserEntity user = createUser("test-login-activity", UserRole.NORMAL, UserStatus.NORMAL);
        loginUser("test-login-activity");
        loginUser("test-login-activity");

        assertThat(activityJdbc.queryForObject("""
                SELECT COUNT(*) FROM fc_user_activity_log
                WHERE user_id=? AND event_type='LOGIN' AND source='SSO'
                  AND user_role=0 AND has_school_identity=1
                """, Long.class, user.getId())).isEqualTo(2L);
        assertThat(activityJdbc.queryForObject("""
                SELECT COUNT(*) FROM fc_user_activity_log WHERE user_id=? AND event_type='VISIT'
                """, Long.class, user.getId())).isZero();
    }

    @Test
    void routeAdmin() throws Exception {
        createUser("test-admin-target", UserRole.ADMIN, UserStatus.NORMAL);

        assertThat(loginUser("test-admin-target", "admin"))
                .startsWith("http://127.0.0.1:5173/#/admin?token=")
                .doesNotContain("notice=");
    }

    @Test
    void routeSuperAdmin() throws Exception {
        createUser("test-super-admin-target", UserRole.SUPERADMIN, UserStatus.NORMAL);
        assertThat(loginUser("test-super-admin-target", "admin"))
                .startsWith("http://127.0.0.1:5173/#/admin?token=");
    }

    @Test
    void rejectAdminTarget() throws Exception {
        createUser("test-normal-target", UserRole.NORMAL, UserStatus.NORMAL);

        assertThat(loginUser("test-normal-target", "admin"))
                .startsWith("http://127.0.0.1:5173/#/home?token=")
                .endsWith("&notice=admin_forbidden");
    }

    @Test
    void normalizeTarget() throws Exception {
        createUser("test-invalid-target", UserRole.ADMIN, UserStatus.NORMAL);

        assertThat(loginUser("test-invalid-target", "unexpected"))
                .startsWith("http://127.0.0.1:5173/#/home?token=");
    }

    @Test
    void logoutSession() throws Exception {
        String readUrl = loginUser("test-logout");
        String readToken = readUrl.substring(readUrl.indexOf("token=") + 6);

        readMockMvc.perform(post("/fudan/logout").header("Fusion-Token", readToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.redirectUrl").isNotEmpty());
        readMockMvc.perform(get("/user/profile/get").header("Fusion-Token", readToken))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void readUser() throws Exception {
        UserEntity createUser = createUser("test-normal", UserRole.NORMAL, UserStatus.NORMAL);
        String readUrl = loginUser("test-normal");
        String readToken = readUrl.substring(readUrl.indexOf("token=") + 6);

        readMockMvc.perform(get("/user/me").header("Fusion-Token", readToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.id").value(String.valueOf(createUser.getId())))
                .andExpect(jsonPath("$.data.role").value("NORMAL"))
                .andExpect(jsonPath("$.data.status").value("NORMAL"));
    }

    @Test
    void captureSchemaOnceWithoutLoginOrPersistence() throws Exception {
        Files.deleteIfExists(USER_INFO_SCHEMA_CAPTURE_MARKER);
        Files.createFile(USER_INFO_SCHEMA_CAPTURE_MARKER);

        assertThat(loginPayload("""
                {"user_type":"本校学生","user_id":"test-capture","user_name":"测试用户",
                "mobile":"13800000000","sessionId":"test-session","department":"100286",
                "email":"user@example.test"}
                """))
                .isEqualTo("http://127.0.0.1:5173/#/login?notice=sso_schema_captured");

        assertThat(Files.exists(USER_INFO_SCHEMA_CAPTURE_MARKER)).isFalse();
        assertThat(readUserService.lambdaQuery()
                .eq(UserEntity::getStudentId, "test-capture").count()).isZero();
    }

    @Test
    void createProfileFromObservedV3Fields() throws Exception {
        String readUrl = loginPayload("""
                {"user_type":"本校学生","user_id":"test-clean","user_name":"测试用户",
                "mobile":"13800000000","sessionId":"test-session","department":"100286",
                "email":"user@example.test","userId":"guessed-account",
                "realName":"猜测姓名","phone":"guessed-phone","mail":"guessed-mail",
                "majorName":"猜测专业","data":{"user_id":"nested-account"}}
                """);
        String readToken = readUrl.substring(readUrl.indexOf("token=") + 6);

        UserEntity readUser = readUserService.lambdaQuery()
                .eq(UserEntity::getStudentId, "test-clean").one();
        UserProfileEntity readProfile = readProfileService.getById(readUser.getId());
        assertThat(readProfile.getRealName()).isEqualTo("测试用户");
        assertThat(readProfile.getPhone()).isEqualTo("13800000000");
        assertThat(readProfile.getEmail()).isEqualTo("user@example.test");
        assertThat(readProfile.getMajor()).isNull();
        assertThat(readUser.getUsername()).isEqualTo("测试用户");
        assertThat(readUser.getRole()).isEqualTo(UserRole.NORMAL);
        assertThat(readResumeService.getById(readUser.getId())).isNotNull();
        readMockMvc.perform(get("/personal-space/profile").header("Fusion-Token", readToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.realName").value("测试用户"))
                .andExpect(jsonPath("$.data.phone").value("13800000000"))
                .andExpect(jsonPath("$.data.email").value("user@example.test"))
                .andExpect(jsonPath("$.data.major").isEmpty());
    }

    @Test
    void repairProfileOnLogin() throws Exception {
        UserEntity readUser = createUser("test-repair", UserRole.NORMAL, UserStatus.NORMAL);
        UserProfileEntity createProfile = new UserProfileEntity();
        createProfile.setUserId(readUser.getId());
        createProfile.setRealName("test-repair");
        createProfile.setPhone(" ");
        createProfile.setEmail(null);
        createProfile.setMajor("用户填写的专业");
        readProfileService.save(createProfile);
        loginPayload("""
                {"user_id":"test-repair","user_name":"修复用户",
                "mobile":"13800000001","email":"user@example.test",
                "department":"100286","majorName":"猜测专业"}
                """);

        UserProfileEntity readProfile = readProfileService.getById(readUser.getId());
        assertThat(readProfile.getRealName()).isEqualTo("修复用户");
        assertThat(readProfile.getPhone()).isEqualTo("13800000001");
        assertThat(readProfile.getEmail()).isEqualTo("user@example.test");
        assertThat(readProfile.getMajor()).isEqualTo("用户填写的专业");
        assertThat(readUserService.getById(readUser.getId()).getUsername()).isEqualTo("修复用户");
    }

    @Test
    void rejectGuessedOrNestedIdentityFields() throws Exception {
        assertThat(loginPayload("""
                {"userId":"test-guessed","sub":"test-sub","uid":"test-uid",
                "username":"test-username","userName":"猜测姓名",
                "data":{"user_id":"test-nested","user_name":"嵌套姓名"}}
                """))
                .isEqualTo("http://127.0.0.1:5173/#/login?error=sso_login_failed");
        assertThat(readUserService.lambdaQuery()
                .likeRight(UserEntity::getStudentId, "test-").count()).isZero();
    }

    @Test
    void optionalProfileConstraintFailureDoesNotBlockLogin() throws Exception {
        UserEntity readUser = createUser("test-sync-failure", UserRole.NORMAL, UserStatus.NORMAL);
        doThrow(new DataIntegrityViolationException("simulated optional profile failure"))
                .when(readProfileSyncService).syncExisting(
                        eq(readUser.getId()), eq("test-sync-failure"), any(), any(), any());

        String readUrl = loginUser("test-sync-failure");
        String readToken = readUrl.substring(readUrl.indexOf("token=") + 6);

        assertThat(readUrl).startsWith("http://127.0.0.1:5173/#/home?token=");
        readMockMvc.perform(get("/user/me").header("Fusion-Token", readToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.id").value(readUser.getId().toString()));
    }

    @Test
    void selectCanonicalRealName() throws Exception {
        loginPayload("""
                {"user_id":"202600001","user_name":"张同学",
                "userName":"202600001","name":"２０２６００００１","realName":"猜测姓名"}
                """);
        UserEntity readUser = readUserService.lambdaQuery().eq(UserEntity::getStudentId, "202600001").one();
        assertThat(readUser.getUsername()).isEqualTo("张同学");
        assertThat(readProfileService.getById(readUser.getId()).getRealName()).isEqualTo("张同学");
        assertThat(readUserService.getUserById(readUser.getId()).getRealName()).isEqualTo("张同学");
    }

    @Test
    void skipInvalidName() throws Exception {
        loginPayload("{\"user_id\":\"202600002\",\"user_name\":\"２０２６００００２\",\"cn\":\"李同学\"}");
        UserEntity readUser = readUserService.lambdaQuery().eq(UserEntity::getStudentId, "202600002").one();
        assertThat(readProfileService.getById(readUser.getId()).getRealName()).isNull();
        assertThat(readUser.getUsername()).isEqualTo("202600002");
    }

    @Test
    void repairBlankName() throws Exception {
        UserEntity readUser = createUser("test-blank", UserRole.NORMAL, UserStatus.NORMAL);
        UserProfileEntity createProfile = new UserProfileEntity();
        createProfile.setUserId(readUser.getId());
        createProfile.setRealName(" ");
        readProfileService.save(createProfile);
        loginPayload("{\"user_id\":\"test-blank\",\"user_name\":\"王同学\"}");
        assertThat(readProfileService.getById(readUser.getId()).getRealName()).isEqualTo("王同学");
        createProfile.setRealName("用户填写的姓名");
        readProfileService.updateById(createProfile);
        loginPayload("{\"user_id\":\"test-blank\",\"user_name\":\"UIS 新姓名\"}");
        assertThat(readProfileService.getById(readUser.getId()).getRealName()).isEqualTo("用户填写的姓名");
    }

    @Test
    void omitMissingName() throws Exception {
        loginPayload("{\"user_id\":\"202600003\",\"userName\":\"猜测姓名\"}");
        UserEntity readUser = readUserService.lambdaQuery().eq(UserEntity::getStudentId, "202600003").one();
        assertThat(readProfileService.getById(readUser.getId()).getRealName()).isNull();
        assertThat(readUserService.getUserById(readUser.getId()).getRealName()).isNull();
    }

    @Test
    void readRoles() {
        UserEntity createUser = createUser("test-admin", UserRole.ADMIN, UserStatus.NORMAL);

        assertThat(readRoleProvider.getRoleList(createUser.getId(), "login"))
                .containsExactly("ADMIN");
    }

    @Test
    void rejectDisabled() throws Exception {
        UserEntity user = createUser("test-disabled", UserRole.ADMIN, UserStatus.DISABLED);

        assertThat(loginUser("test-disabled"))
                .isEqualTo("http://127.0.0.1:5173/#/login?error=sso_login_failed");
        assertThat(activityJdbc.queryForObject(
                "SELECT COUNT(*) FROM fc_user_activity_log WHERE user_id=?", Long.class, user.getId())).isZero();
    }

    @Test
    void rejectNormal() throws Exception {
        createUser("test-role-normal", UserRole.NORMAL, UserStatus.NORMAL);
        String readUrl = loginUser("test-role-normal");
        String readToken = readUrl.substring(readUrl.indexOf("token=") + 6);

        readMockMvc.perform(get("/admin/job-post/list").header("Fusion-Token", readToken))
                .andExpect(status().isForbidden());
    }

    @Test
    void allowAdmin() throws Exception {
        createUser("test-role-admin", UserRole.ADMIN, UserStatus.NORMAL);
        String readUrl = loginUser("test-role-admin");
        String readToken = readUrl.substring(readUrl.indexOf("token=") + 6);

        readMockMvc.perform(get("/admin/job-post/list").header("Fusion-Token", readToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));
    }

    @Test
    void manageUsers() throws Exception {
        UserEntity createAdmin = createUser("test-user-admin", UserRole.SUPERADMIN, UserStatus.NORMAL);
        UserEntity updateUser = createUser("test-user-target", UserRole.NORMAL, UserStatus.NORMAL);
        String readUrl = loginUser("test-user-admin");
        String readToken = readUrl.substring(readUrl.indexOf("token=") + 6);

        readMockMvc.perform(get("/admin/user/list")
                        .header("Fusion-Token", readToken)
                        .param("username", "test-user-target"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.total").value(1))
                .andExpect(jsonPath("$.data.list[0].studentId").value("test-user-target"))
                .andExpect(jsonPath("$.data.list[0].role").value("NORMAL"));

        readMockMvc.perform(put("/admin/user/{id}/role", updateUser.getId())
                        .header("Fusion-Token", readToken)
                        .param("role", "ADMIN"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.role").value("ADMIN"));
        assertThat(readUserService.getById(updateUser.getId()).getRole()).isEqualTo(UserRole.ADMIN);

        readMockMvc.perform(put("/admin/user/{id}/role", createAdmin.getId())
                        .header("Fusion-Token", readToken)
                        .param("role", "NORMAL"))
                .andExpect(status().isBadRequest());
        assertThat(readUserService.getById(createAdmin.getId()).getRole()).isEqualTo(UserRole.SUPERADMIN);
    }

    @Test
    void rejectExport() throws Exception {
        createUser("test-export-normal", UserRole.NORMAL, UserStatus.NORMAL);
        String readUrl = loginUser("test-export-normal");
        String readToken = readUrl.substring(readUrl.indexOf("token=") + 6);

        readMockMvc.perform(get("/admin/questionnaire/answers/job/1/export")
                        .header("Fusion-Token", readToken))
                .andExpect(status().isForbidden());
    }

    @Test
    void structureJob() throws Exception {
        createUser("test-structure-admin", UserRole.ADMIN, UserStatus.NORMAL);
        String readUrl = loginUser("test-structure-admin");
        String readToken = readUrl.substring(readUrl.indexOf("token=") + 6);
        JobPostRequest createJob = new JobPostRequest();
        createJob.setSourceType(SourceType.CRAWL);
        createJob.setCompanyName("示例公司");
        createJob.setPositionName("编辑");
        createJob.setJobCategory(JobCategory.ENTERPRISE);
        createJob.setRecruitType(RecruitType.OTHER);
        createJob.setStatus(JobPostStatus.PUBLISHED);
        JobStructureResponse readResponse = new JobStructureResponse();
        readResponse.setJobs(List.of(createJob));
        when(readPythonClient.structureJob(any())).thenReturn(readResponse);
        long readCount = readJobService.count();

        readMockMvc.perform(post("/admin/job-post/structure")
                        .header("Fusion-Token", readToken)
                        .contentType("application/json")
                        .content("{\"text\":\"招聘编辑\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.jobs[0].sourceType").value("PLATFORM"))
                .andExpect(jsonPath("$.data.jobs[0].status").value("OFFLINE"));
        assertThat(readJobService.count()).isEqualTo(readCount);
    }

    private String readState(MvcResult readLogin) {
        String readUrl = readLogin.getResponse().getRedirectedUrl();
        return UriComponentsBuilder.fromUriString(readUrl).build()
                .getQueryParams().getFirst("state");
    }

    private String loginUser(String readStudentId) throws Exception {
        return loginUser(readStudentId, null);
    }

    private String loginUser(String readStudentId, String readTarget) throws Exception {
        mockIdentity(readStudentId);
        return loginCallback(readTarget);
    }

    private String loginPayload(String readPayload) throws Exception {
        mockIdentityPayload(readPayload);
        return loginCallback(null);
    }

    private String loginCallback(String readTarget) throws Exception {
        var createLogin = get("/fudan/login");
        if (readTarget != null) {
            createLogin.param("target", readTarget);
        }
        MvcResult readLogin = readMockMvc.perform(createLogin).andReturn();
        MockHttpSession updateSession = (MockHttpSession) readLogin.getRequest().getSession(false);
        MvcResult readCallback = readMockMvc.perform(get("/fudan/callback")
                        .param("code", "test-code")
                        .param("state", readState(readLogin))
                        .session(updateSession))
                .andExpect(status().is3xxRedirection())
                .andReturn();
        return readCallback.getResponse().getRedirectedUrl();
    }

    private UserEntity createUser(String createStudentId, UserRole createRole, UserStatus createStatus) {
        UserEntity createUser = new UserEntity();
        createUser.setUsername(createStudentId);
        createUser.setStudentId(createStudentId);
        createUser.setRole(createRole);
        createUser.setStatus(createStatus);
        readUserService.save(createUser);
        return createUser;
    }

    private void mockIdentity(String readStudentId) {
        mockIdentityPayload("{\"user_id\":\"" + readStudentId
                + "\",\"user_name\":\"Test User\"}");
    }

    private void mockIdentityPayload(String readPayload) {
        when(readRestClient.exchange(
                eq(readSsoProperties.getTokenUrl()),
                eq(HttpMethod.POST),
                any(HttpEntity.class),
                eq(String.class)))
                .thenReturn(ResponseEntity.ok("{\"access_token\":\"test-access-token\"}"));
        when(readRestClient.exchange(
                eq(readSsoProperties.getUserInfoUrl()),
                eq(HttpMethod.GET),
                any(HttpEntity.class),
                eq(String.class)))
                .thenReturn(ResponseEntity.ok(readPayload));
    }
}
