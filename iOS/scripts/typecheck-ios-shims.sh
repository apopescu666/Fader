#!/bin/bash
# macOS-side type-check of the app's Foundation/AVFoundation layers.
# iOS-only AVAudioSession bodies are stubbed; this is not an iOS build.
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
cd "$ROOT"
export HOME="$ROOT/.swift-home"
export TMPDIR="$ROOT/.tmp"
export CLANG_MODULE_CACHE_PATH="$ROOT/.module-cache"
export SWIFT_MODULE_CACHE_PATH="$ROOT/.module-cache"
mkdir -p .swift-home .tmp .module-cache .swift-out/typecheck

SDK="$(xcrun --sdk macosx --show-sdk-path)"
TARGET="arm64-apple-macosx14.0"

# Build the shared module.
swiftc -sdk "$SDK" -target "$TARGET" -parse-as-library -emit-module \
  -module-name FaderCore Packages/FaderCore/Sources/FaderCore/*.swift \
  -emit-module-path .swift-out/FaderCore.swiftmodule

# Copy the two controllers whose only macOS-incompatible API is AVAudioSession.
cp FaderApp/Player/FaderPlayer.swift .swift-out/typecheck/FaderPlayer.swift
cp FaderApp/Radio/RadioController.swift .swift-out/typecheck/RadioController.swift
python3 - <<'PY'
from pathlib import Path
for name in ["FaderPlayer.swift", "RadioController.swift"]:
    path = Path(".swift-out/typecheck") / name
    text = path.read_text()
    start = text.find("    private func activateAudioSession() {")
    if start != -1:
        end = text.find("\n    }", start)
        if end != -1:
            text = text[:start] + "    private func activateAudioSession() {}" + text[end+6:]
    path.write_text(text)
PY

echo "== type-check: storage, routes, logo service =="
swiftc -typecheck -sdk "$SDK" -target "$TARGET" -I .swift-out \
  FaderApp/Storage/FaderStorage.swift \
  FaderApp/App/AppModels.swift \
  FaderApp/Storage/FolderAccessStore.swift \
  FaderApp/Radio/RadioLogoService.swift

echo "== type-check: player and radio controllers (AVAudioSession stubbed) =="
swiftc -typecheck -sdk "$SDK" -target "$TARGET" -I .swift-out \
  FaderApp/Storage/FaderStorage.swift \
  FaderApp/App/AppModels.swift \
  FaderApp/Radio/RadioLogoService.swift \
  .swift-out/typecheck/FaderPlayer.swift \
  .swift-out/typecheck/RadioController.swift

echo "== type-check: library manager (artwork store stubbed) =="
swiftc -typecheck -sdk "$SDK" -target "$TARGET" -I .swift-out \
  FaderApp/Storage/FaderStorage.swift \
  FaderApp/App/AppModels.swift \
  FaderApp/Storage/FolderAccessStore.swift \
  FaderApp/Library/LibraryManager.swift \
  scripts/typecheck-support/ArtworkStoreStub.swift

echo "TYPE-CHECK OK (macOS shims; iOS-only UI/frameworks not checked)"
