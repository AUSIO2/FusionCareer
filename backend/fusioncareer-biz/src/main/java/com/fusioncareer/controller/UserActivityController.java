package com.fusioncareer.controller;

import cn.dev33.satoken.annotation.SaCheckLogin;
import cn.dev33.satoken.stp.StpUtil;
import com.fusioncareer.common.R;
import com.fusioncareer.dto.req.UserVisitRequest;
import com.fusioncareer.service.UserActivityLogService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@SaCheckLogin
@RestController
@RequestMapping("/user/activity")
@RequiredArgsConstructor
@Tag(name = "用户活动", description = "记录已登录用户的页面访问")
public class UserActivityController {

    private final UserActivityLogService activityLogService;

    @PostMapping("/visit")
    @Operation(summary = "记录一次页面访问")
    public R<Void> recordVisit(@RequestBody(required = false) UserVisitRequest request) {
        activityLogService.recordVisit(StpUtil.getLoginIdAsLong(), request == null ? null : request.getEventId());
        return R.success();
    }
}
