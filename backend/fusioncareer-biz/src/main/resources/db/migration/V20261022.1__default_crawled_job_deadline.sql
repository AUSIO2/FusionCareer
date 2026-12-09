-- Backfill active crawled jobs only. Recycled rows are evidence/audit records.
UPDATE `fc_job_post`
SET `application_deadline` = DATE_ADD(DATE(`created_at`), INTERVAL 1 MONTH),
    `updated_at` = GREATEST(
        CURRENT_TIMESTAMP,
        DATE_ADD(`updated_at`, INTERVAL 1 SECOND))
WHERE `source_type` = 2
  AND `status` IN (0, 1)
  AND `application_deadline` IS NULL;
