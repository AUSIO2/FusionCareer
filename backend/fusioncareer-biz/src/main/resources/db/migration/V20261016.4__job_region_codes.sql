-- Additive, backwards-compatible region-code columns.
-- MySQL 8 must accept INSTANT; there is intentionally no blocking fallback.
-- MySQL rejects an explicit LOCK clause with ALGORITHM=INSTANT (ERROR 1221),
-- and INSTANT already guarantees that rows are not rebuilt or copied.
SET @fc_schema_name = DATABASE();

SET @fc_region_columns_ddl = IF(
    (SELECT COUNT(*) FROM information_schema.columns
     WHERE table_schema = @fc_schema_name
       AND table_name = 'fc_job_post'
       AND column_name IN ('province_code', 'city_codes')) = 0,
    'ALTER TABLE `fc_job_post`
       ADD COLUMN `city_codes` JSON NULL
         COMMENT ''GB/T 2260 六位城市代码列表，与工作城市顺序一致'' AFTER `work_cities`,
       ADD COLUMN `province_code` VARCHAR(6) NULL
         COMMENT ''GB/T 2260 六位省级行政区代码'' AFTER `work_province`,
       ALGORITHM=INSTANT',
    'DO 0'
);
PREPARE fc_region_columns_stmt FROM @fc_region_columns_ddl;
EXECUTE fc_region_columns_stmt;
DEALLOCATE PREPARE fc_region_columns_stmt;

-- A partially applied manual migration is unsafe: stop instead of silently
-- leaving only one of the two columns present.
SET @fc_region_column_count = (
    SELECT COUNT(*) FROM information_schema.columns
    WHERE table_schema = @fc_schema_name
      AND table_name = 'fc_job_post'
      AND column_name IN ('province_code', 'city_codes')
);
SET @fc_region_assert_ddl = IF(
    @fc_region_column_count = 2,
    'DO 0',
    'CALL `__fc_abort_partial_job_region_migration__`()'
);
PREPARE fc_region_assert_stmt FROM @fc_region_assert_ddl;
EXECUTE fc_region_assert_stmt;
DEALLOCATE PREPARE fc_region_assert_stmt;

-- Secondary indexes cannot use INSTANT on MySQL 8. INPLACE + LOCK=NONE is the
-- explicit online algorithm; failure stops the migration and never retries with COPY.
SET @fc_region_index_ddl = IF(
    (SELECT COUNT(*) FROM information_schema.statistics
     WHERE table_schema = @fc_schema_name
       AND table_name = 'fc_job_post'
       AND index_name = 'idx_province_code') = 0,
    'ALTER TABLE `fc_job_post`
       ADD INDEX `idx_province_code` (`province_code`),
       ALGORITHM=INPLACE, LOCK=NONE',
    'DO 0'
);
PREPARE fc_region_index_stmt FROM @fc_region_index_ddl;
EXECUTE fc_region_index_stmt;
DEALLOCATE PREPARE fc_region_index_stmt;

-- During a rolling deployment an old Java node can still update display fields
-- without knowing the new code columns. Invalidate unchanged codes in that case
-- so reads safely fall back to the new display value instead of using stale codes.
CREATE TRIGGER IF NOT EXISTS `trg_job_region_code_legacy_update`
BEFORE UPDATE ON `fc_job_post`
FOR EACH ROW
SET NEW.`province_code` = CASE
        WHEN NOT (NEW.`work_province` <=> OLD.`work_province`)
             AND NEW.`province_code` <=> OLD.`province_code`
        THEN NULL ELSE NEW.`province_code` END,
    NEW.`city_codes` = CASE
        WHEN (NOT (NEW.`work_city` <=> OLD.`work_city`)
              OR NOT (NEW.`work_cities` <=> OLD.`work_cities`))
             AND NEW.`city_codes` <=> OLD.`city_codes`
        THEN NULL ELSE NEW.`city_codes` END;
