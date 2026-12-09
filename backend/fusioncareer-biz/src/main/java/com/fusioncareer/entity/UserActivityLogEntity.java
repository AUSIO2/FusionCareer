package com.fusioncareer.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.fusioncareer.enums.UserRole;
import lombok.Data;

import java.time.LocalDateTime;

@Data
@TableName("fc_user_activity_log")
public class UserActivityLogEntity {
    @TableId(type = IdType.AUTO)
    private Long id;
    private String eventId;
    private String eventType;
    private Long userId;
    private UserRole userRole;
    private Boolean hasSchoolIdentity;
    private String source;
    private LocalDateTime createdAt;
}
