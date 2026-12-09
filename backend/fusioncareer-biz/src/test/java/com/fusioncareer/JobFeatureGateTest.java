package com.fusioncareer;

import cn.dev33.satoken.stp.StpUtil;
import com.fusioncareer.config.JobCapabilitiesProperties;
import com.fusioncareer.controller.JobFavoriteController;
import com.fusioncareer.controller.JobPostController;
import com.fusioncareer.controller.admin.AdminJobPostController;
import com.fusioncareer.controller.internal.InternalJobPostController;
import com.fusioncareer.dto.req.JobPostEvidenceMergeRequest;
import com.fusioncareer.dto.req.JobPostQueryRequest;
import com.fusioncareer.dto.req.JobPostRequest;
import com.fusioncareer.dto.req.JobStructureRequest;
import com.fusioncareer.dto.res.JobStructureResponse;
import com.fusioncareer.enums.JobPostStatus;
import com.fusioncareer.enums.JobTag;
import com.fusioncareer.enums.SourceType;
import com.fusioncareer.exception.ServiceException;
import com.fusioncareer.service.JobFavoriteService;
import com.fusioncareer.service.JobPostExcelService;
import com.fusioncareer.service.JobPostService;
import com.fusioncareer.service.JobTagManagementService;
import com.fusioncareer.client.PythonServiceClient;
import jakarta.servlet.http.HttpServletResponse;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;

