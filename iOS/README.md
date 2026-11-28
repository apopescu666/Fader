# Fader for iPhone — Stage 2

Native SwiftUI iPhone companion to **Fader 2.0.78 / Build 78**, built from the
latest macOS source at commit **`e37d24b`** (Fader 2.0 Build 78 / Fader Radio
2.1.7 Build 31).

> **Build status:** verified with **Xcode 27.2** and the **iOS 27.2 SDK**.
> Debug and Release builds succeed for both the iOS Simulator (arm64 + x86_64)
> and generic iOS arm64. The app launches on an iPhone 17 Pro simulator
> (iOS 27.2), 4 app unit tests and 2 UI tests pass, and the shared core's
> 11 XCTest cases pass. WebDAV NAS browsing/streaming, metadata, covers,
> duration, multi-select and large folders are verified against a local HTTPS
> WebDAV fixture. See [VERIFICATION.md](VERIFICATION.md).

## What is included

- **FaderCore** — pure, testable models, Radio Browser client, HTTPS policy,
  ICY/ID3 metadata, ID3/FLAC artwork readers, radio stores, playlist/session
  stores, reorder engine, search, playlist-file parser. The Xcode project
  builds these sources as an embedded `FaderCore.framework` target; the same
  sources remain a Swift package for isolated XCTest runs.
- **Fader** iOS 17 SwiftUI app — library, folder scanning and caches, local
  files, queue, playlists, global search, full Now Playing, Fader Radio,
  favorites/custom/recent, station pages, Up Next, settings and appearance.
- **Generated `Fader.xcodeproj`** (XcodeGen 2.49) with app, framework, unit-test
  and UI-test targets, asset catalog, privacy manifest and background audio.
- **Tests** — FaderCore XCTest suite, app unit tests, and XCUITest navigation +
  radio-directory tests.
- Scripts for verification, project generation and device/simulator builds.

## Requirements

- macOS with **Xcode 16 or newer** (iOS 17+ SDK). Verified with Xcode 27.2 and
  the iOS 27.2 SDK; deployment target remains iOS 17.0.
- An iPhone running iOS 17+ for device installs, with a Development Team.
- XcodeGen — only needed if you change `project.yml`:

```sh
brew install xcodegen
xcodegen generate
open Fader.xcodeproj
```

- In Xcode select the **Fader** target → Signing & Capabilities → choose your
  Team. Bundle identifier: `com.fader.player.ios`.

## Build and run

```sh
./scripts/build.sh                 # unsigned device build
./scripts/build.sh simulator       # generic simulator build
```

Or open `Fader.xcodeproj`, select an iPhone and press Run.

In the restricted agent environment used for verification, Xcode needed its
macro sandbox disabled and derived data outside the workspace:

```sh
FADER_DERIVED_DATA=/tmp/fader-derived \
FADER_SWIFT_FLAGS=-disable-sandbox \
./scripts/build.sh simulator
```

Normal Xcode builds do not need those overrides.

`./scripts/verify.sh` performs source checks without building: FaderCore
harness, Swift parsing, macOS-shim type-checks, plist/privacy validation and
project regeneration. The `scripts/typecheck-*.sh` scripts show the two
type-check layers.

## Verified runtime

Build and simulator evidence is documented in [VERIFICATION.md](VERIFICATION.md).

| Library | Radio | Now Playing |
|---|---|---|
| ![Library](docs/screenshots/iphone-01-library.png) | ![Radio](docs/screenshots/iphone-02-radio.png) | ![Now Playing](docs/screenshots/iphone-03-now-playing.png) |

| Popular stations | Radio live (ICY) | Radio live (HLS) |
|---|---|---|
| ![Directory](docs/screenshots/iphone-06-radio-directory.png) | ![Radio live](docs/screenshots/iphone-07-radio-live.png) | ![HLS](docs/screenshots/iphone-08-radio-hls.png) |

| Local file opened from Files | Settings |
|---|---|
| ![Local file](docs/screenshots/iphone-09-local-file.png) | ![Settings](docs/screenshots/iphone-05-settings.png) |

| NAS WebDAV browser | NAS playback |
|---|---|
| ![NAS browser](docs/screenshots/iphone-10-nas-browser.png) | ![NAS playback](docs/screenshots/iphone-11-nas-playing.png) |

| NAS covers + duration | Multi-select |
|---|---|
| ![NAS metadata](docs/screenshots/iphone-12-nas-metadata.png) | ![NAS selection](docs/screenshots/iphone-13-nas-selection.png) |

