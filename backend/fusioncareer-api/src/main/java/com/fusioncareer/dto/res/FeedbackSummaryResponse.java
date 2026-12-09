package com.fusioncareer.dto.res;

import com.fusioncareer.enums.FeedbackCategory;
import com.fusioncareer.enums.FeedbackPortal;
import com.fusioncareer.enums.FeedbackPriority;
import com.fusioncareer.enums.FeedbackStatus;
import com.fusioncareer.enums.UserRole;

import java.time.LocalDateTime;

public record FeedbackSummaryResponse(
        String id,
        String submitterUserId,
        String submitterName,
        UserRole submitterRole,
        FeedbackCategory category,
        String title,
        String contentPreview,
        FeedbackStatus status,
        FeedbackPriority priority,
        FeedbackPortal sourcePortal,
        String sourceModule,
        String assigneeUserId,
        String assigneeName,
        long version,
        int unreadCount,
        LocalDateTime createdAt,
        LocalDateTime updatedAt,
        LocalDateTime resolvedAt,
        LocalDateTime closedAt) {
}