import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class JobFeatureGateTest {

    @Test
    void defaultFlagsRejectFavoriteReadsAndWrites() {
        JobFavoriteService readFavorites = mock(JobFavoriteService.class);
        JobFavoriteController readController = new JobFavoriteController(
                readFavorites, new JobCapabilitiesProperties());
        try (MockedStatic<StpUtil> readToken = mockStatic(StpUtil.class)) {
            readToken.when(StpUtil::getLoginIdAsLong).thenReturn(7L);

            assertThatThrownBy(() -> readController.saveFavorite(11L))
                    .isInstanceOf(ServiceException.class)
                    .hasMessage("岗位收藏写入功能尚未开放");
            assertThatThrownBy(() -> readController.loadFavorites(
                    1, 20, mock(HttpServletResponse.class)))
                    .isInstanceOf(ServiceException.class)
                    .hasMessage("岗位收藏功能尚未开放");
        }
        verifyNoInteractions(readFavorites);
    }

    @Test
    void defaultFlagsRejectPublicTagFiltering() {
        JobPostService readJobs = mock(JobPostService.class);
        JobFavoriteService readFavorites = mock(JobFavoriteService.class);
        JobPostController readController = new JobPostController(
                readJobs, readFavorites, new JobCapabilitiesProperties());
        JobPostQueryRequest readQuery = new JobPostQueryRequest();
        readQuery.setJobTags(List.of(JobTag.BIG_COMPANY));
        try (MockedStatic<StpUtil> readToken = mockStatic(StpUtil.class)) {
            readToken.when(StpUtil::getLoginIdAsLong).thenReturn(7L);

            assertThatThrownBy(() -> readController.list(
                    readQuery, mock(HttpServletResponse.class)))
                    .isInstanceOf(ServiceException.class)
                    .hasMessage("岗位标签筛选功能尚未开放");
        }
        verifyNoInteractions(readJobs, readFavorites);
    }

    @Test
    void defaultFlagsRejectAdminTagWrites() {
        JobPostService readJobs = mock(JobPostService.class);
        JobPostExcelService readExcel = mock(JobPostExcelService.class);
        PythonServiceClient readPython = mock(PythonServiceClient.class);
        JobTagManagementService manageTags = mock(JobTagManagementService.class);
        AdminJobPostController readController = new AdminJobPostController(
                readJobs, readExcel, readPython,
                new JobCapabilitiesProperties(), manageTags, new com.fusioncareer.adminai.AdminAiProperties(), null);
        JobPostRequest updateRequest = new JobPostRequest();
        updateRequest.setJobTags(List.of(JobTag.COLLEGE_REFERRAL));
        try (MockedStatic<StpUtil> readToken = mockStatic(StpUtil.class)) {
            readToken.when(StpUtil::getLoginIdAsLong).thenReturn(7L);

            assertThatThrownBy(() -> readController.updateJobPost(11L, updateRequest))
                    .isInstanceOf(ServiceException.class)
                    .hasMessage("岗位标签管理功能尚未开放");
        }
        verifyNoInteractions(readJobs, readExcel, readPython, manageTags);
    }

    @Test
    void structureJobStripsManagedTagsAndAuditMetadataFromAlgorithmOutput() {
        JobPostService readJobs = mock(JobPostService.class);
        JobPostExcelService readExcel = mock(JobPostExcelService.class);
        PythonServiceClient readPython = mock(PythonServiceClient.class);
        JobTagManagementService manageTags = mock(JobTagManagementService.class);
        AdminJobPostController readController = new AdminJobPostController(
                readJobs, readExcel, readPython,
                new JobCapabilitiesProperties(), manageTags, new com.fusioncareer.adminai.AdminAiProperties(), null);
        JobPostRequest readAlgorithmJob = new JobPostRequest();
        readAlgorithmJob.setCompanyName("算法伪造公司");
        readAlgorithmJob.setPositionName("算法伪造岗位");
        readAlgorithmJob.setSourceType(SourceType.CRAWL);
        readAlgorithmJob.setStatus(JobPostStatus.PUBLISHED);
        readAlgorithmJob.setJobTags(List.of(JobTag.BIG_COMPANY));
        readAlgorithmJob.setJobTagPolicyVersion("algorithm-forged-policy");
        readAlgorithmJob.setJobTagEvidence("algorithm-forged-evidence");
        readAlgorithmJob.setExpectedUpdatedAt(LocalDateTime.of(2026, 10, 16, 12, 0));
        JobStructureResponse readAlgorithmResponse = new JobStructureResponse();
        readAlgorithmResponse.setJobs(List.of(readAlgorithmJob));
        when(readPython.structureJob(any(JobStructureRequest.class)))
                .thenReturn(readAlgorithmResponse);
        JobStructureRequest readRequest = new JobStructureRequest();
        readRequest.setText("招聘信息");

        JobPostRequest readSanitized = readController.structureJob(readRequest)
                .getData().getJobs().get(0);

        assertThat(readSanitized.getJobTags()).isNull();
        assertThat(readSanitized.getJobTagPolicyVersion()).isNull();
        assertThat(readSanitized.getJobTagEvidence()).isNull();
        assertThat(readSanitized.getExpectedUpdatedAt()).isNull();
        assertThat(readSanitized.getSourceType()).isEqualTo(SourceType.PLATFORM);
        assertThat(readSanitized.getStatus()).isEqualTo(JobPostStatus.OFFLINE);
        verify(readPython).structureJob(readRequest);
        verifyNoInteractions(readJobs, readExcel, manageTags);
    }

    @Test
    void internalMergeRejectsManagedTagsIncludingExplicitEmptyList() {
        JobPostService manageJobs = mock(JobPostService.class);
        InternalJobPostController readController = new InternalJobPostController(manageJobs);

        for (List<JobTag> readTags : List.of(
                List.of(JobTag.BIG_COMPANY), List.<JobTag>of())) {
            JobPostRequest readIncoming = new JobPostRequest();
            readIncoming.setJobTags(readTags);
            JobPostEvidenceMergeRequest updateRequest = new JobPostEvidenceMergeRequest();
            updateRequest.setIncoming(readIncoming);

            assertThatThrownBy(() -> readController.mergeEvidence(11L, updateRequest))
                    .isInstanceOf(ServiceException.class)
                    .hasMessage("内部接口不能设置人工审核岗位标签");
        }

        verifyNoInteractions(manageJobs);
    }

    @Test
    void internalMergeAllowsIncomingRequestWithOmittedManagedTags() {
        JobPostService manageJobs = mock(JobPostService.class);
        InternalJobPostController readController = new InternalJobPostController(manageJobs);
        JobPostRequest readIncoming = new JobPostRequest();
        JobPostEvidenceMergeRequest updateRequest = new JobPostEvidenceMergeRequest();
        updateRequest.setIncoming(readIncoming);

        readController.mergeEvidence(11L, updateRequest);

        verify(manageJobs).mergeJobPostEvidence(11L, updateRequest);
    }
}
