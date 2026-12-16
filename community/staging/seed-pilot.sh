#!/usr/bin/env bash
set -euo pipefail
staging=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)
container=inkframe-community-stage-humhub-1
docker cp "$staging/seed-pilot-clubs.php" "$container:/tmp/inkframe-seed-pilot-clubs.php"
trap 'docker exec "$container" rm -f /tmp/inkframe-seed-pilot-clubs.php' EXIT
docker exec -i --user www-data -e INKFRAME_SEED_PILOT=1 "$container" php < "$staging/seed-clubs.php"
