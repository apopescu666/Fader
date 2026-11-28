#!/bin/bash
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
cd "$ROOT"
if command -v xcodegen >/dev/null 2>&1; then
  xcodegen generate --spec project.yml --project .
elif [ -x /tmp/xcodegen/xcodegen/bin/xcodegen ]; then
  /tmp/xcodegen/xcodegen/bin/xcodegen generate --spec project.yml --project .
else
  echo "Install XcodeGen first: brew install xcodegen" >&2
  exit 2
fi
