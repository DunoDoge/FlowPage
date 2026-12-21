#!/usr/bin/env bash
# Full signed-release gate, run manually before producing a release (tasks 15.1–15.4 / 15.6).
#
# Requires real release signing material (owner key or a local gitignored keystore, see
# scripts/create-local-release-keystore.sh). Produces a signed APK + AAB, then runs every release
# compliance verifier: licenses, signing (apksigner), sensitive diagnostics, and no debug artifacts.
#
# Device smoke test (install + offline launch) is done separately on the local baseline device.
set -euo pipefail

ANDROID_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$ANDROID_DIR"

if [[ ! -f keystore.properties && -z "${FLOWPAGE_RELEASE_STORE_FILE:-}" ]]; then
  echo "ERROR: no release signing material. Run scripts/create-local-release-keystore.sh (local)" >&2
  echo "       or inject FLOWPAGE_RELEASE_* secrets in CI." >&2
  exit 1
fi

echo "[android release] Release gate: lint + JVM tests + R8 minified signed APK + AAB"
./gradlew --console=plain \
  :app:lintRelease \
  :app:testReleaseUnitTest \
  :app:assembleRelease \
  :app:bundleRelease

echo "[android release] Compliance verifiers"
./gradlew --console=plain verifyReleaseCompliance

echo "[android release] PASSED — artifacts:"
echo "  app/build/outputs/apk/release/app-release.apk"
echo "  app/build/outputs/bundle/release/app-release.aab"