| Mini player: previous, progress, target | Large folder (1,500 songs) |
|---|---|
| ![Mini player](docs/screenshots/iphone-15-mini-player.png) | ![Large folder](docs/screenshots/iphone-14-nas-large-folder.png) |

On the simulator:

- app installed and launched by bundle id;
- tabs Library / Radio / Search / Playing and Settings open;
- Radio Browser **Popular** loaded 35 stations with logos;
- ICY station **Christmas FM / Radio Armisa** started and reported **LIVE**;
- HLS station **RTL** started and reported **LIVE**;
- a generated WAV opened through `simctl openurl` appeared in Now Playing as
  **“Fader Test Tone”**, duration 3 s, source **Opened from Files**;
- no app faults in the simulator log (only CoreAnimation/XCTest diagnostics).

## NAS setup (WebDAV)

1. Enable WebDAV over HTTPS on the NAS. Synology: install **WebDAV Server** and
   use the HTTPS port (often `5006`); Nextcloud: use the user's DAV URL
   (`https://host/remote.php/dav/files/USER/Music/`).
2. In Fader: **Library → NAS · WebDAV**, enter the HTTPS URL, username and
   password, then **Connect to NAS**.
3. Browse folders and play. NAS tracks can be queued or added to playlists.

For access outside the home network, use a trusted HTTPS reverse proxy or a
private tunnel/VPN (for example Tailscale or Cloudflare Tunnel). Do not expose
WebDAV over plain HTTP; Fader rejects it. A self-signed certificate must be
trusted by iOS before the share can connect.

## Architecture

```text
Fader iPhone/
├── FaderApp/
│   ├── App/          FaderApp, AppState, routes, now-playing/remote wiring
│   ├── Player/       two-AVAudioPlayer crossfade engine
│   ├── Radio/        AVPlayer radio controller, logo cascade, stream probe
│   ├── Library/      security-scoped scanning, metadata, caches, rescans
│   ├── Storage/      folder/file bookmarks, artwork cache, paths/defaults
│   ├── UI/           SwiftUI shell, library, radio, player, search, settings
│   └── Resources/    Info.plist, privacy manifest, asset catalog
├── Packages/FaderCore/   same sources as the embedded framework target, plus WebDAV
│   ├── Sources/      portable FaderCore code
│   └── Tests/        XCTest suite (8 passing)
├── Tests/FaderAppTests/
├── Tests/FaderUITests/
├── scripts/          verify.sh, build.sh, generate.sh, typecheck-*.sh
├── Fader.xcodeproj   generated by XcodeGen
└── project.yml
```

