package com.fusioncareer.controller;

import cn.dev33.satoken.annotation.SaCheckLogin;
import cn.dev33.satoken.stp.StpUtil;
import com.fusioncareer.common.PageResult;
import com.fusioncareer.common.R;
import com.fusioncareer.config.JobCapabilitiesProperties;
import com.fusioncareer.dto.req.JobPostQueryRequest;
import com.fusioncareer.dto.res.JobPostResponse;
import com.fusioncareer.exception.ResultCode;
import com.fusioncareer.exception.ServiceException;
import com.fusioncareer.service.JobPostService;
import com.fusioncareer.service.JobFavoriteService;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;

import java.util.List;
import java.util.Set;

/**
 * 用户端 - 岗位浏览 & 筛选接口
 *
 * @author Xiong Heng
 */
@SaCheckLogin
@RestController
@RequestMapping("/job")
@RequiredArgsConstructor
@Tag(name = "岗位接口", description = "用户端 - 岗位浏览 & 筛选接口")
public class JobPostController {

    private final JobPostService jobPostService;
    private final JobFavoriteService readFavoriteService;
    private final JobCapabilitiesProperties readCapabilities;

    @GetMapping("/{id}")
    @Operation(summary = "获取岗位详情")
    public R<JobPostResponse> getById(
            @PathVariable Long id,
            HttpServletResponse updateResponse) {
        long readUserId = StpUtil.getLoginIdAsLong();
        JobPostResponse readJob = jobPostService.getVisibleJobPost(id);
        if (readJob == null) {
            throw ServiceException.of(ResultCode.NOT_FOUND, "岗位不存在或当前不可见");
        }
        applyUserFeatures(List.of(readJob), readUserId);
        updateResponse.setHeader("Cache-Control", "private, no-store");
        return R.success(readJob);
    }

    @GetMapping("/list")
    @Operation(summary = "分页查询岗位列表")
    public R<PageResult<JobPostResponse>> list(
            JobPostQueryRequest query,
            HttpServletResponse updateResponse) {
        long readUserId = StpUtil.getLoginIdAsLong();
        boolean readLabelsEnabled = readCapabilities.labelsPublicEnabledFor(readUserId);
        if (query.getJobTags() != null && !query.getJobTags().isEmpty() && !readLabelsEnabled) {
            throw ServiceException.of(ResultCode.FORBIDDEN, "岗位标签筛选功能尚未开放");
        }
        PageResult<JobPostResponse> readJobs = jobPostService.listPublishedJobPosts(query);
        applyUserFeatures(readJobs.getList(), readUserId);
        updateResponse.setHeader("Cache-Control", "private, no-store");
        return R.success(readJobs);
    }

    private void applyUserFeatures(List<JobPostResponse> updateJobs, long readUserId) {
        boolean readLabelsEnabled = readCapabilities.labelsPublicEnabledFor(readUserId);
        if (!readLabelsEnabled) {
            updateJobs.forEach(updateJob -> updateJob.setJobTags(List.of()));
        }
        if (!readCapabilities.favoritesReadEnabledFor(readUserId) || updateJobs.isEmpty()) {
            updateJobs.forEach(updateJob -> updateJob.setFavorited(false));
            return;
        }
        Set<Long> readFavoriteIds = readFavoriteService.loadFavoriteIds(
                readUserId, updateJobs.stream().map(JobPostResponse::getId).toList());
        updateJobs.forEach(updateJob -> updateJob.setFavorited(
                readFavoriteIds.contains(updateJob.getId())));
    }
}
