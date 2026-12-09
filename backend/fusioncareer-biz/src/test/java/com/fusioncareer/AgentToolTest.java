package com.fusioncareer;

import com.fusioncareer.client.PythonServiceClient;
import com.fusioncareer.config.AgentContextProperties;
import com.fusioncareer.dto.req.AiMessageRequest;
import com.fusioncareer.dto.req.AiInteraction;
import com.fusioncareer.dto.req.JobPostRequest;
import com.fusioncareer.dto.req.JobPostQuestionRequest;
import com.fusioncareer.dto.req.QuestionnaireReviewRequest;
import com.fusioncareer.dto.req.ResumeRequest;
import com.fusioncareer.dto.req.UserProfileRequest;
import com.fusioncareer.dto.res.ResumeFileResponse;
import com.fusioncareer.dto.res.ResumeParseResponse;
import com.fusioncareer.dto.res.UserChangeActionResponse;
import com.fusioncareer.entity.UserEntity;
import com.fusioncareer.enums.ChangeActionStatus;
import com.fusioncareer.enums.ChangeOperation;
import com.fusioncareer.enums.ChangeResourceType;
import com.fusioncareer.enums.JobCategory;
import com.fusioncareer.enums.JobPostStatus;
import com.fusioncareer.enums.QuestionType;
import com.fusioncareer.enums.QuestionnaireSubmissionStatus;
import com.fusioncareer.enums.RecruitType;
import com.fusioncareer.enums.UserRole;
import com.fusioncareer.enums.UserStatus;
import com.fusioncareer.exception.ServiceException;
import com.fusioncareer.service.AgentContextService;
import com.fusioncareer.service.AgentToolService;
import com.fusioncareer.service.AiChatService;
import com.fusioncareer.service.JobPostService;
import com.fusioncareer.service.JobPostQuestionService;
import com.fusioncareer.service.PersonalSpaceService;
import com.fusioncareer.service.QuestionnaireAnswerService;
import com.fusioncareer.service.ResumeService;
import com.fusioncareer.service.ResumeFileService;
import com.fusioncareer.service.UserProfileService;
import com.fusioncareer.service.UserService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Transactional
class AgentToolTest {

    private static final List<String> READ_SCOPES = List.of(
            "space:read", "account:read", "profile:read", "resume:read",
            "file:read", "memory:read", "application:read", "job:search",
            "job:read", "questionnaire:read", "history:read",
            "profile:propose", "resume:propose", "memory:propose", "file:propose",
            "questionnaire:propose");

    @Autowired MockMvc readMvc;
    @Autowired UserService readUsers;
    @Autowired UserProfileService readProfiles;
    @Autowired ResumeService readResumes;
    @Autowired ResumeFileService readFiles;
    @Autowired AiChatService manageChat;
    @Autowired AgentContextService contextService;
    @Autowired AgentToolService runTools;
    @Autowired AgentContextProperties contextProperties;
    @Autowired JobPostService readJobs;
    @Autowired JobPostQuestionService readQuestions;
    @Autowired QuestionnaireAnswerService manageAnswers;
    @Autowired PersonalSpaceService manageSpace;

    @MockBean PythonServiceClient readPythonClient;

    private UserEntity createUser;
    private AiChatService.RunStart createRun;
    private String createContext;
    private final List<Long> cleanupFileIds = new ArrayList<>();

    @BeforeEach
    void createContext() {
        createUser = new UserEntity();
        createUser.setUsername("tool-user");
        createUser.setStudentId("tool-student");
        createUser.setRole(UserRole.NORMAL);
        createUser.setStatus(UserStatus.NORMAL);
        createUser.setCreatedAt(LocalDateTime.now());
        readUsers.save(createUser);

        UserProfileRequest createProfile = new UserProfileRequest();
        createProfile.setRealName("工具用户");
        createProfile.setMajor("新闻学");
        createProfile.setPhone("13800000000");
        readProfiles.saveOrUpdateProfile(createUser.getId(), createProfile);
        ResumeRequest createResume = new ResumeRequest();
        createResume.setSkills("Java");
        readResumes.saveOrUpdateResume(createUser.getId(), createResume);

        createRun = manageChat.startRun(
                createUser.getId(), new AiMessageRequest("tool-request", "读取我的资料", List.of()));
        createContext = contextService.issueContext(
                createUser.getId(), createRun.assistantMessage().runId(),
                createRun.session().epoch(), createRun.userMessage().requestId(), READ_SCOPES);
    }

    @AfterEach
    void cleanupFiles() {
        for (Long readFileId : cleanupFileIds) {
            try {
                readFiles.purge(createUser.getId(), readFileId);
            } catch (RuntimeException ignored) {
                // 测试断言失败时也尽量清理磁盘文件。
            }
        }
        cleanupFileIds.clear();
    }

