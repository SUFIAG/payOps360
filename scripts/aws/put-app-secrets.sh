#!/usr/bin/env bash
# Creates or updates the application keys of one environment in AWS Secrets Manager.
#
#   scripts/aws/put-app-secrets.sh <staging|production>
#
# - JWT_SECRET (512-bit), DATA_ENCRYPTION_KEY (256-bit) and AUDIT_HMAC_KEYS (256-bit) are
#   generated here, on your machine, the first time only. Existing values are always kept:
#   replacing the data encryption key would make every stored MFA secret and webhook secret
#   unreadable, and dropping an audit key would make the audit chain unverifiable.
# - Rotate the audit key with ROTATE_AUDIT_KEY=1: a new key goes first (it seals new
#   entries) and the old keys stay in the list (they still verify older entries).
# - Optional values come from the environment when set:
#     ANTHROPIC_API_KEY, SPRING_MAIL_USERNAME, SPRING_MAIL_PASSWORD
# - Rotate the JWT key with ROTATE_JWT=1 (signs everyone out; no data loss).
#
# Requires: aws CLI v2 with credentials for the target account, jq, openssl.
set -euo pipefail

env_name="${1:?usage: $0 <staging|production>}"
[[ "$env_name" == staging || "$env_name" == production ]] || { echo "environment must be staging or production" >&2; exit 2; }
secret_id="payops360-${env_name}/app"

current="{}"
if value=$(aws secretsmanager get-secret-value --secret-id "$secret_id" --query SecretString --output text 2>/dev/null); then
  [[ "$value" == "None" || -z "$value" ]] || current="$value"
fi

keep() { jq -r --arg k "$1" '.[$k] // empty' <<<"$current"; }

jwt=$(keep JWT_SECRET)
if [[ -z "$jwt" || "${ROTATE_JWT:-0}" == 1 ]]; then
  jwt=$(openssl rand -base64 64 | tr -d '\n')
  echo "JWT_SECRET: generated"
fi
dek=$(keep DATA_ENCRYPTION_KEY)
if [[ -z "$dek" ]]; then
  dek=$(openssl rand -base64 32 | tr -d '\n')
  echo "DATA_ENCRYPTION_KEY: generated"
fi
audit=$(keep AUDIT_HMAC_KEYS)
if [[ -z "$audit" || "${ROTATE_AUDIT_KEY:-0}" == 1 ]]; then
  new_audit="a$(date -u +%Y%m%d%H%M):$(openssl rand -base64 32 | tr -d '\n')"
  audit="${new_audit}${audit:+,$audit}"
  echo "AUDIT_HMAC_KEYS: generated key ${new_audit%%:*}"
fi

payload=$(jq -n \
  --arg jwt "$jwt" --arg dek "$dek" --arg audit "$audit" \
  --arg ai "${ANTHROPIC_API_KEY:-$(keep ANTHROPIC_API_KEY)}" \
  --arg mu "${SPRING_MAIL_USERNAME:-$(keep SPRING_MAIL_USERNAME)}" \
  --arg mp "${SPRING_MAIL_PASSWORD:-$(keep SPRING_MAIL_PASSWORD)}" \
  '{JWT_SECRET: $jwt, DATA_ENCRYPTION_KEY: $dek, AUDIT_HMAC_KEYS: $audit, ANTHROPIC_API_KEY: $ai,
    SPRING_MAIL_USERNAME: $mu, SPRING_MAIL_PASSWORD: $mp}')

# Pass the value on stdin-backed file descriptor so it never shows up in the process list.
aws secretsmanager put-secret-value --secret-id "$secret_id" --secret-string file:///dev/stdin <<<"$payload" > /dev/null
echo "Stored $secret_id. Restart the backend service to pick up changes:"
echo "  aws ecs update-service --cluster payops360-${env_name} --service backend --force-new-deployment"
