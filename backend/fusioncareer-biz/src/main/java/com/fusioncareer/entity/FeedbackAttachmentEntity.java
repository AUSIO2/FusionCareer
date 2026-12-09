package com.fusioncareer.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

@Data
@TableName("fc_user_feedback_attachment")
public class FeedbackAttachmentEntity {
    @TableId(type = IdType.ASSIGN_ID)
    private Long id;
    private Long feedbackId;
    private Long messageId;
    private Long uploaderUserId;
    private String originalName;
    private String storagePath;
    private Long fileSize;
    private String mimeType;
    private String sha256;
    private LocalDateTime createdAt;
}
