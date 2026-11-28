# Fader for iPhone 2.0.78 — verification

Date: 2026-11-27
Reference: `../Fadere Mac Radio`, commit **`e37d24b`**
(Fader 2.0 Build 78 / Fader Radio 2.1.7 Build 31)
Target: iPhone, iOS 17+; verified on iOS 27.2 simulator

## 1. Environment

- macOS host with **Xcode 27.2 (27B52)**.
- **iPhoneOS 27.2 SDK** at
  `/Applications/Xcode.app/Contents/Developer/Platforms/iPhoneOS.platform/Developer/SDKs/iPhoneOS27.2.sdk`.
- Simulator runtime **iOS 27.2 (24B8117)**.
- Simulated device: **iPhone 17 Pro**, UDID
  `26FFBCAD-D8D7-4AAB-9DEF-CE643EF0FE80`.
- Deployment target: **iOS 17.0**.
- XcodeGen 2.49.

The agent workspace is sandboxed, so the successful verification builds used:

```sh
export HOME="$PWD/.xcode-home" CFFIXED_USER_HOME="$PWD/.xcode-home"
export TMPDIR="/tmp/fader-xcode-tmp"
xcodebuild ... -derivedDataPath /tmp/fader-derived \
  OTHER_SWIFT_FLAGS='$(inherited) -disable-sandbox'
```

`-disable-sandbox` is only needed because the agent sandbox blocks the Swift
macro plugin server's nested sandbox; normal Xcode builds do not need it.

## 2. Project architecture

Xcode 27.2 did not resolve the local `FaderCore` Swift package product in this
project (`Missing package product 'FaderCore'`). To keep the app buildable and
deterministic, the project now compiles the same sources as an embedded
**`FaderCore.framework`** target:

- `Fader` application depends on and embeds `FaderCore.framework`.
- `FaderTests` and `FaderUITests` depend on `Fader`.
- `Packages/FaderCore` remains a Swift package for isolated XCTest runs and CI.

This is a project-integration change only; FaderCore source files are unchanged.

## 3. Builds — all succeeded

Commands used (simulator; device is identical with
`-destination 'generic/platform=iOS'`):

```sh
xcodebuild -project Fader.xcodeproj -scheme Fader \
  -configuration Debug|Release \
  -sdk iphonesimulator \
  -destination 'generic/platform=iOS Simulator' \
  -derivedDataPath /tmp/fader-derived \
  CODE_SIGNING_ALLOWED=NO \
  OTHER_SWIFT_FLAGS='$(inherited) -disable-sandbox' \
  build
```

Results:

| Configuration / destination | Result |
|---|---|
| Debug · iOS Simulator (arm64 + x86_64) | **BUILD SUCCEEDED** |
| Debug · generic iOS arm64 | **BUILD SUCCEEDED** |
| Release · iOS Simulator (arm64 + x86_64) | **BUILD SUCCEEDED** |
| Release · generic iOS arm64 | **BUILD SUCCEEDED** |
| build-for-testing · iOS Simulator | **TEST BUILD SUCCEEDED** |

Only warnings were `appintentsmetadataprocessor` (“no AppIntents.framework
dependency found”), which is expected for this app.

Built bundle checks:

```text
CFBundleIdentifier      com.fader.player.ios
CFBundleShortVersionString 2.0.78
CFBundleVersion         78
MinimumOSVersion        17.0
UIDeviceFamily          1 (iPhone)
UIBackgroundModes       audio
Frameworks              FaderCore.framework
PrivacyInfo.xcprivacy   present
Assets.car              present
```

The Release simulator binary is a universal arm64/x86_64 Mach-O; the Release
device binary is arm64. The app icon, accent color, document types, scene
manifest and privacy manifest are present in the bundle.

## 4. Tests

### 4.1 FaderCore XCTest — 11/11

```text
$ swift test --package-path Packages/FaderCore --scratch-path /tmp/fader-core-tests
...
Executed 11 tests, with 0 failures (0 unexpected) in 0.017 seconds
```

Included: URL policy, station/facet parsing, ICY title parsing, ID3 tags,
reorder/search, playlist/session stores, radio store, client failover/cache,
WebDAV XML parsing, remote Track Codable, HTTPS base URL normalization and
system-folder filtering.

