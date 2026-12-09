package com.fusioncareer.dto.res;

import java.time.LocalDateTime;

public record FeedbackAttachmentResponse(
        String id,
        String originalName,
        long fileSize,
        String mimeType,
        LocalDateTime createdAt) {
}
