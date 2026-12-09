package com.fusioncareer.controller;

import cn.dev33.satoken.annotation.SaCheckLogin;
import cn.dev33.satoken.stp.StpUtil;
import com.fusioncareer.common.R;
import com.fusioncareer.config.JobCapabilitiesProperties;
import com.fusioncareer.dto.res.JobCapabilitiesResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** 当前账号可用的岗位功能探测接口。 */
@SaCheckLogin
@RestController
@RequestMapping("/job")
@RequiredArgsConstructor
@Tag(name = "岗位接口", description = "用户端 - 岗位功能探测")
public class JobCapabilitiesController {

    private final JobCapabilitiesProperties properties;

    @GetMapping("/capabilities")
    @Operation(summary = "获取当前账号可用的岗位功能")
    public R<JobCapabilitiesResponse> readCapabilities(HttpServletResponse updateResponse) {
        long userId = StpUtil.getLoginIdAsLong();
        boolean favoritesReadEnabled = properties.favoritesReadEnabledFor(userId);
        boolean favoritesWriteEnabled = properties.favoritesWriteEnabledFor(userId);
        boolean labelsPublicEnabled = properties.labelsPublicEnabledFor(userId);
        boolean labelsAdminEnabled = properties.labelsAdminEnabledFor(userId)
                && StpUtil.hasRole("ADMIN");

        updateResponse.setHeader("Cache-Control", "private, no-store");
        return R.success(new JobCapabilitiesResponse(
                favoritesReadEnabled,
                favoritesWriteEnabled,
                labelsAdminEnabled,
                labelsPublicEnabled));
    }
}
