-- 历史汇总证据；不生成或回填个人登录、访问流水。
CREATE TABLE IF NOT EXISTS `fc_history_site_entry_daily`
(
    `day`           DATE         NOT NULL COMMENT '身份不可识别的入口请求所属上海日期',
    `request_count` BIGINT       NOT NULL COMMENT '原始日志汇总的入口请求数',
    `observed_from` DATETIME(6)  NOT NULL COMMENT '原始观测区间起点（含）',
    `observed_to`   DATETIME(6)  NOT NULL COMMENT '原始观测区间终点（不含）',
    `source_sha256` CHAR(64)     CHARACTER SET ascii COLLATE ascii_bin NOT NULL COMMENT '来源证据 SHA-256',
    `import_batch`  VARCHAR(64)  NOT NULL COMMENT '导入批次',
    `imported_at`   DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    PRIMARY KEY (`day`)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4
  COMMENT = '网站入口请求的历史逐日汇总（身份不可识别）';

CREATE TABLE IF NOT EXISTS `fc_history_login_snapshot`
(
    `snapshot_key`     CHAR(64)     CHARACTER SET ascii COLLATE ascii_bin NOT NULL COMMENT '幂等快照键',
    `cohort`           VARCHAR(16)  NOT NULL COMMENT '捕获时按当前账号归类：STUDENT / ALL',
    `grain`            VARCHAR(16)  NOT NULL COMMENT '原始汇总粒度：PERIOD / DAY',
    `period_start`     DATETIME(6)  NOT NULL COMMENT '原始统计区间起点（含）',
    `period_end`       DATETIME(6)  NOT NULL COMMENT '原始统计区间终点（不含）',
    `login_count`      BIGINT                DEFAULT NULL COMMENT '留存日志观测登录次数；未知为 NULL',
    `login_user_count` BIGINT                DEFAULT NULL COMMENT '留存日志观测去重登录人数；未知为 NULL',
    `coverage_status`  VARCHAR(16)  NOT NULL DEFAULT 'PARTIAL' COMMENT 'PARTIAL：历史日志不完整，观测值不代表完整总数',
    `captured_at`      DATETIME(6)  NOT NULL COMMENT '原始快照采集时间',
    `source_sha256`    CHAR(64)     CHARACTER SET ascii COLLATE ascii_bin NOT NULL COMMENT '来源证据 SHA-256',
    `import_batch`     VARCHAR(64)  NOT NULL COMMENT '导入批次',
    `imported_at`      DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    PRIMARY KEY (`snapshot_key`),
    UNIQUE KEY `uk_history_login_window` (`cohort`, `grain`, `period_start`, `period_end`, `captured_at`),
    KEY `idx_history_login_overlap` (`cohort`, `grain`, `period_end`, `period_start`)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4
  COMMENT = '历史登录汇总快照，保留原始窗口和未知值';
