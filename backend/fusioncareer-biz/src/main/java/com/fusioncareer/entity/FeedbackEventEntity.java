package com.fusioncareer.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.fusioncareer.enums.FeedbackEventType;
import lombok.Data;

import java.time.LocalDateTime;

@Data
@TableName("fc_user_feedback_event")
public class FeedbackEventEntity {
    @TableId(type = IdType.ASSIGN_ID)
    private Long id;
    private Long feedbackId;
    private Long operatorUserId;
    private FeedbackEventType eventType;
    private String beforeValue;
    private String afterValue;
    private String note;
    private Boolean userVisible;
    private LocalDateTime createdAt;
}
