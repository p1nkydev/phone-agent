#!/usr/bin/env bash
# Run once on a trusted computer signed into GitHub CLI. Never commit the key.
set -euo pipefail
umask 077
repo="p1nkydev/phone-agent"
secret="PHONE_AGENT_DEBUG_KEYSTORE_BASE64"
key_dir="${XDG_CONFIG_HOME:-$HOME/.config}/phone-agent"
keystore="$key_dir/debug-signing.p12"
command -v gh >/dev/null
command -v keytool >/dev/null
gh auth status
names="$(gh secret list --repo "$repo" --json name --jq '.[].name')"
if grep -Fxq "$secret" <<< "$names"; then
  echo "Signing secret already exists. Refusing to overwrite it."
  exit 1
fi
mkdir -p "$key_dir"
if [[ ! -e "$keystore" ]]; then
  keytool -genkeypair -storetype PKCS12 -keystore "$keystore" \
    -alias androiddebugkey -storepass android -keypass android \
    -keyalg RSA -keysize 2048 -validity 10000 \
    -dname "CN=Phone Agent Debug,O=Phone Agent,C=UA"
fi
chmod 600 "$keystore"
keytool -list -keystore "$keystore" -storepass android -alias androiddebugkey >/dev/null
base64 < "$keystore" | tr -d '\n' | gh secret set "$secret" --repo "$repo"
printf 'Signing certificate SHA-256: '
keytool -exportcert -keystore "$keystore" -storepass android -alias androiddebugkey | openssl dgst -sha256
echo "Keep a secure backup of $keystore. Do not share it or commit it."
