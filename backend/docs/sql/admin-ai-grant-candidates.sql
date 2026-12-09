-- Read-only manifest for the release grant helper; run AFTER V20261022.2.
-- mysql --batch --raw --skip-column-names < this-file > grant-candidates.jsonl
-- No names, student numbers, credentials or other user profile data are exported.
-- Existing grants are included for review and are NEVER overwritten by the helper.
SELECT JSON_OBJECT(
  'userId', CAST(u.id AS CHAR),
  'role', CASE u.role WHEN 2 THEN 'SUPERADMIN' ELSE 'ADMIN' END,
  'status', 'NORMAL',
  'existingGrantVersion', IFNULL(CAST(g.version AS CHAR), '0'),
  'existingGrantEnabled', IFNULL(g.enabled, 0),
  'existingGrantValidUntil', g.valid_until,
  'existingScope', IF(g.user_id IS NULL, NULL, JSON_EXTRACT(g.grant_json, '$.scope'))
)
FROM fc_user u LEFT JOIN fc_admin_permission_grant g ON g.user_id=u.id
WHERE u.status=1 AND u.role IN (1,2)
ORDER BY u.id;
