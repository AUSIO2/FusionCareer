package com.fusioncareer.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

@Data
@Component
@ConfigurationProperties(prefix = "feedback")
public class FeedbackProperties {
    private boolean readEnabled = false;
    private boolean writeEnabled = false;
    private boolean adminEnabled = false;
    private boolean attachmentsEnabled = false;
    private int maxAttachments = 3;
    private long maxAttachmentBytes = 5L * 1024 * 1024;
    private long maxRequestAttachmentBytes = 10L * 1024 * 1024;
    private int maxSubmissionsPerHour = 5;
    private int maxSubmissionsPerDay = 20;
}
