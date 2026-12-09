package com.fusioncareer.controller.internal;

import com.fusioncareer.common.PageResult;
import com.fusioncareer.common.R;
import com.fusioncareer.dto.req.JobPostQueryRequest;
import com.fusioncareer.dto.req.JobPostRequest;
import com.fusioncareer.dto.req.JobPostEvidenceMergeRequest;
import com.fusioncareer.dto.req.JobRecycleRequest;
import com.fusioncareer.dto.res.JobPostAdminResponse;
import com.fusioncareer.dto.res.JobPostResponse;
import com.fusioncareer.exception.ResultCode;
import com.fusioncareer.exception.ServiceException;
import com.fusioncareer.service.JobPostService;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;

/**
 * Internal - 岗位信息管理接口
 *
 * @author Xiong Heng
 */
@RestController
@RequestMapping("/internal/job-post")
@RequiredArgsConstructor
@Tag(name = "内部岗位管理接口", description = "Internal - 岗位信息管理接口")
public class InternalJobPostController {

    private final JobPostService jobPostService;

    @PostMapping
    @Operation(summary = "创建岗位")
    public R<JobPostResponse> create(@RequestBody JobPostRequest request) {
        rejectManagedTags(request);
        return R.success(jobPostService.createJobPost(request));
    }

    @PostMapping("/batch")
    @Operation(summary = "批量创建岗位")
    public R<Void> createBatch(@RequestBody List<JobPostRequest> requests) {
        requests.forEach(this::rejectManagedTags);
        jobPostService.createJobPostBatch(requests);
        return R.success();
    }

    @GetMapping("/{id}")
    @Operation(summary = "获取岗位详情")
    public R<JobPostResponse> getById(@PathVariable Long id) {
        return R.success(jobPostService.getInternalJobPost(id));
    }

    @GetMapping("/list")
    @Operation(summary = "分页查询岗位列表")
    public R<PageResult<JobPostAdminResponse>> list(JobPostQueryRequest query) {
        return R.success(jobPostService.listJobs(query));
    }

    @PutMapping("/{id}")
    @Operation(summary = "更新岗位信息")
    public R<Void> update(@PathVariable Long id, @RequestBody JobPostRequest request) {
        rejectManagedTags(request);
        jobPostService.updateJobPost(id, request);
        return R.success();
    }

    @PutMapping("/{id}/merge-evidence")
    @Operation(summary = "将兼容的重复岗位证据合并到已存在岗位")
    public R<JobPostAdminResponse> mergeEvidence(
            @PathVariable Long id,
            @RequestBody JobPostEvidenceMergeRequest request) {
        if (request != null && request.getIncoming() != null) {
            rejectManagedTags(request.getIncoming());
        }
        return R.success(jobPostService.mergeJobPostEvidence(id, request));
    }

    @DeleteMapping("/{id}")
    @Operation(summary = "删除岗位")
    public R<Void> delete(@PathVariable Long id, @RequestParam(required = false) Long expectedVersion) {
        jobPostService.deleteJobPost(id, expectedVersion);
        return R.success();
    }

    @PostMapping("/recycle-batch")
    @Operation(summary = "批量将岗位移入回收站")
    public R<Void> recycleBatch(@RequestBody List<JobRecycleRequest> requests) {
        jobPostService.recycleJobs(requests);
        return R.success();
    }

    private void rejectManagedTags(JobPostRequest readRequest) {
        if (readRequest.getJobTags() != null) {
            throw ServiceException.of(ResultCode.VALIDATE_FAILED,
                    "内部接口不能设置人工审核岗位标签");
        }
    }
}
