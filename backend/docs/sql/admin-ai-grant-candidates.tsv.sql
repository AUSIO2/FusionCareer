-- Private DBA bootstrap manifest, AFTER V20261022.2. No column names or profiles.
-- mysql --batch --raw --skip-column-names < this-file > grant-candidates.tsv
SELECT CAST(u.id AS CHAR), u.role, u.status, IFNULL(g.version,0)
FROM fc_user u LEFT JOIN fc_admin_permission_grant g ON g.user_id=u.id
WHERE u.status=1 AND u.role IN (1,2)
ORDER BY u.id;
