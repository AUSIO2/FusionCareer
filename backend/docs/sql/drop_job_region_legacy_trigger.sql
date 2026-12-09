-- Run only after every old Java node has been drained from the rolling rollout.
-- The trigger is a temporary compatibility guard, not permanent schema behavior.
DROP TRIGGER IF EXISTS `trg_job_region_code_legacy_update`;
