package com.fusioncareer;

import com.fusioncareer.entity.JobPostEntity;
import com.fusioncareer.enums.JobCategory;
import com.fusioncareer.enums.JobPostStatus;
import com.fusioncareer.enums.RecruitType;
import com.fusioncareer.enums.SourceType;
import com.fusioncareer.service.JobPostService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.datasource.DataSourceUtils;
import org.springframework.jdbc.datasource.init.ScriptUtils;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

import javax.sql.DataSource;
import java.sql.Connection;
import java.time.LocalDate;
import java.time.LocalDateTime;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest
@ActiveProfiles("test")
@Transactional
class JobDeadlineBackfillTest {

    @Autowired
    private JobPostService readJobs;

    @Autowired
    private DataSource readDataSource;

    @Test
    void backfillUpdatesOnlyActiveCrawledJobsAndAdvancesRowVersion() {
        LocalDateTime readCreatedAt = LocalDateTime.of(2026, 10, 21, 9, 30);
        LocalDateTime readUpdatedAt = LocalDateTime.of(2026, 10, 21, 10, 45);
        JobPostEntity createCrawled = job("crawl-active", SourceType.CRAWL, JobPostStatus.OFFLINE);
        createCrawled.setCreatedAt(readCreatedAt);
        createCrawled.setUpdatedAt(readUpdatedAt);
        JobPostEntity createPlatform = job("platform-active", SourceType.PLATFORM, JobPostStatus.OFFLINE);
        JobPostEntity createRecycled = job("crawl-recycled", SourceType.CRAWL, JobPostStatus.RECYCLED);
        readJobs.save(createCrawled);
        readJobs.save(createPlatform);
        readJobs.save(createRecycled);

        Connection readConnection = DataSourceUtils.getConnection(readDataSource);
        ScriptUtils.executeSqlScript(readConnection, new ClassPathResource(
                "db/migration/V20261022.1__default_crawled_job_deadline.sql"));

        JobPostEntity readCrawled = readJobs.getById(createCrawled.getId());
        assertThat(readCrawled.getApplicationDeadline())
                .isEqualTo(LocalDate.of(2026, 11, 21));
        assertThat(readCrawled.getUpdatedAt()).isAfter(readUpdatedAt);
        assertThat(readJobs.getById(createPlatform.getId()).getApplicationDeadline()).isNull();
        assertThat(readJobs.getById(createRecycled.getId()).getApplicationDeadline()).isNull();
    }

    private JobPostEntity job(String createName, SourceType createSource, JobPostStatus createStatus) {
        JobPostEntity createJob = new JobPostEntity();
        createJob.setSourceType(createSource);
        createJob.setCompanyName("deadline-company");
        createJob.setPositionName(createName);
        createJob.setJobCategory(JobCategory.MEDIA);
        createJob.setRecruitType(RecruitType.DAILY_INTERNSHIP);
        createJob.setStatus(createStatus);
        return createJob;
    }
}
