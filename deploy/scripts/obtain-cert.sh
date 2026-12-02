#!/usr/bin/env bash
# First-time HTTPS certificate from Let's Encrypt. Run once, after DNS points to this server:
#   deploy/scripts/obtain-cert.sh
# Nginx cannot start without a certificate, so certbot answers the challenge itself on port 80
# ("standalone"). Renewals later go through nginx ("webroot") via the systemd timer.
set -euo pipefail
cd "$(dirname "$0")/.."

[ -f .env ] || scripts/load-env-from-ssm.sh
# .env is generated at runtime from SSM, so shellcheck cannot follow it
set -a
# shellcheck source=/dev/null
. ./.env
set +a

COMPOSE="docker compose -f docker-compose.prod.yml"
$COMPOSE stop nginx 2>/dev/null || true     # free port 80 for certbot

$COMPOSE run --rm --publish 80:80 certbot certonly --standalone \
    -d "$DOMAIN" --email "$CERT_EMAIL" --agree-tos --no-eff-email --non-interactive

echo "Certificate ready for ${DOMAIN}. Now run: deploy/scripts/deploy.sh"
