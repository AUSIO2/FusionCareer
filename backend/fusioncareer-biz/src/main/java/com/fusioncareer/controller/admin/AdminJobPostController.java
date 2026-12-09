package com.fusioncareer.controller.admin;

import cn.dev33.satoken.annotation.SaCheckRole;
import cn.dev33.satoken.stp.StpUtil;
import com.fusioncareer.common.PageResult;
import com.fusioncareer.common.R;
import com.fusioncareer.config.JobCapabilitiesProperties;
import com.fusioncareer.adminai.AdminAiProperties;
import com.fusioncareer.adminai.AdminPublicationService;
import com.fusioncareer.dto.req.JobPostQueryRequest;
import com.fusioncareer.dto.req.JobPostRequest;
import com.fusioncareer.dto.req.JobStructureRequest;
import com.fusioncareer.dto.res.JobPostAdminResponse;
import com.fusioncareer.dto.res.JobStructureResponse;
import com.fusioncareer.client.PythonServiceClient;
import com.fusioncareer.enums.JobPostStatus;
import com.fusioncareer.enums.SourceType;
import com.fusioncareer.exception.ResultCode;
import com.fusioncareer.exception.ServiceException;
import org.springframework.util.StringUtils;
import com.fusioncareer.dto.res.JobPostResponse;
import com.fusioncareer.service.JobPostService;
import com.fusioncareer.service.JobPostExcelService;
import com.fusioncareer.service.JobTagManagementService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

@SaCheckRole("ADMIN")
@RestController
@RequestMapping("/admin/job-post")
@RequiredArgsConstructor
@Tag(name = "管理员岗位接口", description = "管理员岗位信息管理")
public class AdminJobPostController {

    private final JobPostService jobPostService;
    private final JobPostExcelService jobPostExcelService;
    private final PythonServiceClient readPythonClient;
    private final JobCapabilitiesProperties readCapabilities;
    private final JobTagManagementService manageTags;
    private final AdminAiProperties adminAiProperties;
    private final AdminPublicationService adminPublication;

    @PostMapping("/structure")
    @Operation(summary = "将岗位原文转为可编辑标准字段")
    public R<JobStructureResponse> structureJob(@RequestBody JobStructureRequest readRequest) {
        if (!StringUtils.hasText(readRequest.getText())) {
            throw ServiceException.of(ResultCode.VALIDATE_FAILED, "岗位原文不能为空");
        }
        readRequest.setSourceType(SourceType.PLATFORM);
        readRequest.setDefaultStatus(JobPostStatus.OFFLINE);
        JobStructureResponse readResponse = readPythonClient.structureJob(readRequest);
        readResponse.getJobs().forEach(updateJob -> {
            if (!StringUtils.hasText(updateJob.getCompanyName())
                    || !StringUtils.hasText(updateJob.getPositionName())) {
                throw ServiceException.of(ResultCode.VALIDATE_FAILED, "算法返回的岗位缺少公司或岗位名称");
            }
            // 人工标签及其审计依据不能由算法预填，必须由管理员另行显式提交。
            updateJob.setJobTags(null);
            updateJob.setJobTagPolicyVersion(null);
            updateJob.setJobTagEvidence(null);
            updateJob.setExpectedUpdatedAt(null);
            updateJob.setExpectedVersion(null);
            updateJob.setSourceType(SourceType.PLATFORM);
            updateJob.setStatus(JobPostStatus.OFFLINE);
        });
        return R.success(readResponse);
    }

    @PostMapping
    @Operation(summary = "创建岗位")
    public R<JobPostResponse> createJobPost(@RequestBody JobPostRequest createRequest) {
        JobPostResponse readJob;
        if (createRequest.getJobTags() != null) {
            requireLabelsAdmin();
            readJob = manageTags.createTaggedJob(
                    createRequest, StpUtil.getLoginIdAsLong());
        } else {
            readJob = jobPostService.createJobPost(createRequest);
        }
        hideLabelsUnlessEnabled(readJob);
        return R.success(readJob);
    }

    @GetMapping("/structure-pending")
    @Operation(summary = "查询岗位文档结构化积压")
    public R<Map<String, Object>> readStructurePending() {
        return R.success(readPythonClient.readStructurePending());
    }

    @PostMapping("/structure-pending")
    @Operation(summary = "后台清理全部岗位文档结构化积压")
    public R<Map<String, Object>> startStructurePending() {
        return R.success(readPythonClient.startStructurePending());
    }

