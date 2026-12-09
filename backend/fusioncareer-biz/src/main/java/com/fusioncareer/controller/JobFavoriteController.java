package com.fusioncareer.controller;

import cn.dev33.satoken.annotation.SaCheckLogin;
import cn.dev33.satoken.stp.StpUtil;
import com.fusioncareer.common.PageResult;
import com.fusioncareer.common.R;
import com.fusioncareer.config.JobCapabilitiesProperties;
import com.fusioncareer.dto.res.JobFavoriteResponse;
import com.fusioncareer.exception.ResultCode;
import com.fusioncareer.exception.ServiceException;
import com.fusioncareer.service.JobFavoriteService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@SaCheckLogin
@RestController
@RequestMapping("/job/favorites")
@RequiredArgsConstructor
@Tag(name = "岗位收藏", description = "用户端 - 岗位收藏接口")
public class JobFavoriteController {

    private final JobFavoriteService readFavoriteService;
    private final JobCapabilitiesProperties readCapabilities;

    @PutMapping("/{jobPostId}")
    @Operation(summary = "收藏岗位")
    public R<Void> saveFavorite(@PathVariable("jobPostId") Long readJobId) {
        long readUserId = StpUtil.getLoginIdAsLong();
        requireWrite(readUserId);
        readFavoriteService.saveFavorite(readUserId, readJobId);
        return R.success();
    }

    @DeleteMapping("/{jobPostId}")
    @Operation(summary = "取消收藏岗位")
    public R<Void> deleteFavorite(@PathVariable("jobPostId") Long readJobId) {
        long readUserId = StpUtil.getLoginIdAsLong();
        requireWrite(readUserId);
        readFavoriteService.deleteFavorite(readUserId, readJobId);
        return R.success();
    }

    @GetMapping
    @Operation(summary = "分页查询我的岗位收藏")
    public R<PageResult<JobFavoriteResponse>> loadFavorites(
            @RequestParam(name = "page", defaultValue = "1") int readPage,
            @RequestParam(name = "size", defaultValue = "20") int readSize,
            HttpServletResponse updateResponse) {
        long readUserId = StpUtil.getLoginIdAsLong();
        requireRead(readUserId);
        PageResult<JobFavoriteResponse> readFavorites = readFavoriteService.loadFavorites(
                readUserId, readPage, readSize);
        if (!readCapabilities.labelsPublicEnabledFor(readUserId)) {
            readFavorites.getList().stream()
                    .map(JobFavoriteResponse::job)
                    .filter(java.util.Objects::nonNull)
                    .forEach(readJob -> readJob.setJobTags(java.util.List.of()));
        }
        updateResponse.setHeader("Cache-Control", "private, no-store");
        return R.success(readFavorites);
    }

    private void requireRead(long readUserId) {
        if (!readCapabilities.favoritesReadEnabledFor(readUserId)) {
            throw ServiceException.of(ResultCode.FORBIDDEN, "岗位收藏功能尚未开放");
        }
    }

    private void requireWrite(long readUserId) {
        if (!readCapabilities.favoritesWriteEnabledFor(readUserId)) {
            throw ServiceException.of(ResultCode.FORBIDDEN, "岗位收藏写入功能尚未开放");
        }
    }
}
