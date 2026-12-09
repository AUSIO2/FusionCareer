-- Pause ALL Java/crawler/manual writers before this migration. Retain new columns on application rollback.
SET @admin_version_exists=(SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA=DATABASE() AND TABLE_NAME='fc_job_post' AND COLUMN_NAME='version');
SET @admin_sql=IF(@admin_version_exists=0,'ALTER TABLE fc_job_post ADD COLUMN version BIGINT NOT NULL DEFAULT 0','SELECT 1');
PREPARE admin_stmt FROM @admin_sql; EXECUTE admin_stmt; DEALLOCATE PREPARE admin_stmt;
SET @admin_kind_exists=(SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA=DATABASE() AND TABLE_NAME='fc_job_post' AND COLUMN_NAME='record_kind');
SET @admin_sql=IF(@admin_kind_exists=0,'ALTER TABLE fc_job_post ADD COLUMN record_kind VARCHAR(32) NOT NULL DEFAULT \'UNKNOWN_LEGACY\'','SELECT 1');
PREPARE admin_stmt FROM @admin_sql; EXECUTE admin_stmt; DEALLOCATE PREPARE admin_stmt;
ALTER TABLE fc_job_post ALTER COLUMN status SET DEFAULT 0;
UPDATE fc_job_post SET record_kind='DEDUP_KEEPER_SNAPSHOT' WHERE recycle_reason LIKE '%role=keeper-before;%';
UPDATE fc_job_post SET record_kind='DEDUP_INCOMING' WHERE record_kind<>'DEDUP_KEEPER_SNAPSHOT' AND (recycle_reason LIKE '%role=incoming;%' OR recycle_reason LIKE 'semantic-merge:%' OR recycle_reason LIKE 'semantic-dedup:%');
UPDATE fc_job_post SET record_kind='NORMAL' WHERE record_kind='UNKNOWN_LEGACY' AND (recycle_reason IS NULL OR (recycle_reason NOT LIKE '%dedup%' AND recycle_reason NOT LIKE '%semantic-merge%'));
-- Execute only after the documented writer pause and fc_job_post version/record_kind migration.
CREATE TABLE IF NOT EXISTS fc_admin_permission_grant (
 user_id BIGINT PRIMARY KEY, grant_json LONGTEXT NOT NULL, version BIGINT NOT NULL DEFAULT 1,
 enabled TINYINT NOT NULL DEFAULT 0, valid_until TIMESTAMP(3) NULL, updated_by BIGINT,
 updated_at TIMESTAMP(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3)
);
CREATE TABLE IF NOT EXISTS fc_admin_authorization_epoch (id INT PRIMARY KEY, scope_data_version BIGINT NOT NULL DEFAULT 0);
INSERT IGNORE INTO fc_admin_authorization_epoch VALUES(1,0);
CREATE TABLE IF NOT EXISTS fc_admin_request_dedup (
 actor_id BIGINT NOT NULL, operation VARCHAR(64) NOT NULL, idempotency_key VARCHAR(128) NOT NULL,
 request_hash CHAR(64) NOT NULL, result_ref BIGINT NULL, result_status VARCHAR(32),
 created_at TIMESTAMP(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3), PRIMARY KEY(actor_id,operation,idempotency_key)
);
CREATE TABLE IF NOT EXISTS fc_admin_change_set (
 id BIGINT PRIMARY KEY, command VARCHAR(32) NOT NULL, status VARCHAR(32) NOT NULL,
 proposed_by BIGINT NOT NULL, plan_hash CHAR(64) NOT NULL, grant_version BIGINT NOT NULL,
 plan_json LONGTEXT NOT NULL, reason VARCHAR(1000) NOT NULL, reverts_id BIGINT NULL,
 expires_at TIMESTAMP(3) NOT NULL, applied_at TIMESTAMP(3) NULL,
 created_at TIMESTAMP(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
 INDEX ix_admin_changes(status,created_at), INDEX ix_admin_changes_actor(proposed_by,created_at)
);
CREATE TABLE IF NOT EXISTS fc_admin_change_item (
 change_set_id BIGINT NOT NULL,job_id BIGINT NOT NULL,expected_version BIGINT NULL,applied_version BIGINT NULL,
 before_status INT NULL,after_status INT NOT NULL,snapshot_json LONGTEXT NOT NULL,
 PRIMARY KEY(change_set_id,job_id)
);
CREATE TABLE IF NOT EXISTS fc_admin_approval (
 id BIGINT PRIMARY KEY,change_set_id BIGINT NOT NULL UNIQUE,reviewer_id BIGINT NOT NULL,
 decision VARCHAR(32) NOT NULL,plan_hash CHAR(64) NOT NULL,grant_version BIGINT NOT NULL,
 comment VARCHAR(1000) NOT NULL,created_at TIMESTAMP(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3)
);
CREATE TABLE IF NOT EXISTS fc_admin_audit_event (
 id BIGINT PRIMARY KEY,actor_id BIGINT NULL,origin VARCHAR(64) NOT NULL,resource_type VARCHAR(32) NOT NULL DEFAULT 'JOB_POST',resource_id BIGINT NOT NULL,
 from_version BIGINT NULL,to_version BIGINT NOT NULL,change_set_id BIGINT NULL,event_type VARCHAR(64) NOT NULL,
 snapshot_json LONGTEXT NOT NULL,created_at TIMESTAMP(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
 UNIQUE KEY uk_admin_resource_version(resource_type,resource_id,to_version),INDEX ix_admin_event_change(change_set_id,id)
);
CREATE TABLE IF NOT EXISTS fc_admin_screening_set (
 id BIGINT PRIMARY KEY,operator_id BIGINT NOT NULL,grant_version BIGINT NOT NULL,data_json LONGTEXT NOT NULL,
 expires_at TIMESTAMP(3) NOT NULL,created_at TIMESTAMP(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3)
);
CREATE TABLE IF NOT EXISTS fc_admin_screening_item (
 set_id BIGINT NOT NULL,job_id BIGINT NOT NULL,expected_version BIGINT NOT NULL,
 snapshot_hash CHAR(64) NOT NULL,snapshot_json LONGTEXT NOT NULL,findings_json LONGTEXT NULL,
 PRIMARY KEY(set_id,job_id)
);
CREATE TABLE IF NOT EXISTS fc_admin_analytics_query (
 id BIGINT PRIMARY KEY,operator_id BIGINT NOT NULL,grant_version BIGINT NOT NULL,scope_data_version BIGINT NOT NULL,
 query_json LONGTEXT NOT NULL,result_json LONGTEXT NOT NULL,expires_at TIMESTAMP(3) NOT NULL,
 created_at TIMESTAMP(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3)
);
CREATE TABLE IF NOT EXISTS fc_admin_ai_session (
 operator_id BIGINT PRIMARY KEY,epoch BIGINT NOT NULL DEFAULT 1,active_run_id VARCHAR(64) NULL,
 lease_until TIMESTAMP(3) NULL,grant_version BIGINT NOT NULL,
 updated_at TIMESTAMP(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3)
);
CREATE TABLE IF NOT EXISTS fc_admin_ai_message (
 id BIGINT PRIMARY KEY,operator_id BIGINT NOT NULL,epoch BIGINT NOT NULL,run_id VARCHAR(64) NOT NULL,
 request_id VARCHAR(64) NOT NULL,role VARCHAR(16) NOT NULL,status VARCHAR(32) NOT NULL,
 content LONGTEXT NOT NULL,dependencies_json LONGTEXT NOT NULL,grant_version BIGINT NOT NULL,
 created_at TIMESTAMP(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
 UNIQUE KEY uk_admin_message_request(operator_id,epoch,request_id,role),INDEX ix_admin_messages(operator_id,id)
);