    @PostMapping("/batch")
    @Operation(summary = "批量创建岗位")
    public R<Void> createJobPosts(@RequestBody List<JobPostRequest> createRequests) {
        if (createRequests.stream().anyMatch(readRequest -> readRequest.getJobTags() != null)) {
            requireLabelsAdmin();
            throw ServiceException.of(ResultCode.VALIDATE_FAILED,
                    "批量创建暂不接受人工岗位标签，请逐条创建并填写审核依据");
        }
        jobPostService.createJobPostBatch(createRequests);
        return R.success();
    }

    @PostMapping(value = "/import", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @Operation(summary = "从 Excel 批量导入并发布岗位")
    public R<?> importJobPosts(@RequestPart("file") MultipartFile readFile,
                              @RequestHeader(value = "Idempotency-Key", required = false) String key) {
        List<JobPostRequest> createJobs = jobPostExcelService.parse(readFile);
        if (adminAiProperties.isEnabled()) {
            try {
                String fileHash = java.util.HexFormat.of().formatHex(
                        java.security.MessageDigest.getInstance("SHA-256").digest(readFile.getBytes()));
                return R.success(adminPublication.importPublished(
                        StpUtil.getLoginIdAsLong(), createJobs, key, fileHash));
            } catch (java.io.IOException | java.security.NoSuchAlgorithmException error) {
                throw ServiceException.of(ResultCode.VALIDATE_FAILED, "IMPORT_FILE_UNREADABLE");
            }
        }
        jobPostService.createJobPostBatch(createJobs);
        return R.success(createJobs.size(), "成功导入 " + createJobs.size() + " 条岗位");
    }

    @GetMapping("/import-template")
    @Operation(summary = "下载岗位批量导入模板")
    public ResponseEntity<byte[]> downloadImportTemplate() {
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment()
                        .filename("岗位批量导入模板.xlsx", StandardCharsets.UTF_8)
                        .build().toString())
                .contentType(MediaType.parseMediaType(
                        "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"))
                .body(jobPostExcelService.buildTemplate());
    }

    @GetMapping("/{id}")
    @Operation(summary = "获取岗位详情")
    public R<JobPostAdminResponse> readJobPost(@PathVariable("id") Long readId) {
        JobPostAdminResponse readJob = jobPostService.getAdminJobPost(readId);
        hideLabelsUnlessEnabled(readJob);
        return R.success(readJob);
    }

    @GetMapping("/list")
    @Operation(summary = "分页查询岗位列表")
    public R<PageResult<JobPostAdminResponse>> readJobPosts(JobPostQueryRequest readQuery) {
        if (readQuery.getJobTags() != null && !readQuery.getJobTags().isEmpty()) {
            requireLabelsAdmin();
        }
        PageResult<JobPostAdminResponse> readJobs = jobPostService.listAdminJobPosts(readQuery);
        if (!labelsAdminEnabled()) {
            readJobs.getList().forEach(readJob -> readJob.setJobTags(List.of()));
        }
        return R.success(readJobs);
    }

    @PutMapping("/{id}")
    @Operation(summary = "更新岗位")
    public R<Void> updateJobPost(@PathVariable("id") Long updateId,
                                 @RequestBody JobPostRequest updateRequest) {
        if (updateRequest.getJobTags() != null) {
            requireLabelsAdmin();
            manageTags.updateTaggedJob(
                    updateId, updateRequest, StpUtil.getLoginIdAsLong());
        } else {
            jobPostService.updateJobPost(updateId, updateRequest);
        }
        return R.success();
    }

    @DeleteMapping("/{id}")
    @Operation(summary = "将岗位移入回收站")
    public R<Void> deleteJobPost(@PathVariable("id") Long deleteId,
                                @RequestParam(required = false) Long expectedVersion) {
        jobPostService.recycleJob(deleteId, "人工删除", expectedVersion);
        return R.success();
    }

    @PutMapping("/{id}/restore")
    @Operation(summary = "从回收站恢复为草稿")
    public R<Void> restoreJobPost(@PathVariable("id") Long updateId,
                                 @RequestParam(required = false) Long expectedVersion) {
        jobPostService.restoreJob(updateId, expectedVersion);
        return R.success();
    }

    private boolean labelsAdminEnabled() {
        return readCapabilities.labelsAdminEnabledFor(StpUtil.getLoginIdAsLong());
    }

    private void requireLabelsAdmin() {
        if (!labelsAdminEnabled()) {
            throw ServiceException.of(ResultCode.FORBIDDEN, "岗位标签管理功能尚未开放");
        }
    }

    private void hideLabelsUnlessEnabled(JobPostResponse updateJob) {
        if (updateJob != null && !labelsAdminEnabled()) {
            updateJob.setJobTags(List.of());
        }
    }
}
