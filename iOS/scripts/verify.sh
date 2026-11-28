#!/bin/bash
# Checks that do not require Xcode. Exits non-zero on a real failure.
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
cd "$ROOT"
export HOME="$ROOT/.swift-home"
export TMPDIR="$ROOT/.tmp"
export CLANG_MODULE_CACHE_PATH="$ROOT/.module-cache"
export SWIFT_MODULE_CACHE_PATH="$ROOT/.module-cache"
mkdir -p .swift-home .tmp .module-cache .swift-out

SDK="$(xcrun --sdk macosx --show-sdk-path)"
echo "== Swift =="
swift --version | head -2

echo "== FaderCore harness =="
swiftc -sdk "$SDK" -target arm64-apple-macosx14.0 -parse-as-library -O \
  -o .swift-out/fader-core-verify \
  Packages/FaderCore/Sources/FaderCore/*.swift \
  scripts/CoreVerification/main.swift
./.swift-out/fader-core-verify

echo "== Swift syntax: app =="
find FaderApp -name '*.swift' -print0 | xargs -0 swiftc -parse
echo "  parsed $(find FaderApp -name '*.swift' | wc -l | tr -d ' ') app files"

echo "== Cross-platform type-check =="
./scripts/typecheck-ios-shims.sh
./scripts/typecheck-appstate-shims.sh

echo "== Property lists =="
plutil -lint FaderApp/Resources/Info.plist
plutil -lint FaderApp/Resources/PrivacyInfo.xcprivacy

echo "== Asset catalog JSON =="
python3 - <<'PY'
import json, pathlib
for path in pathlib.Path('FaderApp/Resources/Assets.xcassets').rglob('Contents.json'):
    json.loads(path.read_text())
    print('  ok', path)
PY

echo "== Xcode project =="
if [ -d Fader.xcodeproj ]; then
  echo "  Fader.xcodeproj present"
else
  echo "  MISSING: run xcodegen generate" >&2
  exit 1
fi
if command -v xcodegen >/dev/null 2>&1; then
  xcodegen generate --spec project.yml --project . >/dev/null
  echo "  regenerated with $(xcodegen --version)"
elif [ -x /tmp/xcodegen/xcodegen/bin/xcodegen ]; then
  /tmp/xcodegen/xcodegen/bin/xcodegen generate --spec project.yml --project . >/dev/null
  echo "  regenerated with /tmp/xcodegen"
else
  echo "  xcodegen not installed; existing project kept"
fi

echo "== iOS toolchain =="
if xcodebuild -version >/dev/null 2>&1; then
  echo "  $(xcodebuild -version | head -1)"
  echo "  Xcode is available. Run ./scripts/build.sh to build the app."
else
  echo "  SKIPPED iOS build: xcodebuild needs full Xcode (active: $(xcode-select -p))"
  echo "  Source checks above are complete; device/simulator verification is pending."
fi

echo "VERIFY OK (source checks complete; run scripts/build.sh for an iOS build)"
