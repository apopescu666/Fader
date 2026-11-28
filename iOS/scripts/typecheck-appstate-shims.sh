#!/bin/bash
# Type-check AppState + LibraryManager + controllers with iOS-only platform
# pieces stubbed. This is NOT an iOS build; it catches Swift-level errors on
# the logic that can be compiled on the build Mac.
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
cd "$ROOT"
export HOME="$ROOT/.swift-home"
export TMPDIR="$ROOT/.tmp"
export CLANG_MODULE_CACHE_PATH="$ROOT/.module-cache"
export SWIFT_MODULE_CACHE_PATH="$ROOT/.module-cache"
mkdir -p .swift-home .tmp .module-cache .swift-out/appstate-check

SDK="$(xcrun --sdk macosx --show-sdk-path)"
TARGET="arm64-apple-macosx14.0"
OUT=".swift-out/appstate-check"

swiftc -sdk "$SDK" -target "$TARGET" -parse-as-library -emit-module \
  -module-name FaderCore Packages/FaderCore/Sources/FaderCore/*.swift \
  -emit-module-path .swift-out/FaderCore.swiftmodule

cp FaderApp/App/AppState.swift "$OUT/AppState.swift"
cp FaderApp/Player/FaderPlayer.swift "$OUT/FaderPlayer.swift"
cp FaderApp/Radio/RadioController.swift "$OUT/RadioController.swift"
cp FaderApp/Storage/FaderStorage.swift "$OUT/FaderStorage.swift"
cp FaderApp/App/AppModels.swift "$OUT/AppModels.swift"
cp FaderApp/Storage/FavoritesStore.swift "$OUT/FavoritesStore.swift"
cp FaderApp/Storage/FolderAccessStore.swift "$OUT/FolderAccessStore.swift"
cp FaderApp/Library/LibraryManager.swift "$OUT/LibraryManager.swift"
cp FaderApp/Radio/RadioLogoService.swift "$OUT/RadioLogoService.swift"
cp scripts/typecheck-support/ArtworkStoreStub.swift "$OUT/"
cp scripts/typecheck-support/RemoteLibraryStub.swift "$OUT/"
cp scripts/typecheck-support/PlatformStubs.swift "$OUT/"

python3 - <<'PY'
from pathlib import Path
out = Path('.swift-out/appstate-check')

def patch_audio_session(name: str) -> None:
    path = out / name
    text = path.read_text()
    start = text.find("    private func activateAudioSession() {")
    if start != -1:
        end = text.find("\n    }", start)
        if end != -1:
            text = text[:start] + "    private func activateAudioSession() {}" + text[end+6:]
    path.write_text(text)

path = out / 'AppState.swift'
text = path.read_text()
text = text.replace('import MediaPlayer\n', '').replace('import UIKit\n', '')
# Remove AVAudioSession-dependent implementations, keep their call sites valid.
for start_sig, end_sig in [
    ('    private func configureAudioSession() {', '    private func configureRemoteCommands() {'),
    ('    private func configureInterruptions() {', '    private func handleInterruption(_ note: Notification) {'),
]:
    start = text.find(start_sig)
    end = text.find(end_sig, start)
    if start != -1 and end != -1:
        text = text[:start] + text[end:]
text = text.replace(
    '    private func configureRemoteCommands() {',
    '    private func configureAudioSession() {}\n\n'
    '    private func configureInterruptions() {}\n\n'
    '    private func configureRemoteCommands() {',
    1,
)
start = text.find('    private func handleInterruption(_ note: Notification) {')
if start != -1:
    end = text.rfind('\n}')
    if end != -1:
        text = text[:start] + '\n' + text[end:]
text = text.replace('        UIApplication.shared.beginReceivingRemoteControlEvents()\n', '')
path.write_text(text)

patch_audio_session('FaderPlayer.swift')
patch_audio_session('RadioController.swift')
PY

echo "== type-check: AppState + app logic (iOS stubs) =="
swiftc -typecheck -sdk "$SDK" -target "$TARGET" -I .swift-out \
  "$OUT"/AppState.swift "$OUT"/FaderPlayer.swift "$OUT"/RadioController.swift \
  "$OUT"/FaderStorage.swift "$OUT"/AppModels.swift "$OUT"/FavoritesStore.swift "$OUT"/FolderAccessStore.swift \
  "$OUT"/LibraryManager.swift "$OUT"/RadioLogoService.swift \
  "$OUT"/ArtworkStoreStub.swift "$OUT"/RemoteLibraryStub.swift "$OUT"/PlatformStubs.swift

echo "APP LOGIC TYPE-CHECK OK (macOS stubs; iOS frameworks not checked)"
