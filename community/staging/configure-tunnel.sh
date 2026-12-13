#!/usr/bin/env bash
set -euo pipefail

container=inkframe-community-stage-humhub-1
proxy=$(docker inspect -f '{{range .NetworkSettings.Networks}}{{.Gateway}}{{end}}' "$container")
if [[ ! "$proxy" =~ ^[0-9]+\.[0-9]+\.[0-9]+\.[0-9]+$ ]]; then
    echo "Expected one IPv4 gateway for the staging-only container." >&2
    exit 1
fi

docker exec -i "$container" sh -c '
    install -m 0644 -o www-data -g www-data /dev/null /data/config/inkframe-tunnel.php
    cat > /data/config/inkframe-tunnel.php
    if [ "$(readlink /data/config/web.php || true)" != "inkframe-tunnel.php" ]; then
        cp -p /data/config/web.php /data/config/web.php.pre-inkframe-tunnel
        ln -sfn inkframe-tunnel.php /data/config/web.php
    fi
' <<PHP
<?php
// Cloudflare forwards HTTPS to a loopback-only Docker port through this gateway.
\$include = require __DIR__ . '/web.php.pre-inkframe-tunnel';
\$include['components']['request']['trustedHosts']['$proxy'] = ['X-Forwarded-Proto'];
if ((\$_SERVER['REMOTE_ADDR'] ?? '') === '$proxy'
    && (\$_SERVER['HTTP_X_FORWARDED_PROTO'] ?? '') === 'https') {
    \$include['components']['session']['cookieParams']['secure'] = true;
    \$include['components']['request']['securePort'] = 443;
}
return \$include;
PHP
