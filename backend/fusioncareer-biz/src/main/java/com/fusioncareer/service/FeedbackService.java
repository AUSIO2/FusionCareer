package com.fusioncareer.service;

import com.fusioncareer.common.PageResult;
import com.fusioncareer.dto.req.AdminFeedbackUpdateRequest;
import com.fusioncareer.dto.req.FeedbackCreateRequest;
import com.fusioncareer.dto.req.FeedbackMessageRequest;
import com.fusioncareer.dto.res.FeedbackDetailResponse;
import com.fusioncareer.dto.res.FeedbackSummaryResponse;
import com.fusioncareer.entity.FeedbackAttachmentEntity;
import com.fusioncareer.enums.FeedbackCategory;
import com.fusioncareer.enums.FeedbackPortal;
import com.fusioncareer.enums.FeedbackPriority;
import com.fusioncareer.enums.FeedbackStatus;
import com.fusioncareer.enums.UserRole;
import org.springframework.core.io.Resource;
import org.springframework.web.multipart.MultipartFile;

import java.time.LocalDate;
import java.util.List;

public interface FeedbackService {

    FeedbackDetailResponse createFeedback(
            Long userId, UserRole role, FeedbackCreateRequest request, List<MultipartFile> files);

    PageResult<FeedbackSummaryResponse> listOwnFeedback(
            Long userId, int page, int size, FeedbackStatus status);

    FeedbackDetailResponse getOwnFeedback(Long userId, Long feedbackId);

    FeedbackDetailResponse addUserMessage(Long userId, Long feedbackId, FeedbackMessageRequest request);

    FeedbackDetailResponse closeOwnFeedback(Long userId, Long feedbackId, Long expectedVersion);

    FeedbackDetailResponse reopenOwnFeedback(Long userId, Long feedbackId, Long expectedVersion);

    FeedbackDetailResponse withdrawOwnFeedback(Long userId, Long feedbackId, Long expectedVersion);

    long countOwnUnread(Long userId);

    PageResult<FeedbackSummaryResponse> listAdminFeedback(
            int page, int size, FeedbackStatus status, FeedbackCategory category,
            FeedbackPriority priority, FeedbackPortal sourcePortal, String keyword,
            boolean onlyMine, Long adminId, LocalDate createdFrom, LocalDate createdTo);

    FeedbackDetailResponse getAdminFeedback(Long feedbackId);

    FeedbackDetailResponse claimFeedback(Long adminId, Long feedbackId, Long expectedVersion);

    FeedbackDetailResponse updateAdminFeedback(
            Long adminId, Long feedbackId, AdminFeedbackUpdateRequest request);

    FeedbackDetailResponse addAdminMessage(
            Long adminId, Long feedbackId, FeedbackMessageRequest request, boolean internal);

    long countAdminUnread();

    FeedbackAttachmentDownload loadOwnAttachment(Long userId, Long feedbackId, Long attachmentId);

    FeedbackAttachmentDownload loadAdminAttachment(Long feedbackId, Long attachmentId);

    record FeedbackAttachmentDownload(FeedbackAttachmentEntity metadata, Resource resource) {
    }
}
