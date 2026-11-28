#!/bin/bash
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
cd "$ROOT"

if ! xcodebuild -version >/dev/null 2>&1; then
  cat >&2 <<'MSG'
Fader iPhone needs full Xcode 16+ with the iOS 17+ SDK.
Install Xcode from the App Store, then:
  sudo xcode-select -s /Applications/Xcode.app/Contents/Developer
MSG
  exit 2
fi

if command -v xcodegen >/dev/null 2>&1; then
  xcodegen generate --spec project.yml --project .
elif [ -x /tmp/xcodegen/xcodegen/bin/xcodegen ]; then
  /tmp/xcodegen/xcodegen/bin/xcodegen generate --spec project.yml --project .
fi

# FADER_DERIVED_DATA and FADER_SWIFT_FLAGS are useful in restricted build
# environments; normal Xcode builds do not need them.
DERIVED="${FADER_DERIVED_DATA:-$ROOT/.build}"
SWIFT_FLAGS="${FADER_SWIFT_FLAGS:-}"
MODE="${1:-device}"

if [ "$MODE" = "simulator" ]; then
  xcodebuild -project Fader.xcodeproj -scheme Fader -configuration Debug \
    -sdk iphonesimulator -destination 'generic/platform=iOS Simulator' \
    -derivedDataPath "$DERIVED" \
    CODE_SIGNING_ALLOWED=NO \
    OTHER_SWIFT_FLAGS="\$(inherited) $SWIFT_FLAGS" \
    build
  echo "Built for simulator in $DERIVED."
else
  xcodebuild -project Fader.xcodeproj -scheme Fader -configuration Debug \
    -destination 'generic/platform=iOS' \
    -derivedDataPath "$DERIVED" \
    CODE_SIGNING_ALLOWED=NO \
    OTHER_SWIFT_FLAGS="\$(inherited) $SWIFT_FLAGS" \
    build
  echo "Unsigned device build in $DERIVED. Set a signing team in Xcode to install."
fi
