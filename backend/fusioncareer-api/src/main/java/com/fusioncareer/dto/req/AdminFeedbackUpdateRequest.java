package com.fusioncareer.dto.req;

import com.fusioncareer.enums.FeedbackPriority;
import com.fusioncareer.enums.FeedbackStatus;
import lombok.Data;

@Data
public class AdminFeedbackUpdateRequest {
    private Long expectedVersion;
    private FeedbackStatus status;
    private FeedbackPriority priority;
}
