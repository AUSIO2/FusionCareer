CREATE TABLE IF NOT EXISTS `fc_user_activity_log`
(
    `id`                  BIGINT       NOT NULL AUTO_INCREMENT COMMENT '活动记录 ID',
    `event_id`            CHAR(36)     CHARACTER SET ascii COLLATE ascii_bin NOT NULL COMMENT 'UUID 幂等事件 ID',
    `event_type`          VARCHAR(16)  NOT NULL COMMENT 'LOGIN / VISIT',
    `user_id`             BIGINT       NOT NULL COMMENT '活动发生时的用户 ID',
    `user_role`           TINYINT      NOT NULL COMMENT '活动发生时角色：0-普通用户 1-管理员 2-超级管理员',
    `has_school_identity` BOOLEAN      NOT NULL COMMENT '活动发生时是否有非空学工号',
    `source`              VARCHAR(16)  NOT NULL COMMENT 'SSO / MOCK / WEB',
    `created_at`          DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '上海时间',
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_user_activity_event` (`user_id`, `event_type`, `event_id`),
    KEY `idx_user_activity_event_time` (`event_type`, `created_at`, `user_id`),
    KEY `idx_user_activity_cohort_time` (`user_role`, `has_school_identity`, `event_type`, `created_at`, `user_id`)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4
  COMMENT = '用户登录与页面访问活动记录';