    @Test
    void readOwnResources() throws Exception {
        Object readProfile = runTools.executeTool(createContext, "get_my_profile", Map.of());
        assertThat(readProfile).extracting("userId", "realName", "major")
                .containsExactly(createUser.getId(), "工具用户", "新闻学");
        Object readResume = runTools.executeTool(createContext, "get_my_resume", Map.of());
        assertThat(readResume).extracting("userId", "skills")
                .containsExactly(createUser.getId(), "Java");

        readMvc.perform(post("/internal/agent/tools/get_my_profile")
                        .header("X-Internal-Token", "test-internal")
                        .header("X-Agent-Context", createContext)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.userId").value(createUser.getId().toString()))
                .andExpect(jsonPath("$.data.major").value("新闻学"));
        readMvc.perform(post("/internal/agent/tools/get_my_profile")
                        .header("X-Agent-Context", createContext)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isForbidden());

        assertThatThrownBy(() -> runTools.executeTool(
                createContext, "get_my_profile", Map.of("userId", "1")))
                .isInstanceOf(ServiceException.class)
                .hasMessageContaining("不允许");
    }

    @Test
    void rejectInvalidContexts() {
        String readProfileOnly = contextService.issueContext(
                createUser.getId(), createRun.assistantMessage().runId(),
                createRun.session().epoch(), createRun.userMessage().requestId(),
                List.of("profile:read"));
        assertThatThrownBy(() -> runTools.executeTool(
                readProfileOnly, "get_my_resume", Map.of()))
                .isInstanceOf(ServiceException.class)
                .hasMessageContaining("AgentContext");
        assertThatThrownBy(() -> runTools.executeTool(
                readProfileOnly,
                "propose_profile_patch",
                Map.of(
                        "changes", List.of(Map.of(
                                "field", "major", "operation", "SET", "value", "法学")),
                        "reason", "缺少写 scope"),
                "call-no-write-scope"))
                .isInstanceOf(ServiceException.class)
                .hasMessageContaining("AgentContext");
        assertThatThrownBy(() -> runTools.executeTool(
                createContext + "x", "get_my_profile", Map.of()))
                .isInstanceOf(ServiceException.class)
                .hasMessageContaining("AgentContext");

        String readWrongRun = contextService.issueContext(
                createUser.getId(), "00000000-0000-0000-0000-000000000000",
                createRun.session().epoch(), createRun.userMessage().requestId(), READ_SCOPES);
        assertThatThrownBy(() -> runTools.executeTool(
                readWrongRun, "get_my_profile", Map.of()))
                .isInstanceOf(ServiceException.class);

        manageChat.clearSession(createUser.getId());
        assertThatThrownBy(() -> runTools.executeTool(
                createContext, "get_my_profile", Map.of()))
                .isInstanceOf(ServiceException.class);
    }

    @Test
    void rejectExpiredContext() {
        long readTtl = contextProperties.getTtlSeconds();
        try {
            contextProperties.setTtlSeconds(-1);
            String readExpired = contextService.issueContext(
                    createUser.getId(), createRun.assistantMessage().runId(),
                    createRun.session().epoch(), createRun.userMessage().requestId(), READ_SCOPES);
            assertThatThrownBy(() -> runTools.executeTool(
                    readExpired, "get_my_profile", Map.of()))
                    .isInstanceOf(ServiceException.class)
                    .hasMessageContaining("AgentContext");
        } finally {
            contextProperties.setTtlSeconds(readTtl);
        }
    }

    @Test
    @SuppressWarnings("unchecked")
    void searchVisibleJobs() {
        JobPostRequest createPublished = createJob("可见岗位", JobPostStatus.PUBLISHED);
        Long readPublishedId = readJobs.createJobPost(createPublished).getId();
        JobPostRequest createOffline = createJob("隐藏岗位", JobPostStatus.OFFLINE);
        Long readOfflineId = readJobs.createJobPost(createOffline).getId();

        Map<String, Object> readResult = (Map<String, Object>) runTools.executeTool(
                createContext, "search_jobs", Map.of("keyword", "岗位", "size", 10));
        List<Map<String, Object>> readJobList = (List<Map<String, Object>>) readResult.get("jobs");
        assertThat(readJobList).extracting(readJob -> readJob.get("id"))
                .contains(readPublishedId.toString())
                .doesNotContain(readOfflineId.toString());
        assertThat(readJobList.get(0))
                .doesNotContainKeys("createdBy", "recycleReason", "recycledAt",
                        "jobTags", "favorited");
        assertThatThrownBy(() -> runTools.executeTool(
                createContext, "get_job", Map.of("jobId", readOfflineId.toString())))
                .isInstanceOf(ServiceException.class)
                .hasMessageContaining("不可见");
    }

    @Test
    @SuppressWarnings("unchecked")
    void proposeProfileRequiresUserConfirmationAndSupportsRevert() {
        Map<String, Object> createArgs = Map.of(
                "changes", List.of(
                        Map.of("field", "major", "operation", "SET", "value", "人工智能"),
                        Map.of("field", "phone", "operation", "SET", "value", "13800138000")),
                "reason", "按用户要求更新求职资料");

        Map<String, Object> readProposal = (Map<String, Object>) runTools.executeTool(
                createContext, "propose_profile_patch", createArgs, "call-profile-1");
        Long readActionId = Long.valueOf(String.valueOf(readProposal.get("actionId")));
        assertThat(readProposal)
                .containsEntry("status", ChangeActionStatus.PENDING)
                .containsEntry("requiresConfirmation", true);
        var readConfirmation = manageSpace.readConfirmation(createUser.getId(), readActionId);
        assertThat(readConfirmation.requiresConfirmation()).isTrue();
        assertThat(readConfirmation.changes())
                .filteredOn(readChange -> "major".equals(readChange.field()))
                .singleElement().satisfies(readChange -> {
                    assertThat(readChange.beforeDisplay()).isEqualTo("新闻学");
                    assertThat(readChange.afterDisplay()).isEqualTo("人工智能");
                    assertThat(readChange.beforeMasked()).isFalse();
                });
        assertThat(readConfirmation.changes())
                .filteredOn(readChange -> "phone".equals(readChange.field()))
                .singleElement().satisfies(readChange -> {
                    assertThat(readChange.beforeDisplay()).endsWith("0000");
                    assertThat(readChange.beforeDisplay()).doesNotContain("13800000000");
                    assertThat(readChange.afterDisplay()).isEqualTo("13800138000");
                    assertThat(readChange.beforeMasked()).isTrue();
                });
        assertThat(readProfiles.getProfile(createUser.getId()).getMajor()).isEqualTo("新闻学");

        Map<String, Object> readRetry = (Map<String, Object>) runTools.executeTool(
                createContext, "propose_profile_patch", createArgs, "call-profile-1");
        assertThat(String.valueOf(readRetry.get("actionId")))
                .isEqualTo(readActionId.toString());
        assertThatThrownBy(() -> runTools.executeTool(
                createContext,
                "propose_profile_patch",
                Map.of(
                        "changes", List.of(Map.of(
                                "field", "major", "operation", "SET", "value", "社会学")),
                        "reason", "不同参数"),
                "call-profile-1"))
                .isInstanceOf(ServiceException.class)
                .hasMessageContaining("幂等键");

        UserChangeActionResponse readApplied = manageSpace.confirmAction(
                createUser.getId(), readActionId);
        assertThat(readApplied.status()).isEqualTo(ChangeActionStatus.APPLIED);
        assertThat(readProfiles.getProfile(createUser.getId()).getMajor()).isEqualTo("人工智能");
        assertThat(readProfiles.getProfile(createUser.getId()).getPhone()).isEqualTo("13800138000");

        UserChangeActionResponse readRevert = manageSpace.createRevert(
                createUser.getId(), readActionId);
        manageSpace.confirmAction(createUser.getId(), readRevert.id());
        assertThat(readProfiles.getProfile(createUser.getId()).getMajor()).isEqualTo("新闻学");
        assertThat(readProfiles.getProfile(createUser.getId()).getPhone())
                .isEqualTo("13800000000");

        assertThatThrownBy(() -> runTools.executeTool(
                createContext, "confirm_action", Map.of("actionId", readActionId), "call-confirm"))
                .isInstanceOf(ServiceException.class)
                .hasMessageContaining("不存在");
    }

    @Test
    @SuppressWarnings("unchecked")
    void proposeResumeAndMemoryStayPendingUntilConfirmed() {
        Map<String, Object> readResumeProposal = (Map<String, Object>) runTools.executeTool(
                createContext,
                "propose_resume_patch",
                Map.of(
                        "changes", List.of(Map.of(
                                "field", "skills", "operation", "SET", "value", "Java, Python")),
                        "reason", "补充技能"),
                "call-resume-1");
        assertThat(readResumes.getResume(createUser.getId()).getSkills()).isEqualTo("Java");
        manageSpace.confirmAction(createUser.getId(), Long.valueOf(
                String.valueOf(readResumeProposal.get("actionId"))));
        assertThat(readResumes.getResume(createUser.getId()).getSkills()).isEqualTo("Java, Python");

        Map<String, Object> readMemoryProposal = (Map<String, Object>) runTools.executeTool(
                createContext,
                "propose_memory_patch",
                Map.of(
                        "changes", List.of(Map.of(
                                "field", "targetCities",
                                "operation", "SET",
                                "value", List.of("上海", "杭州"))),
                        "reason", "记住目标城市"),
                "call-memory-1");
        assertThat(manageSpace.readMemory(createUser.getId()).entries()).isEmpty();
        manageSpace.confirmAction(createUser.getId(), Long.valueOf(
                String.valueOf(readMemoryProposal.get("actionId"))));
        assertThat(manageSpace.readMemory(createUser.getId()).entries().get("targetCities").value())
                .isEqualTo(List.of("上海", "杭州"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void rejectPendingProposalWhenAgentRunFails() {
        Map<String, Object> readProposal = (Map<String, Object>) runTools.executeTool(
                createContext,
                "propose_profile_patch",
                Map.of(
                        "changes", List.of(Map.of(
                                "field", "major", "operation", "SET", "value", "法学")),
                        "reason", "运行失败前创建的提案"),
                "call-profile-failed");
        Long readActionId = Long.valueOf(String.valueOf(readProposal.get("actionId")));

        assertThat(manageChat.failRun(
                createUser.getId(),
                createRun.session().epoch(),
                createRun.assistantMessage().runId(),
                "TEST_FAILURE")).isTrue();
        assertThat(manageSpace.readAction(createUser.getId(), readActionId).status())
                .isEqualTo(ChangeActionStatus.REJECTED);
        assertThatThrownBy(() -> manageSpace.confirmAction(createUser.getId(), readActionId))
                .isInstanceOf(ServiceException.class)
                .hasMessageContaining("不可确认");
        assertThat(readProfiles.getProfile(createUser.getId()).getMajor()).isEqualTo("新闻学");
    }

    @Test
    @SuppressWarnings("unchecked")
    void proposeFileDeleteKeepsBlobAndSupportsRevert() {
        ResumeFileResponse createFile = readFiles.upload(
                createUser.getId(),
                new MockMultipartFile(
                        "file",
                        "agent-tool.pdf",
                        "application/pdf",
                        "%PDF-agent-tool".getBytes(StandardCharsets.UTF_8)));
        try {
            Map<String, Object> readProposal = (Map<String, Object>) runTools.executeTool(
                    createContext,
                    "propose_file_delete",
                    Map.of(
                            "fileId", createFile.getId().toString(),
                            "reason", "删除不再使用的简历文件"),
                    "call-file-delete-1");
            Long readActionId = Long.valueOf(String.valueOf(readProposal.get("actionId")));
            assertThat(readProposal)
                    .containsEntry("status", ChangeActionStatus.PENDING)
                    .containsEntry("resourceType", ChangeResourceType.RESUME_FILE);
            assertThat(readFiles.getOwnFile(createUser.getId(), createFile.getId()))
                    .extracting("deletedAt").isNull();

            manageSpace.confirmAction(createUser.getId(), readActionId);
            assertThat(readFiles.getOwnFileIncludingDeleted(
                    createUser.getId(), createFile.getId()).getDeletedAt()).isNotNull();
            assertThat(readFiles.loadAsResource(
                    readFiles.getOwnFileIncludingDeleted(
                            createUser.getId(), createFile.getId()).getStoragePath()).exists())
                    .isTrue();

            UserChangeActionResponse readRevert = manageSpace.createRevert(
                    createUser.getId(), readActionId);
            assertThat(readRevert.items()).singleElement()
                    .extracting(UserChangeActionResponse.Item::operation)
                    .isEqualTo(ChangeOperation.RESTORE);
            manageSpace.confirmAction(createUser.getId(), readRevert.id());
            assertThat(readFiles.getOwnFile(createUser.getId(), createFile.getId()).getDeletedAt())
                    .isNull();

            UserChangeActionResponse readReapply = manageSpace.createRevert(
                    createUser.getId(), readRevert.id());
            assertThat(readReapply.items()).singleElement()
                    .extracting(UserChangeActionResponse.Item::operation)
                    .isEqualTo(ChangeOperation.SOFT_DELETE);
            manageSpace.confirmAction(createUser.getId(), readReapply.id());
            assertThat(readFiles.getOwnFileIncludingDeleted(
                    createUser.getId(), createFile.getId()).getDeletedAt()).isNotNull();

            Map<String, Object> readRestoreProposal = (Map<String, Object>) runTools.executeTool(
                    createContext,
                    "propose_file_restore",
                    Map.of(
                            "fileId", createFile.getId().toString(),
                            "reason", "恢复误删的简历文件"),
                    "call-file-restore-1");
            Long readRestoreActionId = Long.valueOf(
                    String.valueOf(readRestoreProposal.get("actionId")));
            assertThat(readFiles.getOwnFileIncludingDeleted(
                    createUser.getId(), createFile.getId()).getDeletedAt()).isNotNull();
            manageSpace.confirmAction(createUser.getId(), readRestoreActionId);
            assertThat(readFiles.getOwnFile(createUser.getId(), createFile.getId()).getDeletedAt())
                    .isNull();
            UserChangeActionResponse readUndoRestore = manageSpace.createRevert(
                    createUser.getId(), readRestoreActionId);
            manageSpace.confirmAction(createUser.getId(), readUndoRestore.id());
            assertThat(readFiles.getOwnFileIncludingDeleted(
                    createUser.getId(), createFile.getId()).getDeletedAt()).isNotNull();
        } finally {
            readFiles.purge(createUser.getId(), createFile.getId());
        }
    }

    @Test
    @SuppressWarnings("unchecked")
    void proposeQuestionnaireDraftSubmitAndReviewedWithdrawal() {
        Long readJobId = readJobs.createJobPost(
                createJob("问卷提案岗位", JobPostStatus.PUBLISHED)).getId();
        JobPostQuestionRequest createQuestion = new JobPostQuestionRequest();
        createQuestion.setSortOrder(1);
        createQuestion.setTitle("自我介绍");
        createQuestion.setQuestionType(QuestionType.TEXT);
        createQuestion.setRequired(true);
        Long readQuestionId = readQuestions.saveQuestions(
                readJobId, List.of(createQuestion)).get(0).getId();
        ResumeFileResponse createAttachment = readFiles.upload(
                createUser.getId(),
                new MockMultipartFile(
                        "file",
                        "questionnaire.pdf",
                        "application/pdf",
                        "%PDF-questionnaire".getBytes(StandardCharsets.UTF_8)));
        cleanupFileIds.add(createAttachment.getId());

        List<Map<String, Object>> createDraftAnswers = List.of(
                Map.of("questionId", readQuestionId.toString(), "value", "草稿回答"),
                Map.of(
                        "questionId", "0",
                        "value", Map.of("fileId", createAttachment.getId().toString())));

        Map<String, Object> readDraftProposal = (Map<String, Object>) runTools.executeTool(
                createContext,
                "propose_questionnaire_draft",
                Map.of(
                        "jobPostId", readJobId.toString(),
                        "answers", createDraftAnswers,
                        "reason", "保存问卷草稿"),
                "call-questionnaire-draft");
        Long readDraftActionId = Long.valueOf(
                String.valueOf(readDraftProposal.get("actionId")));
        assertThat(manageAnswers.getByUserAndJobPost(createUser.getId(), readJobId)).isNull();

        manageSpace.confirmAction(createUser.getId(), readDraftActionId);
        assertThat(manageAnswers.getByUserAndJobPost(createUser.getId(), readJobId))
                .satisfies(readAnswer -> {
                    assertThat(readAnswer.getSubmissionStatus())
                            .isEqualTo(QuestionnaireSubmissionStatus.DRAFT);
                    assertThat(readAnswer.getAnswers()).contains("草稿回答");
                });

        UserChangeActionResponse readDraftRevert = manageSpace.createRevert(
                createUser.getId(), readDraftActionId);
        manageSpace.confirmAction(createUser.getId(), readDraftRevert.id());
        assertThat(manageAnswers.getByUserAndJobPost(createUser.getId(), readJobId)).isNull();
        assertThat(manageAnswers.getOwnAnswerIncludingDeleted(
                createUser.getId(), readJobId).getDeletedAt()).isNotNull();
        UserChangeActionResponse readRestoreDraft = manageSpace.createRevert(
                createUser.getId(), readDraftRevert.id());
        manageSpace.confirmAction(createUser.getId(), readRestoreDraft.id());
        assertThat(manageAnswers.getByUserAndJobPost(
                createUser.getId(), readJobId).getSubmissionStatus())
                .isEqualTo(QuestionnaireSubmissionStatus.DRAFT);

        List<Map<String, Object>> createSubmitAnswers = List.of(
                Map.of("questionId", readQuestionId.toString(), "value", "正式回答"),
                Map.of(
                        "questionId", "0",
                        "value", Map.of("fileId", createAttachment.getId().toString())));
        Map<String, Object> createSubmitArgs = Map.of(
                "jobPostId", readJobId.toString(),
                "answers", createSubmitAnswers,
                "reason", "正式提交问卷");
        Map<String, Object> readSubmitProposal = (Map<String, Object>) runTools.executeTool(
                createContext,
                "propose_questionnaire_submit",
                createSubmitArgs,
                "call-questionnaire-submit-1");
        Long readSubmitActionId = Long.valueOf(
                String.valueOf(readSubmitProposal.get("actionId")));
        assertThat(manageAnswers.getByUserAndJobPost(
                createUser.getId(), readJobId).getSubmissionStatus())
                .isEqualTo(QuestionnaireSubmissionStatus.DRAFT);
        manageSpace.confirmAction(createUser.getId(), readSubmitActionId);
        assertThat(manageAnswers.getByUserAndJobPost(
                createUser.getId(), readJobId).getSubmissionStatus())
                .isEqualTo(QuestionnaireSubmissionStatus.SUBMITTED);

        UserChangeActionResponse readSubmitRevert = manageSpace.createRevert(
                createUser.getId(), readSubmitActionId);
        manageSpace.confirmAction(createUser.getId(), readSubmitRevert.id());
        assertThat(manageAnswers.getByUserAndJobPost(createUser.getId(), readJobId))
                .satisfies(readAnswer -> {
                    assertThat(readAnswer.getSubmissionStatus())
                            .isEqualTo(QuestionnaireSubmissionStatus.DRAFT);
                    assertThat(readAnswer.getAnswers()).contains("草稿回答");
                });

        Map<String, Object> readResubmitProposal = (Map<String, Object>) runTools.executeTool(
                createContext,
                "propose_questionnaire_submit",
                createSubmitArgs,
                "call-questionnaire-submit-2");
        Long readResubmitActionId = Long.valueOf(
                String.valueOf(readResubmitProposal.get("actionId")));
        manageSpace.confirmAction(createUser.getId(), readResubmitActionId);
        var readSubmitted = manageAnswers.getByUserAndJobPost(createUser.getId(), readJobId);
        QuestionnaireReviewRequest createReview = new QuestionnaireReviewRequest();
        createReview.setPassed(true);
        createReview.setComments("审核记录必须保留");
        manageAnswers.review(readSubmitted.getId(), createReview, createUser.getId());

        UserChangeActionResponse readWithdrawal = manageSpace.createRevert(
                createUser.getId(), readResubmitActionId);
        assertThat(readWithdrawal.items()).singleElement()
                .extracting(UserChangeActionResponse.Item::operation)
                .isEqualTo(ChangeOperation.STATE_TRANSITION);
        manageSpace.confirmAction(createUser.getId(), readWithdrawal.id());
        assertThat(manageAnswers.getByUserAndJobPost(createUser.getId(), readJobId))
                .satisfies(readAnswer -> {
                    assertThat(readAnswer.getSubmissionStatus())
                            .isEqualTo(QuestionnaireSubmissionStatus.WITHDRAWN);
                    assertThat(readAnswer.getReviewComments()).isEqualTo("审核记录必须保留");
                    assertThat(readAnswer.getReviewPassed()).isTrue();
                });

        UserChangeActionResponse readRestoreReview = manageSpace.createRevert(
                createUser.getId(), readWithdrawal.id());
        manageSpace.confirmAction(createUser.getId(), readRestoreReview.id());
        assertThat(manageAnswers.getByUserAndJobPost(
                createUser.getId(), readJobId).getSubmissionStatus())
                .isEqualTo(QuestionnaireSubmissionStatus.REVIEWED);
    }

    @Test
    @SuppressWarnings("unchecked")
    void parseResumeCreatesAtomicMultiResourceProposal() {
        ResumeFileResponse createFile = readFiles.upload(
                createUser.getId(),
                new MockMultipartFile(
                        "file",
                        "parsed-resume.pdf",
                        "application/pdf",
                        "%PDF-parsed-resume".getBytes(StandardCharsets.UTF_8)));
        cleanupFileIds.add(createFile.getId());

        UserProfileRequest createProfilePatch = new UserProfileRequest();
        createProfilePatch.setMajor("计算机科学");
        createProfilePatch.setIntentionCity("[\"上海\",\"杭州\"]");
        ResumeRequest createResumePatch = new ResumeRequest();
        createResumePatch.setSkills("Python");
        ResumeParseResponse createParsed = new ResumeParseResponse();
        createParsed.setProfilePatch(createProfilePatch);
        createParsed.setResumePatch(createResumePatch);
        when(readPythonClient.parseResume(any())).thenReturn(createParsed);

        Map<String, Object> readProposal = (Map<String, Object>) runTools.executeTool(
                createContext,
                "parse_resume_file",
                Map.of(
                        "fileId", createFile.getId().toString(),
                        "reason", "解析简历并更新资料"),
                "call-parse-resume-1");
        Long readActionId = Long.valueOf(String.valueOf(readProposal.get("actionId")));
        Map<String, Object> readRetry = (Map<String, Object>) runTools.executeTool(
                createContext,
                "parse_resume_file",
                Map.of(
                        "fileId", createFile.getId().toString(),
                        "reason", "解析简历并更新资料"),
                "call-parse-resume-1");
        assertThat(String.valueOf(readRetry.get("actionId"))).isEqualTo(readActionId.toString());
        verify(readPythonClient, times(1)).parseResume(any());
        assertThat(readProposal).containsEntry("resourceType", "MULTI");
        assertThat((List<Map<String, Object>>) readProposal.get("resources"))
                .extracting(readResource -> readResource.get("resourceType"))
                .containsExactly(ChangeResourceType.PROFILE, ChangeResourceType.RESUME);
        assertThat(manageSpace.readConfirmation(createUser.getId(), readActionId).changes())
                .extracting("resourceType")
                .contains(ChangeResourceType.PROFILE, ChangeResourceType.RESUME);
        assertThat(readProfiles.getProfile(createUser.getId()).getMajor()).isEqualTo("新闻学");
        assertThat(readResumes.getResume(createUser.getId()).getSkills()).isEqualTo("Java");

        UserChangeActionResponse readApplied = manageSpace.confirmAction(
                createUser.getId(), readActionId);
        assertThat(readApplied.items()).hasSize(2);
        assertThat(readProfiles.getProfile(createUser.getId()).getMajor()).isEqualTo("计算机科学");
        assertThat(readProfiles.getProfile(createUser.getId()).getIntentionCity())
                .contains("上海", "杭州");
        assertThat(readResumes.getResume(createUser.getId()).getSkills()).isEqualTo("Python");

        UserChangeActionResponse readRevert = manageSpace.createRevert(
                createUser.getId(), readActionId);
        assertThat(readRevert.items()).hasSize(2);
        manageSpace.confirmAction(createUser.getId(), readRevert.id());
        assertThat(readProfiles.getProfile(createUser.getId()).getMajor()).isEqualTo("新闻学");
        assertThat(readResumes.getResume(createUser.getId()).getSkills()).isEqualTo("Java");

        UserProfileRequest createConflictProfile = new UserProfileRequest();
        createConflictProfile.setMajor("法学");
        ResumeRequest createConflictResume = new ResumeRequest();
        createConflictResume.setSkills("Go");
        ResumeParseResponse createConflictParsed = new ResumeParseResponse();
        createConflictParsed.setProfilePatch(createConflictProfile);
        createConflictParsed.setResumePatch(createConflictResume);
        when(readPythonClient.parseResume(any())).thenReturn(createConflictParsed);
        Map<String, Object> readConflictProposal = (Map<String, Object>) runTools.executeTool(
                createContext,
                "parse_resume_file",
                Map.of(
                        "fileId", createFile.getId().toString(),
                        "reason", "验证跨资源原子冲突"),
                "call-parse-resume-2");
        ResumeRequest updateResume = new ResumeRequest();
        updateResume.setSkills("Rust");
        readResumes.saveOrUpdateResume(createUser.getId(), updateResume);

        assertThatThrownBy(() -> manageSpace.confirmAction(
                createUser.getId(),
                Long.valueOf(String.valueOf(readConflictProposal.get("actionId")))))
                .isInstanceOf(ServiceException.class)
                .hasMessageContaining("发生变化");
        assertThat(readProfiles.getProfile(createUser.getId()).getMajor()).isEqualTo("新闻学");
        assertThat(readResumes.getResume(createUser.getId()).getSkills()).isEqualTo("Rust");
    }

    @Test
    @SuppressWarnings("unchecked")
    void analyzeResumeFileReturnsReadOnlyRedactedEvidence() {
        ResumeFileResponse createFile = readFiles.upload(
                createUser.getId(),
                new MockMultipartFile(
                        "file",
                        "analysis-resume.pdf",
                        "application/pdf",
                        "%PDF-analysis-resume".getBytes(StandardCharsets.UTF_8)));
        cleanupFileIds.add(createFile.getId());

        UserProfileRequest createProfilePatch = new UserProfileRequest();
        createProfilePatch.setMajor("新闻学");
        createProfilePatch.setPhone("13912345678");
        createProfilePatch.setEmail("student@example.com");
        createProfilePatch.setWechat("private-wechat");
        ResumeRequest createResumePatch = new ResumeRequest();
        createResumePatch.setSkills("Python、数据分析");
        createResumePatch.setInternship(
                "负责内容运营，联系方式 student@example.com / 13912345678 / private-wechat");
        createResumePatch.setBasicInfo("不应发送给模型的基础联系方式");
        ResumeParseResponse createParsed = new ResumeParseResponse();
        createParsed.setProfilePatch(createProfilePatch);
        createParsed.setResumePatch(createResumePatch);
        createParsed.setWarnings(List.of("请核实 student@example.com / 13912345678 / private-wechat"));
        when(readPythonClient.parseResume(any())).thenReturn(createParsed);
        restartAdviceRun(null, List.of(createFile.getId()));

        Map<String, Object> readAnalysis = (Map<String, Object>) runTools.executeTool(
                createContext,
                "analyze_resume_file",
                Map.of("fileId", createFile.getId().toString()),
                "call-analyze-resume-1");

        assertThat(readAnalysis).containsEntry("readOnly", true);
        assertThat(readAnalysis.get("fileId")).isEqualTo(createFile.getId().toString());
        Map<String, Object> readProfileEvidence =
                (Map<String, Object>) readAnalysis.get("profileEvidence");
        Map<String, Object> readResumeEvidence =
                (Map<String, Object>) readAnalysis.get("resumeEvidence");
        assertThat(readProfileEvidence).containsEntry("major", "新闻学");
        assertThat(readProfileEvidence).doesNotContainKeys("phone", "email", "wechat");
        assertThat(readResumeEvidence).containsEntry("skills", "Python、数据分析");
        assertThat(readResumeEvidence).doesNotContainKey("basicInfo");
        assertThat(readAnalysis.get("warnings").toString())
                .doesNotContain("student@example.com", "13912345678", "private-wechat");
        assertThat(String.valueOf(readResumeEvidence.get("internship")))
                .doesNotContain("student@example.com", "13912345678", "private-wechat")
                .contains("[EMAIL_REDACTED]", "[PHONE_REDACTED]", "[CONTACT_REDACTED]");
        assertThat(readProfiles.getProfile(createUser.getId()).getMajor()).isEqualTo("新闻学");
        assertThat(readResumes.getResume(createUser.getId()).getSkills()).isEqualTo("Java");
        verify(readPythonClient, times(1)).parseResume(any());
    }

    @Test
    void rejectReadOnlyFileAnalysisUnlessSelectedThisTurn() {
        ResumeFileResponse createFile = readFiles.upload(createUser.getId(),
                new MockMultipartFile("file", "unselected.pdf", "application/pdf",
                        "%PDF-unselected".getBytes(StandardCharsets.UTF_8)));
        cleanupFileIds.add(createFile.getId());
        assertThatThrownBy(() -> runTools.executeTool(createContext, "analyze_resume_file",
                Map.of("fileId", createFile.getId().toString())))
                .isInstanceOf(ServiceException.class).hasMessageContaining("本轮");
        verify(readPythonClient, times(0)).parseResume(any());
    }

    @Test
    @SuppressWarnings("unchecked")
    void adviceContextUsesCurrentJobAndOnlyRedactedOwnEvidence() {
        JobPostRequest createJob = createJob("新闻采编", JobPostStatus.PUBLISHED);
        createJob.setJobDesc("要求采访与核实；联系 editor@example.com 13955555555");
        Long readJobId = readJobs.createJobPost(createJob).getId();
        ResumeRequest updateResume = new ResumeRequest();
        updateResume.setInternship("工具用户参与校园采访；13800000000；https://private.test/uploads/a");
        updateResume.setBasicInfo("姓名和基础身份不应读取");
        readResumes.saveOrUpdateResume(createUser.getId(), updateResume);
        restartAdviceRun(readJobId, List.of());

        Map<String, Object> readContext = (Map<String, Object>) runTools.executeTool(createContext,
                "resume_advice_context", Map.of("source", "online"));

        assertThat(readContext).containsEntry("jobId", readJobId.toString()).containsEntry("readOnly", true);
        assertThat(readContext.get("resumeVersion").toString()).startsWith("online:r").contains(":p");
        assertThat(readContext.toString()).doesNotContain("工具用户", "13800000000", "editor@example.com",
                "13955555555", "private.test", "basicInfo", "userId", "phone", "email", "politicalStatus");
        assertThat(readContext.get("resumeEvidence").toString()).contains("resume-internship", "校园采访", "profile-major");
        assertThat(readResumes.getResume(createUser.getId()).getInternship()).contains("13800000000");
        assertThat(runTools.readToolNames()).contains("advise_resume").doesNotContain("resume_advice_context");
        assertThatThrownBy(() -> runTools.executeTool(createContext, "resume_advice_context",
                Map.of("source", "online", "jobId", "1")))
                .isInstanceOf(ServiceException.class).hasMessageContaining("不允许");
        assertThatThrownBy(() -> runTools.executeTool(createContext, "resume_advice_context",
                Map.of("source", "online", "userId", "1")))
                .isInstanceOf(ServiceException.class).hasMessageContaining("不允许");
        runTools.validateAdviceReportContext(createUser.getId(), createRun.session().epoch(),
                createRun.assistantMessage().runId(), readContext);
        ResumeRequest updateNewVersion = new ResumeRequest();
        updateNewVersion.setSkills("Python");
        readResumes.saveOrUpdateResume(createUser.getId(), updateNewVersion);
        assertThatThrownBy(() -> runTools.validateAdviceReportContext(createUser.getId(), createRun.session().epoch(),
                createRun.assistantMessage().runId(), readContext))
                .isInstanceOf(ServiceException.class).hasMessageContaining("版本已变化");
    }

    @Test
    void adviceContextRejectsMissingPageJobAndJobsThatBecomeInvisible() {
        assertThatThrownBy(() -> runTools.executeTool(createContext, "resume_advice_context", Map.of("source", "online")))
                .isInstanceOf(ServiceException.class).hasMessageContaining("岗位详情");
        Long readJobId = readJobs.createJobPost(createJob("稍后截止", JobPostStatus.PUBLISHED)).getId();
        restartAdviceRun(readJobId, List.of());
        readJobs.lambdaUpdate().eq(com.fusioncareer.entity.JobPostEntity::getId, readJobId)
                .set(com.fusioncareer.entity.JobPostEntity::getApplicationDeadline, LocalDate.now().minusDays(1)).update();
        assertThatThrownBy(() -> runTools.executeTool(createContext, "resume_advice_context", Map.of("source", "online")))
                .isInstanceOf(ServiceException.class).hasMessageContaining("不可见");
    }

    @Test
    @SuppressWarnings("unchecked")
    void adviceInteractionMetadataContainsOnlyItsProtocolFieldsAndValidatesSelection() {
        Long readJobId = readJobs.createJobPost(createJob("交互岗位", JobPostStatus.PUBLISHED)).getId();
        manageChat.cancelRun(createUser.getId());
        var readInteraction = new AiInteraction(1, "resume_advice", null, "online", List.of());
        var readRun = manageChat.startRun(createUser.getId(), new AiMessageRequest("advice-protocol",
                "分析当前岗位", List.of(), readInteraction, readJobId.toString()));
        assertThat((Map<String, Object>) readRun.userMessage().inputMetadata().get("interaction"))
                .containsOnlyKeys("schemaVersion", "type", "source", "fileIds");
        assertThatThrownBy(() -> manageChat.startRun(createUser.getId(), new AiMessageRequest("advice-file-invalid",
                "分析附件", List.of(), new AiInteraction(1, "resume_advice", null, "file", List.of("1")), readJobId.toString())))
                .isInstanceOf(ServiceException.class).hasMessageContaining("本轮");
        assertThatThrownBy(() -> manageChat.startRun(createUser.getId(), new AiMessageRequest("advice-source-invalid",
                "分析附件", List.of(), new AiInteraction(1, "resume_advice", null, "online", List.of("1")), readJobId.toString())))
                .isInstanceOf(ServiceException.class).hasMessageContaining("格式无效");
    }

    private void restartAdviceRun(Long readJobId, List<Long> readFileIds) {
        manageChat.cancelRun(createUser.getId());
        createRun = manageChat.startRun(createUser.getId(), new AiMessageRequest("advice-" + java.util.UUID.randomUUID(),
                "只读简历建议", readFileIds, null, readJobId == null ? null : readJobId.toString()));
        createContext = contextService.issueContext(createUser.getId(), createRun.assistantMessage().runId(),
                createRun.session().epoch(), createRun.userMessage().requestId(), READ_SCOPES);
    }

    private JobPostRequest createJob(String createName, JobPostStatus createStatus) {
        JobPostRequest createJob = new JobPostRequest();
        createJob.setCompanyName("工具测试公司");
        createJob.setPositionName(createName);
        createJob.setJobCategory(JobCategory.MEDIA);
        createJob.setRecruitType(RecruitType.DAILY_INTERNSHIP);
        createJob.setStatus(createStatus);
        createJob.setApplicationDeadline(LocalDate.now().plusDays(10));
        return createJob;
    }
}
