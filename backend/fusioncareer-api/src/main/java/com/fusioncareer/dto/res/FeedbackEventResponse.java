package com.fusioncareer.dto.res;

import com.fusioncareer.enums.FeedbackEventType;

import java.time.LocalDateTime;

public record FeedbackEventResponse(
        String id,
        String operatorUserId,
        String operatorName,
        FeedbackEventType eventType,
        String beforeValue,
        String afterValue,
        String note,
        LocalDateTime createdAt) {
}
