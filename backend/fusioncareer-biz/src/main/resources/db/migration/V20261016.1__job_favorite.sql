CREATE TABLE IF NOT EXISTS `fc_job_favorite`
(
    `user_id`               BIGINT       NOT NULL COMMENT '收藏用户 ID',
    `job_post_id`           BIGINT       NOT NULL COMMENT '收藏岗位 ID',
    `position_name_snapshot` VARCHAR(128) NOT NULL COMMENT '收藏时岗位名称快照',
    `company_name_snapshot`  VARCHAR(128) NOT NULL COMMENT '收藏时单位名称快照',
    `created_at`             DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '收藏时间',
    PRIMARY KEY (`user_id`, `job_post_id`),
    KEY `idx_favorite_user_created` (`user_id`, `created_at`, `job_post_id`),
    KEY `idx_favorite_job` (`job_post_id`)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4
  COMMENT = '用户岗位收藏表';
