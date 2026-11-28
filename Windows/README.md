# Fader for Windows

**Version 2.0.78 · Build 78** — a complete Windows port of the latest **Fader 2.0 (macOS)** and **Fader Radio 2.1.7** implementation (source commit `e37d24b`).

Fader is a local music player and live-radio application with the same three-pane Library, unified Music/Radio transport, Fader Lite, crossfade engine, smart folder refresh, playlists, global search and full Radio Browser directory as the macOS original.

The center pane is fully adaptive: resizing the window or either splitter reflows the radio home, station page and lists without a horizontal scrollbar. The last window frame and last playback source (music folder/playlist/queue or radio station/list) are restored on launch.

![Fader Library](docs/screenshots/01-music-library.png)

| Radio station — narrow center | Radio station — wide center |
|---|---|
| ![Responsive radio narrow](docs/screenshots/10-radio-responsive-narrow.png) | ![Responsive radio wide](docs/screenshots/11-radio-responsive-wide.png) |

![Multi-select with visible check circles](docs/screenshots/12-multi-select.png)

## Install

Two equivalent Windows x64 packages are produced:

| File | Purpose |
|---|---|
| `Fader-Setup-2.0.78-Windows.exe` | Per-user NSIS installer. Registers `.mp3`, `.m4a`, `.aac`, `.wav`, `.aif(f)`, `.flac`, `.ogg`, `.oga`, `.opus`, `.mp4`, `.m3u`, `.m3u8`, `.pls` and `.xspf`; creates Start-menu and optional desktop shortcuts. |
| `Fader-2.0.78-Windows-x64.zip` | Portable build. Unpack anywhere and run `Fader.exe`. |

The built `.exe`/ZIP files are **release assets, not committed to Git**. Attach
them to a GitHub Release and include `RELEASE-CHECKSUMS.txt` alongside them.

The app is **not code-signed**. Windows SmartScreen may show a warning on first launch; choose *More info → Run anyway* only if you trust the source. The installer is per-user and does not require administrator rights.

Windows 10/11 x64 is required. No external runtime is needed.

## What is included

### Music library

- MP3, M4A, AAC, WAV, FLAC, AIFF (converted automatically to a seekable WAV), OGG/Opus and MP4 playback.
- Embedded tags and artwork; 256 px cover thumbnails.
- Recursive music folders, background import (2 readers), persistent folder caches, Smart Refresh and verified Full Rescan.
- Full Rescan never silently removes music: a reduction requires confirmation and keeps the old cache until accepted.
- Current Queue with deduplication, drag reordering, search, multi-selection, clear/remove and “add to playlist”.
- Playlists with create/rename/delete, search, playback, copy, drag reorder, add current/selected songs, remove selected, and refresh that detects missing files without ever deleting originals.
- Global search across folders, queue, folder playback, and playlist-only entries, with 200 visible results, result count and “go to song”.
- Playlists and caches have safe backups (`Playlists.previous.json`) and atomic writes.

### Playback

- Two-media-element engine with gain-based **crossfade**, 1 s fade-in, fade-out at the end, exact 30 ms timer and pre-roll timing ported from `Sources/Audio/Player.swift`.
- Shuffle, repeat off/all/one, previous-restarts-after-3 s, seek/scrub, mute, graduated volume and tick-mark volume slider.
- Queue playback, folder playback and temporary **Opened from Finder** playback are separate sources, with “Go to Playing”.
- Session persistence includes queue, folder source, index, position, shuffle, repeat, artwork hashes and track identity.
- On reopen the last source (Music or Radio) auto-resumes; missing sources fall back once to the other source without loops.
- Music and radio are mutually exclusive: starting one pauses/stops the other.

### Fader Lite

- Single audio file opened from Explorer, with no full window open, starts Fader Lite.
- The Lite window keeps playing while it expands to Fader.
- Add tracks/Open Fader uses one confirmation for the whole batch: **Add to Current Queue**, **Replace Queue**, or **Cancel**.
- Finder playback continues while the dialog is open; cancel leaves the saved queue untouched.
- Multiple files opened from Explorer stay a temporary Finder list and never modify Current Queue.

### Radio

- Radio Browser (`radio-browser.info`) with HTTPS-only policy, descriptive User-Agent, host failover, 20 s timeouts, 250 ms throttling and a 10-minute cache.
- Popular stations, countries, genres, full facet lists and server-side name search with 350 ms debounce, pagination/scroll loading and N+ counts.
- Favorites, Recently Played (max 50), custom stations (add/edit/delete), HTTPS-only stream URLs and “Check Stream”.
- Logo cascade: validated favicon → laut.fm API → homepage/favicon-host/stream-origin icons (`apple-touch-icon`, `rel=icon`, `og:image`, `twitter:image`) → same-name/country directory duplicate → general Fader Radio crest.
- Logos are persisted per station signature and never downloaded on later visits; cache is bounded.
- Progressive streams are proxied through a local loopback server that strips ICY metadata, parses `StreamTitle`, enforces HTTPS, follows redirects, applies backpressure and supports pause/resume/stop.
- HLS streams play through hls.js against a same-origin playlist/segment proxy, with ID3/`TXXX StreamTitle` metadata.
- Three reconnect attempts with 1/2/4 s backoff, 30 s stability reset, 20 s connect timeout and human-readable errors.
- Full station page (two-column/stacked responsive), favorites master–detail inspector, Up Next station list, Live badge, buffer state, separate persisted radio volume, station menu, homepage, copy URL and custom-station editor.
- Playing any station always brings its page into the center pane. Recently Played and Favorites can be cleared safely (with confirmation); custom stations are kept.
- Music rows expose selection circles for multi-select batch actions, in addition to Ctrl/Shift selection.
- Radio navigation remembers its last page (home/list/facets/station) and Back steps through history.
- The source switch is presentation-only, exactly like macOS: audio continues in the background until the user starts the other source. Starting a source switches the bar automatically.

