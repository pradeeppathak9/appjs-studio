#!/usr/bin/env bash
# Creates Studio's Google Cloud Storage bucket and the key it signs in with (docs/STORAGE.md).
# Run it in Cloud Shell (https://shell.cloud.google.com), signed in as an owner of the project:
#
#   PROJECT=<project id> ORIGIN=https://<RESTYLE_DOMAIN> bash setup_gcs.sh
#
# Optional: BUCKET (default <project id>-studio), REGION (default asia-south1, Mumbai).
# Safe to repeat: it reuses the bucket and the service account. It makes a key only when there is none.
set -euo pipefail

: "${PROJECT:?set PROJECT to the Google Cloud project id}"
: "${ORIGIN:?set ORIGIN to the address of the Restyle web app, e.g. https://restyle.example.com}"
BUCKET=${BUCKET:-$PROJECT-studio}
REGION=${REGION:-asia-south1}
ACCOUNT=studio-storage@$PROJECT.iam.gserviceaccount.com

export CLOUDSDK_CORE_PROJECT=$PROJECT CLOUDSDK_CORE_DISABLE_PROMPTS=1
tmp=$(mktemp -d)
trap 'rm -rf "$tmp"' EXIT

gcloud services enable storage.googleapis.com iam.googleapis.com

# Private: no per-file ACLs, and public access can't be turned on by mistake.
if ! gcloud storage buckets describe "gs://$BUCKET" >/dev/null 2>&1; then
  gcloud storage buckets create "gs://$BUCKET" --location="$REGION" --default-storage-class=standard \
    --uniform-bucket-level-access --public-access-prevention --soft-delete-duration=7d
fi

# restyle-web follows the API's redirect to the bucket and sends these headers along.
cat >"$tmp/cors.json" <<EOF
[{"origin": ["$ORIGIN"], "method": ["GET", "HEAD"], "maxAgeSeconds": 3600,
  "responseHeader": ["x-app-key", "x-device-id", "accept", "authorization", "content-type"]}]
EOF
# Users' photos go after 30 days. Never add assets/ or uploads/ here.
cat >"$tmp/lifecycle.json" <<'EOF'
{"rule": [
  {"action": {"type": "Delete"}, "condition": {"age": 30, "matchesPrefix": ["inputs/"]}},
  {"action": {"type": "AbortIncompleteMultipartUpload"}, "condition": {"age": 1}}
]}
EOF
gcloud storage buckets update "gs://$BUCKET" --cors-file="$tmp/cors.json" --lifecycle-file="$tmp/lifecycle.json"

# A service account that can read and write files in this bucket and nothing else.
if ! gcloud iam service-accounts describe "$ACCOUNT" >/dev/null 2>&1; then
  gcloud iam service-accounts create studio-storage --display-name="AppJs Studio storage"
fi
for attempt in 1 2 3 4 5 6; do # a new account takes a few seconds to be usable
  gcloud storage buckets add-iam-policy-binding "gs://$BUCKET" \
    --member="serviceAccount:$ACCOUNT" --role=roles/storage.objectUser >/dev/null && break
  [ "$attempt" = 6 ] && exit 1
  sleep 5
done

if [ -n "$(gcloud storage hmac list --service-account="$ACCOUNT" --filter="state=ACTIVE" --format='value(accessId)')" ]; then
  echo "$ACCOUNT already has a key; its secret can't be shown again."
  echo "Lost it? Deactivate and delete that key (Cloud Storage > Settings > Interoperability), then run this again."
  exit 0
fi
read -r key_id key_secret < <(gcloud storage hmac create "$ACCOUNT" \
  --format='value[separator=" "](metadata.accessId,secret)')
if [ -z "${key_secret:-}" ]; then
  echo "The key was made but could not be read. Delete it (Interoperability settings) and run this again." >&2
  exit 1
fi

cat <<EOF

Done. Add these lines to studio/deploy/.env on the server. The secret is shown only this once.

S3_BUCKET=$BUCKET
S3_ENDPOINT_URL=https://storage.googleapis.com
S3_REGION=auto
S3_ACCESS_KEY_ID=$key_id
S3_SECRET_ACCESS_KEY=$key_secret
EOF
