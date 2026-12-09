-- 可在执行本文件前设置 @report_start / @report_end，时间使用北京时间、左闭右开。
-- 示例：SET @report_start='2026-12-01 00:00:00'; SET @report_end='2027-01-01 00:00:00';
SET SESSION time_zone='+08:00';
SET SESSION MAX_EXECUTION_TIME=15000;
START TRANSACTION WITH CONSISTENT SNAPSHOT, READ ONLY;
SET @start=COALESCE(@report_start,'2026-11-24 00:00:00');
SET @end=COALESCE(@report_end,NOW(3));

-- 学生端普通账号，按事件发生时的身份快照筛选；不受后续角色修改影响。
SELECT
    @start AS start_inclusive,
    @end AS end_exclusive,
    COALESCE(SUM(event_type='VISIT'),0) AS visit_count,
    COUNT(DISTINCT CASE WHEN event_type='VISIT' THEN user_id END) AS visitor_count,
    COALESCE(SUM(event_type='LOGIN' AND source='SSO'),0) AS login_count,
    COUNT(DISTINCT CASE WHEN event_type='LOGIN' AND source='SSO' THEN user_id END) AS login_user_count
FROM fc_user_activity_log
WHERE user_role=0 AND has_school_identity=1
  AND created_at>=@start AND created_at<@end;

-- 以 @start 为第1天；不把每天去重人数相加。
SELECT
    DATE_ADD(@start,INTERVAL 15 DAY) AS first_15_days_end_exclusive,
    DATE_ADD(@start,INTERVAL 30 DAY) AS first_30_days_end_exclusive,
    COUNT(DISTINCT CASE WHEN created_at<DATE_ADD(@start,INTERVAL 15 DAY) THEN user_id END)
        AS login_users_first_15_days,
    COUNT(DISTINCT CASE WHEN created_at<DATE_ADD(@start,INTERVAL 30 DAY) THEN user_id END)
        AS login_users_first_30_days
FROM fc_user_activity_log
WHERE user_role=0 AND has_school_identity=1 AND event_type='LOGIN' AND source='SSO'
  AND created_at>=@start AND created_at<@end;

SELECT DATE(created_at) AS day,
    COALESCE(SUM(event_type='VISIT'),0) AS visit_count,
    COUNT(DISTINCT CASE WHEN event_type='VISIT' THEN user_id END) AS visitor_count,
    COALESCE(SUM(event_type='LOGIN' AND source='SSO'),0) AS login_count,
    COUNT(DISTINCT CASE WHEN event_type='LOGIN' AND source='SSO' THEN user_id END) AS login_user_count
FROM fc_user_activity_log
WHERE user_role=0 AND has_school_identity=1
  AND created_at>=@start AND created_at<@end
GROUP BY DATE(created_at)
ORDER BY day;
COMMIT;
