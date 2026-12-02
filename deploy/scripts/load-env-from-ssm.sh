#!/usr/bin/env bash
# Writes deploy/.env from AWS SSM Parameter Store, path /court-booking/prod/ by default.
#   /court-booking/prod/DB_PASSWORD  ->  DB_PASSWORD='...'
#
# Uses the EC2 instance's IAM role: there are no AWS keys on the server or in the repository.
# SecureString parameters (passwords, JWT secret) are decrypted on the fly.
# The resulting .env is readable by its owner only (chmod 600) and is git-ignored.
set -euo pipefail
cd "$(dirname "$0")/.."

PREFIX="${SSM_PREFIX:-/court-booking/prod/}"

# Region of this instance, from the instance metadata service (IMDSv2: token first)
TOKEN=$(curl -fsS -X PUT http://169.254.169.254/latest/api/token \
    -H "X-aws-ec2-metadata-token-ttl-seconds: 60")
REGION=$(curl -fsS -H "X-aws-ec2-metadata-token: $TOKEN" \
    http://169.254.169.254/latest/meta-data/placement/region)

umask 077
TMP=$(mktemp .env.XXXXXX)
trap 'rm -f "$TMP"' EXIT

aws ssm get-parameters-by-path --path "$PREFIX" --with-decryption --region "$REGION" \
    --query 'Parameters[*].[Name,Value]' --output text |
while IFS=$'\t' read -r name value; do
    if [[ "$value" == *"'"* ]]; then
        echo "Parameter ${name} contains a single quote ('), which .env cannot hold safely" >&2
        exit 1
    fi
    # Single quotes: Docker Compose takes the value literally (a '$' in a password stays a '$')
    printf "%s='%s'\n" "${name#"$PREFIX"}" "$value"
done > "$TMP"

for required in DB_URL DB_USERNAME DB_PASSWORD JWT_SECRET ADMIN_EMAIL ADMIN_PASSWORD S3_BUCKET DOMAIN CERT_EMAIL; do
    grep -q "^${required}=" "$TMP" || { echo "Missing SSM parameter ${PREFIX}${required}" >&2; exit 1; }
done

echo "AWS_REGION='${REGION}'" >> "$TMP"
mv "$TMP" .env
trap - EXIT
echo "Wrote $(grep -c = .env) settings to deploy/.env from ${PREFIX} (${REGION})"
