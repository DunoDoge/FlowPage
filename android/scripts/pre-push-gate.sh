#!/usr/bin/env bash
# Local pre-push gate for the Android app (task 15.7 / design D26).
#
# Runs the fast, JVM-only quality gate that every PR must pass before it is pushed:
#   Debug build + JVM unit tests + lint + dependency-license gate + diagnostics-safety gate.
#
# Device / instrumented suites (androidTest, connectedDebugAndroidTest) are intentionally NOT run
# here — they stay on the local baseline device (emulator / phone) and never go to remote CI.
#
# The heavier signed-release gate lives in `scripts/verify-release-gate.sh` and is run manually
# before a release, not on every push.
set -euo pipefail

ANDROID_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$ANDROID_DIR"

echo "[android pre-push] Debug gate + license + diagnostics safety"
./gradlew --console=plain \
  :app:assembleDebug \
  :app:testDebugUnitTest \
  :app:lintDebug \
  :app:verifyDependencyLicenses \
  :app:verifyNoSensitiveDiagnostics

echo "[android pre-push] PASSED"