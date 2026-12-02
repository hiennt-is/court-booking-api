#!/usr/bin/env bash
# Deploys one image version on EC2:  deploy/scripts/deploy.sh [image-tag]   (default: latest)
# Called by GitHub Actions through SSM Run Command (with tag sha-<commit>), or by hand.
#   1. refresh deploy/.env from SSM Parameter Store
#   2. pull the image and (re)start app + nginx
#   3. wait until /actuator/health is UP, otherwise print the logs and fail
set -euo pipefail
cd "$(dirname "$0")/.."

export IMAGE_TAG="${1:-latest}"
COMPOSE="docker compose -f docker-compose.prod.yml"

scripts/load-env-from-ssm.sh
# .env is generated at runtime from SSM, so shellcheck cannot follow it
set -a
# shellcheck source=/dev/null
. ./.env
set +a

if ! $COMPOSE run --rm --entrypoint sh certbot -c "test -f /etc/letsencrypt/live/${DOMAIN}/fullchain.pem"; then
    echo "No HTTPS certificate for ${DOMAIN} yet. Run deploy/scripts/obtain-cert.sh first." >&2
    exit 1
fi

echo "==> Deploying ghcr.io/hiennt-is/court-booking-api:${IMAGE_TAG}"
$COMPOSE pull app
$COMPOSE up -d --remove-orphans

echo "==> Waiting for the app to report UP (Flyway migrations run on startup)"
for _ in $(seq 1 36); do
    if $COMPOSE exec -T nginx wget -qO- http://app:8080/actuator/health 2>/dev/null | grep -q '"UP"'; then
        echo "==> ${IMAGE_TAG} is UP"
        docker image prune -f > /dev/null    # remove old image versions to save disk
        exit 0
    fi
    sleep 5
done

echo "==> The app did not become healthy within 3 minutes" >&2
$COMPOSE logs --tail=150 app >&2
exit 1
