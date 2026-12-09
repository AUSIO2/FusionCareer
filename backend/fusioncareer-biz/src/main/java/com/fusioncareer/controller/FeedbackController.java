package com.fusioncareer.controller;

import cn.dev33.satoken.annotation.SaCheckLogin;
import cn.dev33.satoken.stp.StpUtil;
import com.fusioncareer.common.PageResult;
import com.fusioncareer.common.R;
import com.fusioncareer.config.FeedbackProperties;
import com.fusioncareer.dto.req.FeedbackCreateRequest;
import com.fusioncareer.dto.req.FeedbackMessageRequest;
import com.fusioncareer.dto.res.FeedbackCapabilitiesResponse;
import com.fusioncareer.dto.res.FeedbackDetailResponse;
import com.fusioncareer.dto.res.FeedbackSummaryResponse;
import com.fusioncareer.dto.res.UserResponse;
import com.fusioncareer.enums.FeedbackStatus;
import com.fusioncareer.service.FeedbackService;
import com.fusioncareer.service.UserService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.core.io.Resource;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

@SaCheckLogin
@RestController
@RequestMapping("/feedback")
@RequiredArgsConstructor
@Tag(name = "用户反馈", description = "客户端与管理端账号共用的反馈提交和查询接口")
public class FeedbackController {

    private final FeedbackService feedbackService;
    private final FeedbackProperties properties;
    private final UserService userService;

    @GetMapping("/capabilities")
    @Operation(summary = "查询当前账号可用的反馈能力")
    public R<FeedbackCapabilitiesResponse> readCapabilities() {
        boolean readEnabled = properties.isReadEnabled();
        boolean writeEnabled = readEnabled && properties.isWriteEnabled();
        boolean adminEnabled = readEnabled && properties.isAdminEnabled()
                && StpUtil.hasRole("ADMIN");
        return R.success(new FeedbackCapabilitiesResponse(
                readEnabled, writeEnabled, adminEnabled,
                writeEnabled && properties.isAttachmentsEnabled()));
    }

    @PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @Operation(summary = "提交用户反馈")
    public R<FeedbackDetailResponse> createFeedback(
            @RequestPart("payload") FeedbackCreateRequest request,
            @RequestPart(name = "files", required = false) List<MultipartFile> files) {
        long userId = StpUtil.getLoginIdAsLong();
        UserResponse user = userService.getUserById(userId);
        return R.success(feedbackService.createFeedback(
                userId, user == null ? null : user.getRole(), request, files));
    }

    @GetMapping
    @Operation(summary = "分页查询我提交的反馈")
    public R<PageResult<FeedbackSummaryResponse>> listOwnFeedback(
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "20") int size,
            @RequestParam(required = false) FeedbackStatus status) {
        return R.success(feedbackService.listOwnFeedback(
                StpUtil.getLoginIdAsLong(), page, size, status));
    }

    @GetMapping("/unread-count")
    @Operation(summary = "查询我的未读反馈更新数")
    public R<Map<String, Long>> countUnread() {
        return R.success(Map.of("count",
                feedbackService.countOwnUnread(StpUtil.getLoginIdAsLong())));
    }

    @GetMapping("/{id}")
    @Operation(summary = "查询我的反馈详情")
    public R<FeedbackDetailResponse> getOwnFeedback(@PathVariable Long id) {
        return R.success(feedbackService.getOwnFeedback(StpUtil.getLoginIdAsLong(), id));
    }

    @PostMapping("/{id}/messages")
    @Operation(summary = "补充反馈信息或回复管理员")
    public R<FeedbackDetailResponse> addMessage(
            @PathVariable Long id, @RequestBody FeedbackMessageRequest request) {
        return R.success(feedbackService.addUserMessage(
                StpUtil.getLoginIdAsLong(), id, request));
    }

    @PutMapping("/{id}/close")
    @Operation(summary = "确认问题已解决并关闭反馈")
    public R<FeedbackDetailResponse> closeFeedback(
            @PathVariable Long id, @RequestParam Long expectedVersion) {
        return R.success(feedbackService.closeOwnFeedback(
                StpUtil.getLoginIdAsLong(), id, expectedVersion));
    }

    @PutMapping("/{id}/reopen")
    @Operation(summary = "反馈仍有问题，重新打开")
    public R<FeedbackDetailResponse> reopenFeedback(
            @PathVariable Long id, @RequestParam Long expectedVersion) {
        return R.success(feedbackService.reopenOwnFeedback(
                StpUtil.getLoginIdAsLong(), id, expectedVersion));
    }

    @DeleteMapping("/{id}")
    @Operation(summary = "撤回反馈")
    public R<FeedbackDetailResponse> withdrawFeedback(
            @PathVariable Long id, @RequestParam Long expectedVersion) {
        return R.success(feedbackService.withdrawOwnFeedback(
                StpUtil.getLoginIdAsLong(), id, expectedVersion));
    }

    @GetMapping("/{id}/attachments/{attachmentId}")
    @Operation(summary = "查看我的反馈截图")
    public ResponseEntity<Resource> loadAttachment(
            @PathVariable Long id, @PathVariable Long attachmentId) {
        return attachmentResponse(feedbackService.loadOwnAttachment(
                StpUtil.getLoginIdAsLong(), id, attachmentId));
    }

    private ResponseEntity<Resource> attachmentResponse(
            FeedbackService.FeedbackAttachmentDownload download) {
        MediaType mediaType;
        try {
            mediaType = MediaType.parseMediaType(download.metadata().getMimeType());
        } catch (Exception error) {
            mediaType = MediaType.APPLICATION_OCTET_STREAM;
        }
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.inline()
                        .filename(download.metadata().getOriginalName(), StandardCharsets.UTF_8)
                        .build().toString())
                .header(HttpHeaders.CACHE_CONTROL, "private, no-store")
                .contentType(mediaType)
                .contentLength(download.metadata().getFileSize())
                .body(download.resource());
    }
}
