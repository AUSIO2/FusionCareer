package com.fusioncareer.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.baomidou.mybatisplus.annotation.Version;
import com.fusioncareer.enums.FeedbackCategory;
import com.fusioncareer.enums.FeedbackPortal;
import com.fusioncareer.enums.FeedbackPriority;
import com.fusioncareer.enums.FeedbackStatus;
import com.fusioncareer.enums.UserRole;
import lombok.Data;

import java.time.LocalDateTime;

@Data
@TableName("fc_user_feedback")
public class UserFeedbackEntity {
    @TableId(type = IdType.ASSIGN_ID)
    private Long id;
    private Long userId;
    private String requestId;
    private UserRole submitterRoleSnapshot;
    private FeedbackCategory category;
    private String title;
    private String content;
    private String contact;
    private FeedbackPortal sourcePortal;
    private String sourceModule;
    private String sourceRoute;
    private FeedbackStatus status;
    private FeedbackPriority priority;
    private Long assigneeUserId;
    @Version
    private Long version;
    private Integer userUnreadCount;
    private Integer adminUnreadCount;
    private LocalDateTime resolvedAt;
    private LocalDateTime closedAt;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
}
