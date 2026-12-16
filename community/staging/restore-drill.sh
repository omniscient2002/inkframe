#!/usr/bin/env bash
set -euo pipefail
umask 077

if [[ $# != 2 ]]; then
    echo "Usage: $0 <snapshot-archive> <synthetic-fixtures.json>" >&2
    exit 2
fi
community_dir=$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)
archive=$(realpath "$1")
fixtures=$(realpath "$2")
archive_name=$(basename "$archive")
checksum_file=$(dirname "$archive")/SHA256SUMS
expected=$(awk -v name="$archive_name" '$2 == name {print $1}' "$checksum_file")
[[ "$expected" =~ ^[a-f0-9]{64}$ ]]
printf '%s  %s\n' "$expected" "$archive" | sha256sum --check

entries=$(tar -tf "$archive")
db_dump=$(grep -Ex 'humhub_db_[0-9]{14}\.sql\.gz' <<< "$entries")
storage_dump=$(grep -Ex 'humhub_storage_backup_[0-9]{14}\.tar\.gz' <<< "$entries")

env_dir=$(mktemp -d "${TMPDIR:-/tmp}/inkframe-community-restore.XXXXXXXX")
project="inkframe-restore-$(basename "$env_dir" | sed 's/.*\.//' | tr '[:upper:]' '[:lower:]')"
port=${INKFRAME_RESTORE_PORT:-18767}
[[ "$port" =~ ^[0-9]+$ && "$port" != 18766 ]]
{
    printf 'INKFRAME_SERVER_NAME=:80\nINKFRAME_STAGE_PORT=%s\n' "$port"
    printf 'INKFRAME_DB_PASSWORD=%s\n' "$(openssl rand -hex 32)"
    printf 'INKFRAME_DB_ROOT_PASSWORD=%s\n' "$(openssl rand -hex 32)"
} > "$env_dir/restore.env"
compose=(docker compose -p "$project" --env-file "$env_dir/restore.env"
    -f "$community_dir/compose.yaml" -f "$community_dir/compose.stage.yaml")
cleanup() {
    "${compose[@]}" down --volumes >&2
    rm -f "$env_dir/restore.env"
    rmdir "$env_dir"
}
trap cleanup EXIT

"${compose[@]}" up -d --wait db >&2
tar -xOf "$archive" "$db_dump" | gzip -dc |
    "${compose[@]}" exec -T db sh -ec 'MYSQL_PWD="$MARIADB_ROOT_PASSWORD" mariadb -uroot "$MARIADB_DATABASE"'
tar -xOf "$archive" "$storage_dump" |
    "${compose[@]}" run --rm --no-deps -T --entrypoint tar humhub -xzpf - -C /

"${compose[@]}" up -d --wait humhub >&2
python3 "$community_dir/staging/check-club-access.py" "$fixtures" "$community_dir/members.stage.secrets.env" \
    --port "$port" --verify-native-directory
