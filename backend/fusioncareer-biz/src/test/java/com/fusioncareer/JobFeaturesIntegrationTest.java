package com.fusioncareer;

import cn.dev33.satoken.stp.StpUtil;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fusioncareer.dto.req.JobPostRequest;
import com.fusioncareer.dto.res.JobPostResponse;
import com.fusioncareer.entity.JobPostEntity;
import com.fusioncareer.entity.JobTagAuditEntity;
import com.fusioncareer.entity.UserEntity;
import com.fusioncareer.enums.JobCategory;
import com.fusioncareer.enums.JobPostStatus;
import com.fusioncareer.enums.JobTag;
import com.fusioncareer.enums.RecruitType;
import com.fusioncareer.enums.UserRole;
import com.fusioncareer.enums.UserStatus;
import com.fusioncareer.mapper.JobFavoriteMapper;
import com.fusioncareer.mapper.JobTagAuditMapper;
import com.fusioncareer.service.JobPostService;
import com.fusioncareer.service.UserService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = {
        "job-features.favorites-read-enabled=true",
        "job-features.favorites-write-enabled=true",
        "job-features.labels-admin-enabled=true",
        "job-features.labels-public-enabled=true"
})
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Transactional
class JobFeaturesIntegrationTest {

    @Autowired MockMvc readMvc;
    @Autowired ObjectMapper readJson;
    @Autowired UserService manageUsers;
    @Autowired JobPostService manageJobs;
    @Autowired JobFavoriteMapper readFavorites;
    @Autowired JobTagAuditMapper readTagAudits;

    private UserEntity studentA;
    private UserEntity studentB;
    private UserEntity admin;
    private String studentAToken;
    private String studentBToken;
    private String adminToken;
    private JobPostResponse visibleJob;

    @BeforeEach
    void createFixtures() {
        studentA = createUser("feature-student-a", UserRole.NORMAL);
        studentB = createUser("feature-student-b", UserRole.NORMAL);
        admin = createUser("feature-admin", UserRole.ADMIN);
        studentAToken = StpUtil.getStpLogic().createLoginSession(studentA.getId());
        studentBToken = StpUtil.getStpLogic().createLoginSession(studentB.getId());
        adminToken = StpUtil.getStpLogic().createLoginSession(admin.getId());
        visibleJob = manageJobs.createJobPost(createVisibleJob("feature-visible-job"));
    }

