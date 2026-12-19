#!/usr/bin/env bash
set -euo pipefail

# Generates a single permanent Android Release Keystore for the entire Log Suite
# (VoltLog, WiCellLog, VektorLog, FlightLog, VitalLog, MacroLog, LedgerLog, SonicLog, OrbitLog, GridLog, LatviaLog, LogHub)
# and prints the 4 GitHub Secrets values.
#
# KEEP THE GENERATED .jks FILE SAFE AND NEVER COMMIT IT TO GIT!

OUT_FILE="${1:-$HOME/logsuite-release.jks}"
ALIAS="${KEY_ALIAS:-logsuite}"
STORE_PW="${STORE_PASSWORD:-}"
KEY_PW="${KEY_PASSWORD:-}"

if [ -e "$OUT_FILE" ]; then
  echo "Error: $OUT_FILE already exists. Refusing to overwrite." >&2
  exit 1
fi

if [ -z "$STORE_PW" ]; then
  read -r -s -p "Enter new Keystore password (min 8 chars): " STORE_PW
  echo
fi
if [ -z "$KEY_PW" ]; then
  KEY_PW="$STORE_PW"
fi

if command -v keytool >/dev/null 2>&1; then
  keytool -genkeypair -v \
    -keystore "$OUT_FILE" \
    -storetype PKCS12 \
    -alias "$ALIAS" \
    -keyalg RSA \
    -keysize 4096 \
    -validity 10000 \
    -storepass "$STORE_PW" \
    -keypass "$KEY_PW" \
    -dname "CN=Viktors LogSuite, O=LogSuite, C=LV"
elif command -v docker >/dev/null 2>&1; then
  OUT_DIR="$(cd "$(dirname "$OUT_FILE")" && pwd)"
  OUT_BASE="$(basename "$OUT_FILE")"
  docker run --rm -v "${OUT_DIR}:/out" ghcr.io/cirruslabs/android-sdk:36 \
    keytool -genkeypair -v \
    -keystore "/out/${OUT_BASE}" \
    -storetype PKCS12 \
    -alias "$ALIAS" \
    -keyalg RSA \
    -keysize 4096 \
    -validity 10000 \
    -storepass "$STORE_PW" \
    -keypass "$KEY_PW" \
    -dname "CN=Viktors LogSuite, O=LogSuite, C=LV"
else
  echo "Error: neither 'keytool' nor 'docker' is installed." >&2
  exit 1
fi

chmod 600 "$OUT_FILE"
B64="$(base64 -w 0 "$OUT_FILE")"

cat <<EOF

Keystore created at: ${OUT_FILE}
Back up this file in a password manager / encrypted backup!

Add these 4 GitHub Actions Secrets to ALL 12 repos
(VoltLog, WiCellLog, VektorLog, FlightLog, VitalLog, MacroLog, LedgerLog, SonicLog, OrbitLog, GridLog, LatviaLog, LogHub):
  - RELEASE_KEYSTORE_BASE64 = (base64 output below)
  - RELEASE_STORE_PASSWORD  = <your store password>
  - RELEASE_KEY_ALIAS       = ${ALIAS}
  - RELEASE_KEY_PASSWORD    = <your key password>

Or run with GitHub CLI (gh):
  for repo in VoltLog WiCellLog VektorLog FlightLog VitalLog MacroLog LedgerLog SonicLog OrbitLog GridLog LatviaLog LogHub; do
    gh secret set RELEASE_KEYSTORE_BASE64 -R viktors1982/\$repo --body "<BASE64>"
    gh secret set RELEASE_STORE_PASSWORD  -R viktors1982/\$repo --body "<PASSWORD>"
    gh secret set RELEASE_KEY_ALIAS       -R viktors1982/\$repo --body "${ALIAS}"
    gh secret set RELEASE_KEY_PASSWORD    -R viktors1982/\$repo --body "<PASSWORD>"
  done

--- BEGIN RELEASE_KEYSTORE_BASE64 ---
${B64}
--- END RELEASE_KEYSTORE_BASE64 ---
EOF