### 4.2 App unit tests — 4/4

```text
Test Suite 'AppTests' passed
Executed 4 tests, with 0 failures
```

`testBuildIdentity`, `testAppearanceModes`, `testPlaylistResolutionShape`,
`testStoragePathsAreSeparate`.

### 4.3 UI tests — 2/2

```text
Test Case '-[FaderUITests.FaderUITests testLaunchAndPrimaryTabs]' passed (22.8s)
Test Case '-[FaderUITests.FaderUITests testRadioDirectoryLoads]' passed (16.5s)
Executed 2 tests, with 0 failures
```

The UI tests verify:

- App launches; Library, Radio, Search, Playing tab buttons exist and navigate.
- Library content and Now Playing placeholder render.
- Settings sheet opens and closes.
- Radio **Popular Stations** loads from Radio Browser (35 stations, real logos).
- A station starts and reports **LIVE**.
- The **RTL HLS** station starts and reports **LIVE**.

## 5. Runtime in the simulator

The Release simulator app was installed with `simctl` and launched by bundle id:

```sh
xcrun simctl install <udid> Fader.app
xcrun simctl launch <udid> com.fader.player.ios
```

It launches to Library, with all tabs and the native iOS 26/27 floating tab bar.
A generated 3-second WAV was opened via:

```sh
xcrun simctl openurl <udid> "file://<app-container>/Documents/Fader%20Test%20Tone.wav"
```

The app showed **Now Playing → Fader Test Tone**, artist “Unknown”, duration
0:03, source “Opened from Files”, with the AVAudioPlayer transport, seek,
volume and crossfade controls. This validates the document-open path, metadata
fallback, `AVAudioPlayer` playback and the Now Playing screen.

Runtime logs for the Fader process contained no app faults. The only error-level
messages were simulator framework diagnostics (`CoreAnimation` handler and
XCTest/SwiftUI accessibility type notes), not app exceptions.

### Screenshots (actual simulator captures)

`docs/screenshots/`:

- `iphone-01-library.png`
- `iphone-02-radio.png`
- `iphone-03-now-playing.png`
- `iphone-04-search.png`
- `iphone-05-settings.png`
- `iphone-06-radio-directory.png` — 35 popular stations with logos
- `iphone-07-radio-live.png` — ICY station playing, LIVE mini player
- `iphone-08-radio-hls.png` — RTL HLS playing, LIVE mini player
- `iphone-09-local-file.png` — local WAV open in Now Playing

## 6. Not verified / limitations

- **Physical iPhone install is not verified.** `security find-identity
  -v -p codesigning` reports **0 valid identities** and `devicectl` shows only
  simulators. There is no signed `.ipa`; a Development Team and a connected
  device are required to install on hardware.
- Folder picking with security-scoped bookmarks, playlist editing, queue
  reordering, crossfade between tracks, background audio, lock-screen metadata,
  interruptions and AirPlay were implemented and type-checked, but not all were
  exercised end-to-end in the simulator.
- Radio directory/HLS tests depend on external network availability.
- OGG/WMA/Opus remain unsupported by AVFoundation.
- The UI may differ slightly on other iPhone sizes; only iPhone 17 Pro (402×874
  pt) was visually verified.
- The repository CI workflow (`.github/workflows/ios.yml`) has not been run on
  a remote GitHub runner in this session; its commands mirror the local build
  and tests.

## 7. Reproduce

```sh
cd "Fader iPhone"
xcodegen generate
xcodebuild -project Fader.xcodeproj -scheme Fader -configuration Debug \
  -sdk iphonesimulator -destination 'generic/platform=iOS Simulator' \
  -derivedDataPath /tmp/fader-derived build
swift test --package-path Packages/FaderCore
xcodebuild -project Fader.xcodeproj -scheme Fader \
  -destination 'platform=iOS Simulator,name=iPhone 17 Pro' test
```

On a normal Mac with Xcode, omit `-disable-sandbox` and the cache redirects.

## 8. Status

**Stage 2 is built, launched and functionally exercised on the iOS simulator.**
The shared core and app/UI test suites pass. Physical-device signing and a full
device QA pass are the remaining external steps.

The source archive and unsigned device app are release/verification artifacts and are not committed to this source repository
(the archive cannot contain its own hash).
