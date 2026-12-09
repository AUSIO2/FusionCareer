package com.fusioncareer.dto.res;

import java.util.List;

public record FeedbackDetailResponse(
        FeedbackSummaryResponse summary,
        String content,
        String contact,
        String sourceRoute,
        List<FeedbackAttachmentResponse> attachments,
        List<FeedbackMessageResponse> messages,
        List<FeedbackEventResponse> events) {
}
