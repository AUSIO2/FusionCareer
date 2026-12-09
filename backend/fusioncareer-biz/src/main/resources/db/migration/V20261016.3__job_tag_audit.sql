CREATE TABLE IF NOT EXISTS `fc_job_tag_audit`
(
    `id`               BIGINT       NOT NULL COMMENT '审计 ID（雪花算法）',
    `job_post_id`      BIGINT       NOT NULL COMMENT '岗位 ID',
    `operator_user_id` BIGINT       NOT NULL COMMENT '管理员用户 ID',
    `before_tags`      JSON         NOT NULL COMMENT '变更前标签',
    `after_tags`       JSON         NOT NULL COMMENT '变更后标签',
    `policy_version`   VARCHAR(64)  NOT NULL COMMENT '标签规则版本',
    `evidence`         VARCHAR(512) NOT NULL COMMENT '人工审核依据',
    `created_at`       DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    PRIMARY KEY (`id`),
    KEY `idx_job_tag_audit_job_created` (`job_post_id`, `created_at`),
    KEY `idx_job_tag_audit_operator_created` (`operator_user_id`, `created_at`)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4
  COMMENT = '岗位人工标签不可变审计';
