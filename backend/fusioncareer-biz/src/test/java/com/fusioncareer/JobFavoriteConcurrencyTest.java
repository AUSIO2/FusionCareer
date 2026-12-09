package com.fusioncareer;

import com.fusioncareer.dto.req.JobPostRequest;
import com.fusioncareer.dto.res.JobPostResponse;
import com.fusioncareer.enums.JobCategory;
import com.fusioncareer.enums.JobPostStatus;
import com.fusioncareer.enums.RecruitType;
import com.fusioncareer.mapper.JobFavoriteMapper;
import com.fusioncareer.service.JobFavoriteService;
import com.fusioncareer.service.JobPostService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

import java.time.LocalDate;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest
@ActiveProfiles("test")
class JobFavoriteConcurrencyTest {

    private static final long TEST_USER_ID = 8_800_001L;

    @Autowired JobFavoriteService manageFavorites;
    @Autowired JobFavoriteMapper readFavorites;
    @Autowired JobPostService manageJobs;

    private Long createdJobId;

    @AfterEach
    void cleanup() {
        if (createdJobId != null) {
            readFavorites.deleteFavorite(TEST_USER_ID, createdJobId);
            manageJobs.removeById(createdJobId);
        }
    }

    @Test
    void concurrentFirstWritesConvergeToOneFavorite() throws Exception {
        JobPostResponse createJob = manageJobs.createJobPost(visibleJob());
        createdJobId = createJob.getId();
        CountDownLatch readStart = new CountDownLatch(1);

        ExecutorService readPool = Executors.newFixedThreadPool(2);
        try {
            List<Future<?>> readWrites = List.of(
                    readPool.submit(() -> saveAfterSignal(readStart)),
                    readPool.submit(() -> saveAfterSignal(readStart)));
            readStart.countDown();
            for (Future<?> readWrite : readWrites) {
                readWrite.get();
            }
        } finally {
            readPool.shutdownNow();
        }

        assertThat(readFavorites.countFavorites(TEST_USER_ID)).isEqualTo(1);
    }

    private void saveAfterSignal(CountDownLatch readStart) {
        try {
            readStart.await();
            manageFavorites.saveFavorite(TEST_USER_ID, createdJobId);
        } catch (InterruptedException readError) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(readError);
        }
    }

    private JobPostRequest visibleJob() {
        JobPostRequest createJob = new JobPostRequest();
        createJob.setCompanyName("favorite-concurrency-company");
        createJob.setPositionName("favorite-concurrency-job");
        createJob.setJobCategory(JobCategory.MEDIA);
        createJob.setRecruitType(RecruitType.DAILY_INTERNSHIP);
        createJob.setStatus(JobPostStatus.PUBLISHED);
        createJob.setApplicationDeadline(LocalDate.now().plusDays(30));
        return createJob;
    }
}