    @Test
    void favoritesAreIdempotentPersonalizedAndAccountIsolated() throws Exception {
        String readJobId = visibleJob.getId().toString();

        readMvc.perform(put("/job/favorites/{id}", readJobId)
                        .header("Fusion-Token", studentAToken))
                .andExpect(status().isOk());
        LocalDateTime readFirstCreatedAt = readFavorites.loadFavorites(
                studentA.getId(), 0, 10).get(0).getCreatedAt();
        readMvc.perform(put("/job/favorites/{id}", readJobId)
                        .header("Fusion-Token", studentAToken))
                .andExpect(status().isOk());

        assertThat(readFavorites.countFavorites(studentA.getId())).isEqualTo(1);
        assertThat(readFavorites.loadFavorites(studentA.getId(), 0, 10).get(0).getCreatedAt())
                .isEqualTo(readFirstCreatedAt);

        readMvc.perform(get("/job/list")
                        .param("keyword", "feature-visible-job")
                        .header("Fusion-Token", studentAToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.list[0].id").value(readJobId))
                .andExpect(jsonPath("$.data.list[0].favorited").value(true))
                .andExpect(jsonPath("$.data.list[0].jobTags").isArray());
        readMvc.perform(get("/job/list")
                        .param("keyword", "feature-visible-job")
                        .header("Fusion-Token", studentBToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.list[0].favorited").value(false));

        readMvc.perform(get("/job/favorites")
                        .header("Fusion-Token", studentAToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.total").value(1))
                .andExpect(jsonPath("$.data.list[0].jobPostId").value(readJobId))
                .andExpect(jsonPath("$.data.list[0].available").value(true))
                .andExpect(jsonPath("$.data.list[0].job.id").value(readJobId))
                .andExpect(jsonPath("$.data.list[0].job.favorited").value(true));

        readMvc.perform(delete("/job/favorites/{id}", readJobId)
                        .header("Fusion-Token", studentAToken))
                .andExpect(status().isOk());
        readMvc.perform(delete("/job/favorites/{id}", readJobId)
                        .header("Fusion-Token", studentAToken))
                .andExpect(status().isOk());
        assertThat(readFavorites.countFavorites(studentA.getId())).isZero();
    }

    @Test
    void hiddenFavoriteBecomesNonLeakingTombstoneAndCanBeRemoved() throws Exception {
        String readJobId = visibleJob.getId().toString();
        readMvc.perform(put("/job/favorites/{id}", readJobId)
                        .header("Fusion-Token", studentAToken))
                .andExpect(status().isOk());
        JobPostEntity updateJob = manageJobs.getById(visibleJob.getId());
        updateJob.setStatus(JobPostStatus.OFFLINE);
        manageJobs.updateById(updateJob);

        readMvc.perform(get("/job/favorites")
                        .header("Fusion-Token", studentAToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.list[0].available").value(false))
                .andExpect(jsonPath("$.data.list[0].savedPositionName")
                        .value("feature-visible-job"))
                .andExpect(jsonPath("$.data.list[0].job").doesNotExist());
        readMvc.perform(get("/job/{id}", readJobId)
                        .header("Fusion-Token", studentAToken))
                .andExpect(status().isNotFound());
        readMvc.perform(delete("/job/favorites/{id}", readJobId)
                        .header("Fusion-Token", studentAToken))
                .andExpect(status().isOk());
    }

    @Test
    void capabilitiesAndTagsRequireExplicitAdminAudit() throws Exception {
        readMvc.perform(get("/job/capabilities")
                        .header("Fusion-Token", studentAToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.favoritesReadEnabled").value(true))
                .andExpect(jsonPath("$.data.favoritesWriteEnabled").value(true))
                .andExpect(jsonPath("$.data.labelsPublicEnabled").value(true))
                .andExpect(jsonPath("$.data.labelsAdminEnabled").value(false));
        readMvc.perform(get("/job/capabilities")
                        .header("Fusion-Token", adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.labelsAdminEnabled").value(true));

        JobPostEntity readCurrent = manageJobs.getById(visibleJob.getId());
        JobPostRequest updateTags = new JobPostRequest();
        updateTags.setExpectedUpdatedAt(readCurrent.getUpdatedAt());
        updateTags.setJobTags(List.of(JobTag.COLLEGE_REFERRAL, JobTag.BIG_COMPANY));
        updateTags.setJobTagPolicyVersion("college-tags-v1");
        updateTags.setJobTagEvidence("学院就业中心人工确认");

        readMvc.perform(put("/admin/job-post/{id}", visibleJob.getId())
                        .header("Fusion-Token", adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(readJson.writeValueAsBytes(updateTags)))
                .andExpect(status().isOk());

        List<JobTagAuditEntity> readAudits = readTagAudits.selectList(null);
        assertThat(readAudits).hasSize(1);
        assertThat(readAudits.get(0).getOperatorUserId()).isEqualTo(admin.getId());
        assertThat(readAudits.get(0).getBeforeTags()).isEmpty();
        assertThat(readAudits.get(0).getAfterTags())
                .containsExactly(JobTag.BIG_COMPANY, JobTag.COLLEGE_REFERRAL);
        assertThat(readAudits.get(0).getPolicyVersion()).isEqualTo("college-tags-v1");

        readMvc.perform(get("/job/list")
                        .param("keyword", "feature-visible-job")
                        .param("jobTags", "BIG_COMPANY,COLLEGE_REFERRAL")
                        .header("Fusion-Token", studentAToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.total").value(1))
                .andExpect(jsonPath("$.data.list[0].jobTags[0]").value("BIG_COMPANY"))
                .andExpect(jsonPath("$.data.list[0].jobTags[1]").value("COLLEGE_REFERRAL"));

        readMvc.perform(put("/admin/job-post/{id}", visibleJob.getId())
                        .header("Fusion-Token", studentAToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(readJson.writeValueAsBytes(updateTags)))
                .andExpect(status().isForbidden());
        readMvc.perform(post("/internal/job-post")
                        .header("X-Internal-Token", "test-internal")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(readJson.writeValueAsBytes(updateTags)))
                .andExpect(status().isBadRequest());
    }

    private UserEntity createUser(String name, UserRole role) {
        UserEntity createUser = new UserEntity();
        createUser.setUsername(name);
        createUser.setStudentId(name);
        createUser.setRole(role);
        createUser.setStatus(UserStatus.NORMAL);
        createUser.setCreatedAt(LocalDateTime.now());
        manageUsers.save(createUser);
        return createUser;
    }

    private JobPostRequest createVisibleJob(String positionName) {
        JobPostRequest createJob = new JobPostRequest();
        createJob.setCompanyName("feature-company");
        createJob.setPositionName(positionName);
        createJob.setJobCategory(JobCategory.MEDIA);
        createJob.setRecruitType(RecruitType.DAILY_INTERNSHIP);
        createJob.setStatus(JobPostStatus.PUBLISHED);
        createJob.setApplicationDeadline(LocalDate.now().plusDays(30));
        return createJob;
    }
}
