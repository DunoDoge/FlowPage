#!/usr/bin/env bash
# Generates a LOCAL-ONLY release keystore + gitignored keystore.properties for running the
# release signing gate on this machine (decision B-03).
#
# IMPORTANT: The keystore (*.jks) and keystore.properties are gitignored and MUST NEVER be
# committed. The official release key is owned and stored by the project Owner; this local key
# only exists so `verifyReleaseSigning` / `assembleRelease` can run in CI-less local gates.
#
# Usage:
#   ./scripts/create-local-release-keystore.sh
#   KEYTOOL=/path/to/keytool ./scripts/create-local-release-keystore.sh
#
# Secrets are never echoed. To inject in CI instead, set:
#   FLOWPAGE_RELEASE_STORE_FILE / FLOWPAGE_RELEASE_STORE_PASSWORD /
#   FLOWPAGE_RELEASE_KEY_ALIAS  / FLOWPAGE_RELEASE_KEY_PASSWORD   (as CI secrets)
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
PROJECT_DIR="$(cd "$SCRIPT_DIR/.." && pwd)"
KEYSTORE_FILE="$PROJECT_DIR/release-keystore.jks"
PROPS_FILE="$PROJECT_DIR/keystore.properties"
ALIAS="flowpage-release"

# Locate keytool: explicit env > Android Studio JBR > PATH.
if [[ -n "${KEYTOOL:-}" ]]; then
  KEYTOOL_BIN="$KEYTOOL"
elif [[ -x "/c/Program Files/Android/Android Studio/jbr/bin/keytool.exe" ]]; then
  KEYTOOL_BIN="/c/Program Files/Android/Android Studio/jbr/bin/keytool.exe"
elif command -v keytool >/dev/null 2>&1; then
  KEYTOOL_BIN="$(command -v keytool)"
else
  echo "ERROR: keytool not found. Set KEYTOOL=/path/to/keytool." >&2
  exit 1
fi

if [[ -f "$KEYSTORE_FILE" ]]; then
  echo "Keystore already exists at $KEYSTORE_FILE — leaving it untouched."
else
  STORE_PASS="$(head -c 24 /dev/urandom | base64 | tr -dc 'A-Za-z0-9' | head -c 24)"
  KEY_PASS="$STORE_PASS"
  "$KEYTOOL_BIN" -genkeypair -v \
    -keystore "$KEYSTORE_FILE" \
    -alias "$ALIAS" \
    -keyalg RSA -keysize 2048 -validity 10000 \
    -storepass "$STORE_PASS" -keypass "$KEY_PASS" \
    -dname "CN=FlowPage Local Release, OU=FlowPage, O=Dunodoge, L=Local, ST=Local, C=CN" \
    >/dev/null

  # keystore.properties is gitignored; it holds the local password for Gradle to read.
  cat > "$PROPS_FILE" <<EOF
# LOCAL-ONLY signing material — DO NOT COMMIT (gitignored).
storeFile=release-keystore.jks
storePassword=$STORE_PASS
keyAlias=$ALIAS
keyPassword=$KEY_PASS
EOF
  echo "Generated $KEYSTORE_FILE and $PROPS_FILE (local only, gitignored)."
fi

echo "Done. In CI, inject FLOWPAGE_RELEASE_* env secrets instead of these local files."