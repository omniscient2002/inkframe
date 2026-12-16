#!/usr/bin/env bash
set -euo pipefail
umask 077

community_dir=$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)
snapshot=$(mktemp -d "${TMPDIR:-/tmp}/inkframe-community-snapshot.XXXXXXXX")
export INKFRAME_BACKUP_DIR=$snapshot
compose=(docker compose -p inkframe-community-stage --env-file "$community_dir/stage.secrets.env"
    -f "$community_dir/compose.yaml" -f "$community_dir/compose.stage.yaml" -f "$community_dir/compose.backup.yaml")

if [[ -z "$("${compose[@]}" ps --status running -q humhub)" ]]; then
    echo "Staging HumHub must be running before taking this snapshot." >&2
    exit 1
fi
restart_humhub() {
    "${compose[@]}" start humhub >&2
}
trap restart_humhub EXIT
"${compose[@]}" stop humhub >&2
"${compose[@]}" run --rm --no-deps backup >&2
restart_humhub
trap - EXIT

archives=("$snapshot"/humhub_backup_*.tar)
if [[ ${#archives[@]} != 1 || ! -s "${archives[0]}" ]]; then
    echo "Expected one complete backup archive in $snapshot." >&2
    exit 1
fi
# The upstream job runs as root. Copy within the private directory to take ownership.
install -m 600 "${archives[0]}" "$snapshot/.archive"
mv -f "$snapshot/.archive" "${archives[0]}"
(
    cd "$snapshot"
    sha256sum "$(basename "${archives[0]}")" > SHA256SUMS
)
printf '%s\n' "${archives[0]}"
