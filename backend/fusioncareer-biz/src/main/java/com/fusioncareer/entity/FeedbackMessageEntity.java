package com.fusioncareer.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.fusioncareer.enums.FeedbackAuthorType;
import lombok.Data;

import java.time.LocalDateTime;

@Data
@TableName("fc_user_feedback_message")
public class FeedbackMessageEntity {
    @TableId(type = IdType.ASSIGN_ID)
    private Long id;
    private Long feedbackId;
    private Long authorUserId;
    private FeedbackAuthorType authorType;
    private String content;
    private Boolean internal;
    private LocalDateTime createdAt;
}
