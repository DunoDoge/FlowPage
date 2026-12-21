#!/usr/bin/env bash
# Forbidden-vocabulary check (task 15.5 / 15.7). The Android app docs and CI config must describe
# only the Android stack (Kotlin / Compose / Room / DataStore / OkHttp / Gradle). This script is the
# single place that carries the banned tokens, so the docs themselves stay clean.
set -euo pipefail

ANDROID_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$ANDROID_DIR"

PATTERN='harmonyos|arkts|arkui|hvigor|deveco|\bhap\b|\bability\b|\bark\b|鸿蒙|元服务|harmony ?os'

if grep -rniE "$PATTERN" docs ci --include='*.md' --include='*.yml' --include='*.yaml' 2>/dev/null; then
  echo "FAILED: forbidden non-Android terminology found in docs/ci" >&2
  exit 1
fi
echo "clean: no forbidden terminology in docs/ci"