#!/usr/bin/env bash
# Read-only production preflight for the user-feedback schema.

set -euo pipefail

script_dir="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
repo_root="$(cd "$script_dir/../.." && pwd)"
compose_file="${COMPOSE_FILE:-$repo_root/deploy/docker-compose.java.image.yml}"
env_file="${ENV_FILE:-$repo_root/.env.production}"
mysql_service="${MYSQL_SERVICE:-mysql}"

compose_args=(-f "$compose_file")
if [[ -n "$env_file" ]]; then
  test -f "$env_file" || { echo "Schema preflight env file not found: $env_file" >&2; exit 1; }
  compose_args+=(--env-file "$env_file")
fi

read_scalar() {
  local query="$1"
  docker compose "${compose_args[@]}" exec -T "$mysql_service" \
    sh -c 'exec mysql --batch --skip-column-names -uroot -p"$MYSQL_ROOT_PASSWORD" "$MYSQL_DATABASE" --execute "$1"' \
    _ "$query"
}

require_scalar() {
  local label="$1" expected="$2" query="$3" actual
  actual="$(read_scalar "$query")"
  if [[ "$actual" != "$expected" ]]; then
    echo "Schema preflight failed: $label (expected '$expected', got '$actual')" >&2
    exit 1
  fi
  echo "ok: $label"
}

schema="$(read_scalar 'SELECT DATABASE()')"
test -n "$schema" || { echo "Schema preflight failed: MySQL has no selected database" >&2; exit 1; }
quoted_schema="${schema//\'/\'\'}"

require_scalar "feedback tables" "4" \
  "SELECT COUNT(*) FROM information_schema.tables WHERE table_schema='$quoted_schema' AND table_name IN ('fc_user_feedback','fc_user_feedback_message','fc_user_feedback_attachment','fc_user_feedback_event')"
require_scalar "feedback main required columns" "12" \
  "SELECT COUNT(*) FROM information_schema.columns WHERE table_schema='$quoted_schema' AND table_name='fc_user_feedback' AND column_name IN ('id','user_id','request_id','submitter_role_snapshot','category','title','content','source_portal','status','priority','version','created_at')"
require_scalar "feedback request idempotency key" "user_id,request_id" \
  "SELECT GROUP_CONCAT(column_name ORDER BY seq_in_index) FROM information_schema.statistics WHERE table_schema='$quoted_schema' AND table_name='fc_user_feedback' AND index_name='uk_feedback_user_request'"
require_scalar "feedback user paging index" "user_id,created_at,id" \
  "SELECT GROUP_CONCAT(column_name ORDER BY seq_in_index) FROM information_schema.statistics WHERE table_schema='$quoted_schema' AND table_name='fc_user_feedback' AND index_name='idx_feedback_user_created'"
require_scalar "feedback admin status index" "status,updated_at,id" \
  "SELECT GROUP_CONCAT(column_name ORDER BY seq_in_index) FROM information_schema.statistics WHERE table_schema='$quoted_schema' AND table_name='fc_user_feedback' AND index_name='idx_feedback_status_updated'"
require_scalar "feedback invalid unread counters" "0" \
  "SELECT COUNT(*) FROM fc_user_feedback WHERE user_unread_count < 0 OR admin_unread_count < 0"
require_scalar "feedback attachment required metadata" "8" \
  "SELECT COUNT(*) FROM information_schema.columns WHERE table_schema='$quoted_schema' AND table_name='fc_user_feedback_attachment' AND column_name IN ('id','feedback_id','uploader_user_id','original_name','storage_path','file_size','mime_type','sha256')"

echo "Feedback schema preflight passed for database: $schema"
