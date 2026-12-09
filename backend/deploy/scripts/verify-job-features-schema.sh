#!/usr/bin/env bash
# Read-only production preflight for the job favorite/tag schema.

set -euo pipefail

script_dir="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
repo_root="$(cd "$script_dir/../.." && pwd)"
compose_file="${COMPOSE_FILE:-$repo_root/deploy/docker-compose.java.image.yml}"
env_file="${ENV_FILE:-$repo_root/.env.production}"
mysql_service="${MYSQL_SERVICE:-mysql}"

compose_args=(-f "$compose_file")
if [[ -n "$env_file" ]]; then
  test -f "$env_file" || {
    echo "Schema preflight env file not found: $env_file" >&2
    exit 1
  }
  compose_args+=(--env-file "$env_file")
fi

read_scalar() {
  local query="$1"
  docker compose "${compose_args[@]}" exec -T "$mysql_service" \
    sh -c 'exec mysql --batch --skip-column-names -uroot -p"$MYSQL_ROOT_PASSWORD" "$MYSQL_DATABASE" --execute "$1"' \
    _ "$query"
}

require_scalar() {
  local label="$1"
  local expected="$2"
  local query="$3"
  local actual
  actual="$(read_scalar "$query")"
  if [[ "$actual" != "$expected" ]]; then
    echo "Schema preflight failed: $label (expected '$expected', got '$actual')" >&2
    exit 1
  fi
  echo "ok: $label"
}

schema="$(read_scalar 'SELECT DATABASE()')"
test -n "$schema" || {
  echo "Schema preflight failed: MySQL has no selected database" >&2
  exit 1
}
quoted_schema="${schema//\'/\'\'}"

require_scalar "fc_job_favorite table" "1" \
  "SELECT COUNT(*) FROM information_schema.tables WHERE table_schema = '$quoted_schema' AND table_name = 'fc_job_favorite'"
require_scalar "fc_job_favorite required columns" "5" \
  "SELECT COUNT(*) FROM information_schema.columns WHERE table_schema = '$quoted_schema' AND table_name = 'fc_job_favorite' AND ((column_name = 'user_id' AND data_type = 'bigint' AND is_nullable = 'NO') OR (column_name = 'job_post_id' AND data_type = 'bigint' AND is_nullable = 'NO') OR (column_name = 'position_name_snapshot' AND data_type = 'varchar' AND character_maximum_length = 128 AND is_nullable = 'NO') OR (column_name = 'company_name_snapshot' AND data_type = 'varchar' AND character_maximum_length = 128 AND is_nullable = 'NO') OR (column_name = 'created_at' AND data_type = 'datetime' AND datetime_precision = 3 AND is_nullable = 'NO'))"
require_scalar "fc_job_favorite primary key" "user_id,job_post_id" \
  "SELECT GROUP_CONCAT(column_name ORDER BY seq_in_index) FROM information_schema.statistics WHERE table_schema = '$quoted_schema' AND table_name = 'fc_job_favorite' AND index_name = 'PRIMARY'"
require_scalar "fc_job_favorite paging index" "user_id,created_at,job_post_id" \
  "SELECT GROUP_CONCAT(column_name ORDER BY seq_in_index) FROM information_schema.statistics WHERE table_schema = '$quoted_schema' AND table_name = 'fc_job_favorite' AND index_name = 'idx_favorite_user_created'"
require_scalar "fc_job_favorite job index" "job_post_id" \
  "SELECT GROUP_CONCAT(column_name ORDER BY seq_in_index) FROM information_schema.statistics WHERE table_schema = '$quoted_schema' AND table_name = 'fc_job_favorite' AND index_name = 'idx_favorite_job'"

require_scalar "fc_job_post.job_tags JSON column" "1" \
  "SELECT COUNT(*) FROM information_schema.columns WHERE table_schema = '$quoted_schema' AND table_name = 'fc_job_post' AND column_name = 'job_tags' AND data_type = 'json' AND is_nullable = 'YES'"
require_scalar "enforced chk_job_tags constraint" "1" \
  "SELECT COUNT(*) FROM information_schema.table_constraints WHERE table_schema = '$quoted_schema' AND table_name = 'fc_job_post' AND constraint_name = 'chk_job_tags' AND constraint_type = 'CHECK' AND enforced = 'YES'"
require_scalar "existing job tag rows are valid" "0" \
  "SELECT COUNT(*) FROM fc_job_post WHERE job_tags IS NOT NULL AND NOT (JSON_TYPE(job_tags) = 'ARRAY' AND JSON_LENGTH(job_tags) = JSON_CONTAINS(job_tags, JSON_QUOTE('BIG_COMPANY')) + JSON_CONTAINS(job_tags, JSON_QUOTE('COLLEGE_REFERRAL')) AND (JSON_LENGTH(job_tags) = 0 OR (JSON_TYPE(JSON_EXTRACT(job_tags, '\$[0]')) = 'STRING' AND (JSON_LENGTH(job_tags) = 1 OR JSON_TYPE(JSON_EXTRACT(job_tags, '\$[1]')) = 'STRING'))))"

require_scalar "fc_job_tag_audit table" "1" \
  "SELECT COUNT(*) FROM information_schema.tables WHERE table_schema = '$quoted_schema' AND table_name = 'fc_job_tag_audit'"
require_scalar "fc_job_tag_audit required columns" "8" \
  "SELECT COUNT(*) FROM information_schema.columns WHERE table_schema = '$quoted_schema' AND table_name = 'fc_job_tag_audit' AND ((column_name = 'id' AND data_type = 'bigint' AND is_nullable = 'NO') OR (column_name = 'job_post_id' AND data_type = 'bigint' AND is_nullable = 'NO') OR (column_name = 'operator_user_id' AND data_type = 'bigint' AND is_nullable = 'NO') OR (column_name = 'before_tags' AND data_type = 'json' AND is_nullable = 'NO') OR (column_name = 'after_tags' AND data_type = 'json' AND is_nullable = 'NO') OR (column_name = 'policy_version' AND data_type = 'varchar' AND character_maximum_length = 64 AND is_nullable = 'NO') OR (column_name = 'evidence' AND data_type = 'varchar' AND character_maximum_length = 512 AND is_nullable = 'NO') OR (column_name = 'created_at' AND data_type = 'datetime' AND datetime_precision = 3 AND is_nullable = 'NO'))"
require_scalar "fc_job_tag_audit primary key" "id" \
  "SELECT GROUP_CONCAT(column_name ORDER BY seq_in_index) FROM information_schema.statistics WHERE table_schema = '$quoted_schema' AND table_name = 'fc_job_tag_audit' AND index_name = 'PRIMARY'"

echo "Job feature schema preflight passed for database: $schema"
