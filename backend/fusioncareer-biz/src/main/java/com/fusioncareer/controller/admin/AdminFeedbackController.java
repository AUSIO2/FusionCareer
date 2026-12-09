package com.fusioncareer.controller.admin;

import cn.dev33.satoken.annotation.SaCheckRole;
import cn.dev33.satoken.stp.StpUtil;
import com.fusioncareer.common.PageResult;
import com.fusioncareer.common.R;
import com.fusioncareer.dto.req.AdminFeedbackUpdateRequest;
import com.fusioncareer.dto.req.FeedbackMessageRequest;
import com.fusioncareer.dto.res.FeedbackDetailResponse;
import com.fusioncareer.dto.res.FeedbackSummaryResponse;
import com.fusioncareer.enums.FeedbackCategory;
import com.fusioncareer.enums.FeedbackPortal;
import com.fusioncareer.enums.FeedbackPriority;
import com.fusioncareer.enums.FeedbackStatus;
import com.fusioncareer.service.FeedbackService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.core.io.Resource;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.Map;

@SaCheckRole("ADMIN")
@RestController
@RequestMapping("/admin/feedback")
@RequiredArgsConstructor
@Tag(name = "反馈管理", description = "管理员处理客户端和管理端提交的用户反馈")
public class AdminFeedbackController {

    private final FeedbackService feedbackService;

    @GetMapping("/list")
    @Operation(summary = "分页筛选用户反馈")
    public R<PageResult<FeedbackSummaryResponse>> listFeedback(
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "20") int size,
            @RequestParam(required = false) FeedbackStatus status,
            @RequestParam(required = false) FeedbackCategory category,
            @RequestParam(required = false) FeedbackPriority priority,
            @RequestParam(required = false) FeedbackPortal sourcePortal,
            @RequestParam(required = false) String keyword,
            @RequestParam(defaultValue = "false") boolean onlyMine,
            @RequestParam(required = false)
            @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate createdFrom,
            @RequestParam(required = false)
            @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate createdTo) {
        return R.success(feedbackService.listAdminFeedback(
                page, size, status, category, priority, sourcePortal, keyword,
                onlyMine, StpUtil.getLoginIdAsLong(), createdFrom, createdTo));
    }

    @GetMapping("/unread-count")
    @Operation(summary = "查询管理员未读反馈更新数")
    public R<Map<String, Long>> countUnread() {
        return R.success(Map.of("count", feedbackService.countAdminUnread()));
    }

    @GetMapping("/{id}")
    @Operation(summary = "查询反馈详情和完整处理时间线")
    public R<FeedbackDetailResponse> getFeedback(@PathVariable Long id) {
        return R.success(feedbackService.getAdminFeedback(id));
    }

    @PutMapping("/{id}/claim")
    @Operation(summary = "领取反馈")
    public R<FeedbackDetailResponse> claimFeedback(
            @PathVariable Long id, @RequestParam Long expectedVersion) {
        return R.success(feedbackService.claimFeedback(
                StpUtil.getLoginIdAsLong(), id, expectedVersion));
    }

    @PutMapping("/{id}/status")
    @Operation(summary = "更新反馈状态或优先级")
    public R<FeedbackDetailResponse> updateFeedback(
            @PathVariable Long id, @RequestBody AdminFeedbackUpdateRequest request) {
        return R.success(feedbackService.updateAdminFeedback(
                StpUtil.getLoginIdAsLong(), id, request));
    }

    @PostMapping("/{id}/messages")
    @Operation(summary = "向反馈提交者公开回复")
    public R<FeedbackDetailResponse> addMessage(
            @PathVariable Long id, @RequestBody FeedbackMessageRequest request) {
        return R.success(feedbackService.addAdminMessage(
                StpUtil.getLoginIdAsLong(), id, request, false));
    }

    @PostMapping("/{id}/notes")
    @Operation(summary = "添加仅管理员可见的内部备注")
    public R<FeedbackDetailResponse> addInternalNote(
            @PathVariable Long id, @RequestBody FeedbackMessageRequest request) {
        return R.success(feedbackService.addAdminMessage(
                StpUtil.getLoginIdAsLong(), id, request, true));
    }

    @GetMapping("/{id}/attachments/{attachmentId}")
    @Operation(summary = "查看反馈截图")
    public ResponseEntity<Resource> loadAttachment(
            @PathVariable Long id, @PathVariable Long attachmentId) {
        FeedbackService.FeedbackAttachmentDownload download =
                feedbackService.loadAdminAttachment(id, attachmentId);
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
