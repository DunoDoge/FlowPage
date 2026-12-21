#!/usr/bin/env bash
# Installs the Android quality gate as this repository's local git pre-push hook (task 15.7).
#
# The hook only runs the JVM/Debug gate (see scripts/pre-push-gate.sh); device/instrumented suites
# stay local and manual. Re-run this after changing the gate script.
set -euo pipefail

ANDROID_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
REPO_DIR="$(cd "$ANDROID_DIR/.." && pwd)"
HOOKS_DIR="$(git -C "$REPO_DIR" rev-parse --git-path hooks)"
HOOK_FILE="$HOOKS_DIR/pre-push"

mkdir -p "$HOOKS_DIR"
cat > "$HOOK_FILE" <<EOF
#!/usr/bin/env bash
# Installed by android/scripts/install-git-hooks.sh — runs the Android pre-push gate.
set -euo pipefail
"$ANDROID_DIR/scripts/pre-push-gate.sh"
EOF
chmod +x "$HOOK_FILE"
echo "Installed pre-push hook at $HOOK_FILE"