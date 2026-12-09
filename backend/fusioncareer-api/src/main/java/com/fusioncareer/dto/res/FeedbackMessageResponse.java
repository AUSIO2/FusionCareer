package com.fusioncareer.dto.res;

import com.fusioncareer.enums.FeedbackAuthorType;

import java.time.LocalDateTime;

public record FeedbackMessageResponse(
        String id,
        String authorUserId,
        String authorName,
        FeedbackAuthorType authorType,
        String content,
        boolean internal,
        LocalDateTime createdAt) {
}
