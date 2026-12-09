package com.fusioncareer.controller.admin;

import cn.dev33.satoken.annotation.SaCheckRole;
import com.fusioncareer.common.PageResult;
import com.fusioncareer.common.R;
import com.fusioncareer.dto.res.AdminActivityEventResponse;
import com.fusioncareer.dto.res.AdminActivitySummaryResponse;
import com.fusioncareer.service.AdminActivityService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;

@SaCheckRole("SUPERADMIN")
@RestController
@RequestMapping("/admin/activity")
@RequiredArgsConstructor
@Tag(name = "用户活动统计", description = "仅超级管理员可查询登录和访问统计")
public class AdminActivityController {

    private final AdminActivityService activityService;

    @GetMapping("/summary")
    @Operation(summary = "按日期和账号范围汇总登录与访问")
    public R<AdminActivitySummaryResponse> summary(
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @RequestParam(required = false) String cohort,
            HttpServletResponse response) {
        response.setHeader("Cache-Control", "private, no-store");
        return R.success(activityService.summary(from, to, cohort));
    }

    @GetMapping("/events")
    @Operation(summary = "分页查询登录与访问事件")
    public R<PageResult<AdminActivityEventResponse>> events(
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @RequestParam(required = false) String cohort,
            @RequestParam(required = false) String eventType,
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "20") int size,
            HttpServletResponse response) {
        response.setHeader("Cache-Control", "private, no-store");
        return R.success(activityService.events(from, to, cohort, eventType, page, size));
    }
}
