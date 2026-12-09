package com.fusioncareer;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.fusioncareer.dto.req.JobPostRequest;
import com.fusioncareer.dto.res.JobPostAdminResponse;
import com.fusioncareer.dto.res.JobPostResponse;
import com.fusioncareer.entity.JobTagAuditEntity;
import com.fusioncareer.entity.UserEntity;
import com.fusioncareer.enums.JobCategory;
import com.fusioncareer.enums.JobPostStatus;
import com.fusioncareer.enums.JobTag;
import com.fusioncareer.enums.RecruitType;
import com.fusioncareer.enums.UserRole;
import com.fusioncareer.enums.UserStatus;
import com.fusioncareer.exception.ResultCode;
import com.fusioncareer.exception.ServiceException;
import com.fusioncareer.mapper.JobTagAuditMapper;
import com.fusioncareer.service.JobPostService;
import com.fusioncareer.service.JobTagManagementService;
import com.fusioncareer.service.UserService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest
@ActiveProfiles("test")
class JobTagConcurrencyTest {

    @Autowired JobTagManagementService manageTags;
    @Autowired JobPostService manageJobs;
    @Autowired UserService manageUsers;
    @Autowired JobTagAuditMapper readAudits;

    private Long createdJobId;
    private Long adminAId;
    private Long adminBId;

    @AfterEach
    void cleanup() {
        if (createdJobId != null) {
            readAudits.delete(new LambdaQueryWrapper<JobTagAuditEntity>()
                    .eq(JobTagAuditEntity::getJobPostId, createdJobId));
            manageJobs.removeById(createdJobId);
        }
        if (adminAId != null) {
            manageUsers.removeById(adminAId);
        }
        if (adminBId != null) {
            manageUsers.removeById(adminBId);
        }
    }

    @Test
    void concurrentTagUpdatesWithSameVersionProduceOneWinnerAndOneAudit() throws Exception {
        adminAId = createAdmin("a").getId();
        adminBId = createAdmin("b").getId();
        JobPostResponse createJob = manageJobs.createJobPost(visibleJob());
        createdJobId = createJob.getId();

        LocalDateTime readExpectedVersion = manageJobs.getAdminJobPost(createdJobId).getUpdatedAt();
        JobPostRequest updateBigCompany = tagUpdate(
                readExpectedVersion, JobTag.BIG_COMPANY, "管理员 A 人工确认");
        JobPostRequest updateCollegeReferral = tagUpdate(
                readExpectedVersion, JobTag.COLLEGE_REFERRAL, "管理员 B 人工确认");

        CountDownLatch readReady = new CountDownLatch(2);
        CountDownLatch readStart = new CountDownLatch(1);
        ExecutorService readPool = Executors.newFixedThreadPool(2);
        List<Attempt> readAttempts;
        try {
            List<Future<Attempt>> readFutures = List.of(
                    readPool.submit(() -> updateAfterSignal(
                            readReady, readStart, adminAId, updateBigCompany)),
                    readPool.submit(() -> updateAfterSignal(
                            readReady, readStart, adminBId, updateCollegeReferral)));
            assertThat(readReady.await(5, TimeUnit.SECONDS)).isTrue();
            readStart.countDown();
            readAttempts = List.of(
                    readFutures.get(0).get(10, TimeUnit.SECONDS),
                    readFutures.get(1).get(10, TimeUnit.SECONDS));
        } finally {
            readStart.countDown();
            readPool.shutdownNow();
        }

        List<Attempt> readWinners = readAttempts.stream()
                .filter(Attempt::succeeded)
                .toList();
        List<Attempt> readLosers = readAttempts.stream()
                .filter(readAttempt -> !readAttempt.succeeded())
                .toList();
        assertThat(readWinners).hasSize(1);
        assertThat(readLosers).singleElement().satisfies(readLoser -> {
            assertThat(readLoser.failure()).isNotNull();
            assertThat(readLoser.failure().getCode()).isEqualTo(ResultCode.CONFLICT.getCode());
        });

        Attempt readWinner = readWinners.get(0);
        JobPostAdminResponse readFinalJob = manageJobs.getAdminJobPost(createdJobId);
        List<JobTagAuditEntity> readJobAudits = readAudits.selectList(
                new LambdaQueryWrapper<JobTagAuditEntity>()
                        .eq(JobTagAuditEntity::getJobPostId, createdJobId));

        assertThat(readFinalJob.getJobTags()).containsExactlyElementsOf(readWinner.tags());
        assertThat(readJobAudits).singleElement().satisfies(readAudit -> {
            assertThat(readAudit.getOperatorUserId()).isEqualTo(readWinner.operatorUserId());
            assertThat(readAudit.getBeforeTags()).isEmpty();
            assertThat(readAudit.getAfterTags()).containsExactlyElementsOf(readWinner.tags());
        });
    }

    private Attempt updateAfterSignal(
            CountDownLatch readReady,
            CountDownLatch readStart,
            Long operatorUserId,
            JobPostRequest updateRequest) throws InterruptedException {
        readReady.countDown();
        readStart.await();
        try {
            manageTags.updateTaggedJob(createdJobId, updateRequest, operatorUserId);
            return new Attempt(true, operatorUserId, updateRequest.getJobTags(), null);
        } catch (ServiceException readFailure) {
            return new Attempt(false, operatorUserId, updateRequest.getJobTags(), readFailure);
        }
    }

    private UserEntity createAdmin(String suffix) {
        String readUniqueName = "tag-race-admin-" + suffix + "-"
                + UUID.randomUUID().toString().substring(0, 8);
        UserEntity createUser = new UserEntity();
        createUser.setUsername(readUniqueName);
        createUser.setStudentId(readUniqueName);
        createUser.setRole(UserRole.ADMIN);
        createUser.setStatus(UserStatus.NORMAL);
        createUser.setCreatedAt(LocalDateTime.now());
        manageUsers.save(createUser);
        return createUser;
    }

    private JobPostRequest visibleJob() {
        JobPostRequest createJob = new JobPostRequest();
        createJob.setCompanyName("tag-concurrency-company");
        createJob.setPositionName("tag-concurrency-job");
        createJob.setJobCategory(JobCategory.MEDIA);
        createJob.setRecruitType(RecruitType.DAILY_INTERNSHIP);
        createJob.setStatus(JobPostStatus.PUBLISHED);
        createJob.setApplicationDeadline(LocalDate.now().plusDays(30));
        return createJob;
    }

    private JobPostRequest tagUpdate(
            LocalDateTime expectedVersion,
            JobTag tag,
            String evidence) {
        JobPostRequest updateJob = new JobPostRequest();
        updateJob.setExpectedUpdatedAt(expectedVersion);
        updateJob.setJobTags(List.of(tag));
        updateJob.setJobTagPolicyVersion("tag-race-v1");
        updateJob.setJobTagEvidence(evidence);
        return updateJob;
    }

    private record Attempt(
            boolean succeeded,
            Long operatorUserId,
            List<JobTag> tags,
            ServiceException failure) {
    }
}
