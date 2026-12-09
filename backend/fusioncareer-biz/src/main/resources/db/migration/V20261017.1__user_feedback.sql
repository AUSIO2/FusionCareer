CREATE TABLE IF NOT EXISTS `fc_user_feedback`
(
    `id`                       BIGINT        NOT NULL COMMENT '反馈 ID（雪花算法）',
    `user_id`                  BIGINT        NOT NULL COMMENT '提交用户 ID',
    `request_id`               VARCHAR(64)   NOT NULL COMMENT '客户端幂等请求 ID',
    `submitter_role_snapshot`  VARCHAR(16)   NOT NULL COMMENT '提交时角色快照',
    `category`                 VARCHAR(32)   NOT NULL COMMENT '反馈类型',
    `title`                    VARCHAR(100)  NOT NULL COMMENT '反馈标题',
    `content`                  VARCHAR(4000) NOT NULL COMMENT '反馈正文',
    `contact`                  VARCHAR(128)           DEFAULT NULL COMMENT '可选联系方式',
    `source_portal`            VARCHAR(24)   NOT NULL COMMENT 'USER_PORTAL / ADMIN_PORTAL',
    `source_module`            VARCHAR(64)            DEFAULT NULL COMMENT '提交来源模块',
    `source_route`             VARCHAR(256)           DEFAULT NULL COMMENT '清理后的站内路由',
    `status`                   VARCHAR(24)   NOT NULL DEFAULT 'PENDING',
    `priority`                 VARCHAR(16)   NOT NULL DEFAULT 'NORMAL',
    `assignee_user_id`         BIGINT                 DEFAULT NULL COMMENT '当前处理管理员',
    `version`                  BIGINT        NOT NULL DEFAULT 0 COMMENT '并发版本',
    `user_unread_count`        INT           NOT NULL DEFAULT 0,
    `admin_unread_count`       INT           NOT NULL DEFAULT 1,
    `resolved_at`              DATETIME(3)            DEFAULT NULL,
    `closed_at`                DATETIME(3)            DEFAULT NULL,
    `created_at`               DATETIME(3)   NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    `updated_at`               DATETIME(3)   NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_feedback_user_request` (`user_id`, `request_id`),
    KEY `idx_feedback_user_created` (`user_id`, `created_at`, `id`),
    KEY `idx_feedback_status_updated` (`status`, `updated_at`, `id`),
    KEY `idx_feedback_category_created` (`category`, `created_at`, `id`),
    KEY `idx_feedback_assignee_updated` (`assignee_user_id`, `updated_at`, `id`),
    CONSTRAINT `chk_feedback_unread` CHECK (`user_unread_count` >= 0 AND `admin_unread_count` >= 0)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4
  COMMENT = '用户反馈工单';

CREATE TABLE IF NOT EXISTS `fc_user_feedback_message`
(
    `id`               BIGINT        NOT NULL COMMENT '消息 ID（雪花算法）',
    `feedback_id`      BIGINT        NOT NULL COMMENT '反馈 ID',
    `author_user_id`   BIGINT        NOT NULL COMMENT '作者用户 ID',
    `author_type`      VARCHAR(16)   NOT NULL COMMENT 'USER / ADMIN',
    `content`          VARCHAR(4000) NOT NULL COMMENT '消息正文',
    `internal`         TINYINT(1)    NOT NULL DEFAULT 0 COMMENT '是否仅管理员可见',
    `created_at`       DATETIME(3)   NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    PRIMARY KEY (`id`),
    KEY `idx_feedback_message_feedback_created` (`feedback_id`, `created_at`, `id`)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4
  COMMENT = '用户反馈公开回复与管理员内部备注';

CREATE TABLE IF NOT EXISTS `fc_user_feedback_attachment`
(
    `id`               BIGINT       NOT NULL COMMENT '附件 ID（雪花算法）',
    `feedback_id`      BIGINT       NOT NULL COMMENT '反馈 ID',
    `message_id`       BIGINT                DEFAULT NULL COMMENT '所属补充消息；首条反馈附件为空',
    `uploader_user_id` BIGINT       NOT NULL COMMENT '上传用户 ID',
    `original_name`    VARCHAR(255) NOT NULL,
    `storage_path`     VARCHAR(512) NOT NULL,
    `file_size`        BIGINT       NOT NULL,
    `mime_type`        VARCHAR(64)  NOT NULL,
    `sha256`           CHAR(64)     NOT NULL,
    `created_at`       DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    PRIMARY KEY (`id`),
    KEY `idx_feedback_attachment_feedback` (`feedback_id`, `created_at`, `id`),
    CONSTRAINT `chk_feedback_attachment_size` CHECK (`file_size` > 0)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4
  COMMENT = '用户反馈截图附件';

CREATE TABLE IF NOT EXISTS `fc_user_feedback_event`
(
    `id`               BIGINT        NOT NULL COMMENT '事件 ID（雪花算法）',
    `feedback_id`      BIGINT        NOT NULL COMMENT '反馈 ID',
    `operator_user_id` BIGINT        NOT NULL COMMENT '操作用户 ID',
    `event_type`       VARCHAR(32)   NOT NULL,
    `before_value`     VARCHAR(64)            DEFAULT NULL,
    `after_value`      VARCHAR(64)            DEFAULT NULL,
    `note`             VARCHAR(1000)          DEFAULT NULL,
    `user_visible`     TINYINT(1)    NOT NULL DEFAULT 1,
    `created_at`       DATETIME(3)   NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    PRIMARY KEY (`id`),
    KEY `idx_feedback_event_feedback_created` (`feedback_id`, `created_at`, `id`)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4
  COMMENT = '用户反馈状态与处理审计';