### Desktop integration

- Native Windows menus (File/Playback/View/Help), keyboard shortcuts, file dialogs, Explorer file associations, single-instance file opening.
- Window geometry, sidebar/queue widths, section collapse state, theme and accent preferences persist.
- Light/Dark/System appearance and Windows accent color, matching the macOS Appearance settings.
- Drag and drop between folders, queue and playlists; internal multi-track drags; external files/folders/playlists.
- Paste/drop protections, duplicate prevention and no mutation of original audio files.

## Screenshots

| | |
|---|---|
| ![Radio home](docs/screenshots/02-radio-home.png) | ![Radio station](docs/screenshots/03-radio-station.png) |
| ![Favorites inspector](docs/screenshots/04-favorites-inspector.png) | ![Global search](docs/screenshots/05-global-search.png) |
| ![Playlist](docs/screenshots/09-playlist.png) | ![Dark appearance](docs/screenshots/06-dark-appearance.png) |
| ![Fader Lite](docs/screenshots/07-fader-lite.png) | ![Station page](docs/screenshots/08-station-page.png) |

Screenshots were captured from the Electron build during verification on the build host. On Windows the window uses the native title bar/menu and Segoe UI typography; the content, spacing, colors and icons are the same.

## Data location

Fader for Windows keeps all data in:

```
%APPDATA%\FaderPlayer\
  Settings.json
  PlaybackSession.json
  Playlists.json
  Playlists.previous.json
  FolderCache\<sha256(folder)>.json
  Artwork\<sha256(image)>
  Transcoded\<aiff-cache>.wav
  Radio\Favorites.json
  Radio\CustomStations.json
  Radio\RecentlyPlayed.json
  Radio\Session.json
  Radio\Artwork\<sha256(station signature)>
  Logs\fader.log
```

Music files are never copied, moved, edited or deleted. Uninstalling the app does not remove this data. Tests/previews can use `--data-dir=<path>` or `FADER_DATA_DIR` so production data is untouched. On macOS/Linux development runs the default profile is `FaderWindows`, deliberately separate from a macOS Fader installation.

## Build from source

Requirements: Node.js 20+ and npm. Electron 45 is downloaded by npm.

```sh
npm install
npm test
npm run dist:win
```

`npm run dist:win` runs the renderer build and electron-builder. Outputs:

```
dist/Fader-Setup-2.0.78-Windows.exe
dist/Fader-2.0.78-Windows-x64.zip
dist/win-unpacked/
```

A **portable** executable can be built with `npm run dist:win:portable`.

For an unsigned local build on macOS/Linux, electron-builder may need a local `HOME` with writable caches; see [docs/PACKAGING.md](docs/PACKAGING.md).

## Tests

```sh
npm test
```

The suite covers the HTTPS radio policy, ICY parser, station/facet parsing, logo cascade helpers, ID3 frames, AIFF→WAV conversion, reorder engine, crossfade timing, settings/playlist/session/radio stores, library scanning, cache backup, Smart Refresh, Full Rescan confirmation and radio directory failover/cache behavior.

Verification evidence (including the packaged `app.asar` smoke test and artifact checksums) is in [VERIFICATION.md](VERIFICATION.md). Feature-by-feature parity is tracked in [docs/FEATURE-PARITY.md](docs/FEATURE-PARITY.md).

## Architecture

```
src/main/      Electron main process: storage, library, media server, radio, menus, window
src/preload.js context-isolated IPC bridge
src/renderer/  HTML/CSS/JS Library, player engine, radio controller and views
src/shared/    pure radio/player/ID3 core shared by main, renderer and tests
tests/         node:test suites
docs/          parity, packaging and verification documentation
```

See [DEVELOPMENT.md](DEVELOPMENT.md) for the full design.

## Known adaptations

- The desktop shell is Electron/Chromium. The UI, algorithms and interaction behavior are ported from the SwiftUI/AppKit original; the audio pipeline uses Chromium media elements plus Web Audio gain ramps instead of `AVAudioPlayer`.
- AIFF/AIFC is transcoded once to a cached WAV because Chromium does not decode AIFF. Uncompressed 8/16/24/32-bit, `sowt` and float AIFC are supported.
- HLS uses hls.js and a same-origin loopback proxy; progressive radio uses a loopback stream proxy with ICY stripping. Both refuse HTTP and insecure redirects.
- WMA files are listed like in the macOS extension set, but Chromium has no WMA decoder; unsupported files report a friendly playback error.
- Radio Browser click reporting, recording/downloads and radio seeking remain intentionally absent, as in the macOS/Android editions.
- The installer is unsigned. SmartScreen warnings are expected until a code-signing certificate is configured.

## iPhone (Stage 2)

Stage 2 is a separate iOS application. This workspace currently contains the completed Windows target; the iOS target requires an Xcode installation with the iOS SDK and simulator, which is not available in the current command-line-only build environment. No unverified iOS binary is shipped. The shared pure logic and feature-parity map in this repository are intended as the reference for that stage.

## Credits and license

Fader © 2026 Andrei Serban. MIT License — see [LICENSE](LICENSE).
Reference: Fader 2.0 Build 78 / Fader Radio 2.1.7 Build 31, macOS commit `e37d24b`.
Third-party: Electron (MIT), Chromium (BSD-style), hls.js (Apache-2.0), music-metadata (MIT). See [ASSET-PROVENANCE.md](ASSET-PROVENANCE.md).
