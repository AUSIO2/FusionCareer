package com.fusioncareer.dto.req;

import lombok.Data;

@Data
public class FeedbackMessageRequest {
    private Long expectedVersion;
    private String content;
}
