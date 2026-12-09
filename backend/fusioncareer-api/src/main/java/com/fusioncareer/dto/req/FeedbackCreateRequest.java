package com.fusioncareer.dto.req;

import com.fusioncareer.enums.FeedbackCategory;
import com.fusioncareer.enums.FeedbackPortal;
import lombok.Data;

@Data
public class FeedbackCreateRequest {
    private String requestId;
    private FeedbackCategory category;
    private String title;
    private String content;
    private String contact;
    private FeedbackPortal sourcePortal;
    private String sourceModule;
    private String sourceRoute;
}