The iPhone app never modifies music files. Data lives in
`Application Support/FaderPlayer` inside the app sandbox. No account, no
analytics, no tracking. Radio directory data is provided by
[Radio Browser](https://www.radio-browser.info).

## Feature summary

- Music folders from Files with security-scoped bookmarks; recursive indexing,
  AVFoundation metadata and embedded artwork, artwork cache, per-folder cache.
- Smart Refresh (new/updated files only) and Full Rescan with cache-reduction
  confirmation; no audio is deleted.
- MP3/M4A/AAC/WAV/AIFF/FLAC/MP4 and other AVFoundation formats. OGG, WMA and
  Opus are not decodable by iOS AVFoundation, so the iPhone scanner does not
  index them (the macOS/Windows builds retain their wider lists).
- Dual-player crossfade (0–10 s), fade-in, seek, shuffle, repeat, app volume,
  queue/folder/opened-file sources, state restored on launch.
- Queue with search, reorder, remove, clear, add-to-playlist.
- Playlists with create/rename/delete, add/remove/reorder, missing-file review,
  folder/queue/playlist playback and backup file.
- **WebDAV NAS**: add an HTTPS share with username/password and browse folders.
  Covers, title/artist/album and duration are read lazily for visible rows;
  folder covers are supported. All songs in a folder are listed; details for
  visible rows load lazily and cached details appear instantly. System folders
  such as `#recycle`, `@eaDir` and hidden folders are hidden.
- **Persistent NAS media cache**: cover keys, durations, tags and folder covers
  are stored in `RemoteMediaCache.json`; reopening a folder or restarting Fader
  reuses them instead of downloading/probing again (the Android cache model).
- **Multi-select**: in a NAS folder tap **Edit**, select songs, then use the
  bottom bar to queue, favorite or add to a playlist.
- **Favorites** for local and NAS songs, accessible from Library and the full
  player. NAS tracks stream with seek from anywhere and can be queued or added
  to playlists.
- **Player parity**: full player has back-to-list, favorite and “target”
  (source) buttons; **target opens the folder/playlist/queue that contains the
  playing track and scrolls to it**. The mini player has previous, play/pause,
  next, target, progress bar and elapsed/total time.
- Credentials use Keychain with a protected app-sandbox fallback. NAS playback
  uses AVPlayer; crossfade applies to local files only.
- Global search across folders, queue and playlists.
- Fader Radio: Home, 223 countries/250 genres, popular, server search with
  pagination and sort, favorites, recently played, custom stations with stream
  tester and editor, persistent logos.
- ICY and HLS streams with timed metadata, 20 s connect timeout, three retries
  with 1/2/4 s backoff, HTTPS-only policy, separate radio volume.
- Station pages with facts, homepage, more-from-country, Up Next, transport,
  full transport controls, AirPlay route picker.
- Background audio, lock-screen metadata, remote commands, interruption and
  route-change handling.
- Light/Dark/System appearance, iPhone-native typography, Fader blue accent.

## iPhone adaptation (what changes from macOS)

| macOS | iPhone |
|---|---|
| Sidebar + library + queue panel | **Tabs**: Library, Radio, Search, Playing; queue/folders/playlists are pushed screens |
| Bottom transport bar | **Now Playing tab** plus a compact **mini player** above the tab bar |
| Music/Radio source toggle | Same segmented **Music / Radio** control inside Now Playing |
| Finder “Open With” / Fader Lite | Files document picker and **Open in Fader**; opened files play in a temporary source, queue untouched |
| Folder URLs | **Security-scoped folder bookmarks** from the Files picker |
| Folder watcher/manual refresh | Smart Refresh / Full Rescan (iOS has no folder watcher) |
| AppKit cover/artwork | UIKit/ImageIO artwork cache |
| Mac radio proxy | Native AVPlayer for HTTPS ICY and HLS, with timed metadata |
| UserDefaults + file stores | Same JSON stores in Application Support |

Technical restrictions are documented in [docs/IPHONE-PARITY.md](docs/IPHONE-PARITY.md).

## Continuous integration

`.github/workflows/ios.yml` runs the FaderCore tests, generates the project,
builds for the iOS Simulator and runs the app/UI tests on a GitHub macOS runner
with Xcode. It has not been run from a remote repository in this session.

## Known limitations

- **No signed device build.** This Mac has no code-signing identity and no
  physical iPhone connected; `security find-identity` reports 0 identities.
  The simulator build/run is verified, but installing on a real iPhone needs
  your Development Team in Xcode. No signed `.ipa` is provided.
- Folder picking/security-scoped bookmarks, playlists, crossfade, background
  audio, lock-screen controls and interruptions are implemented and
  type-checked, but were not all exercised end-to-end on the simulator.
- Fader Lite’s separate small macOS window has no iOS equivalent; opening a file
  from Files plays it in the full app in a temporary source.
- iOS cannot scan arbitrary paths outside a security-scoped grant. Import a
  folder from Files for persistent access; imported files are bookmarked
  individually.
- OGG/WMA/Opus are not supported by AVFoundation.
- Crossfade while the app is backgrounded depends on iOS scheduling; normal
  sequential playback continues via AVAudioPlayer.
- App Store distribution requires a signing team, provisioning profile and
  privacy review.
- **NAS is WebDAV/HTTPS only** (matching Android's Add WebDAV screen). SMB/SFTP
  are not implemented in this build.
- Remote NAS metadata/artwork is read from embedded tags and folder covers.
  All songs are listed immediately; details are fetched lazily and cached.
- NAS playback uses AVPlayer streaming; crossfade is disabled for remote tracks.
- The NAS certificate must be valid and trusted by iOS. For access from the
  internet use HTTPS through a reverse proxy or VPN/tunnel; never plain HTTP.

## Releases

This repository contains **source only**. No signed IPA or unsigned device
archive is committed. Build a signed app with your Xcode Development Team, then
archive/export it for installation (or attach a build to a GitHub Release if you
have distribution signing configured).

## Reference

Fader 2.0 Build 78 / Fader Radio 2.1.7 Build 31, macOS commit `e37d24b`.
No file in the macOS project was changed by this work.
