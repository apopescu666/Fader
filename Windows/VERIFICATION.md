# Fader for Windows 2.0.78 — verification

Date: 2026-11-27
Reference: `../Fadere Mac Radio`, latest commit **`e37d24b`** (Fader 2.0 Build 78 / Fader Radio 2.1.7 Build 31)
Build host: macOS 15 (Apple Silicon), Command Line Tools only, Node 24.22.3, npm 11.19.1
Target: Windows 10/11 x64

## 1. Source analysis

- Inspected the complete latest macOS source tree (72 files, ~17,700 Swift lines), including:
  - `Sources/Audio/Player.swift` — two-slot crossfade, timing, queue/folder/Finder behavior
  - `Sources/Radio/*` — Radio Browser, URL policy, ICY/ID3 metadata, retry, store, logo cascade, stream test
  - `Sources/Services/*` — folder cache, Smart Refresh, Full Rescan, playlists, session, search, import, storage
  - `Sources/UI/*` — Library shell, transport, queue panel, station pages, inspector, editor, Lite, appearance
  - `RADIO-MAC.md`, release notes, README and git history (including the last UI/radio changes)
- Commits after the last screenshots were included (server-side radio search, navigation history, persistent logos, favorites master–detail).
- The existing macOS project and data were not modified. Development ran on isolated profiles (`/tmp/fader-*`).

## 2. Automated tests

```text
$ npm test
ℹ tests 32
ℹ pass 32
ℹ fail 0
```

Coverage:

- HTTPS URL policy, HTTP promotion, redirect downgrade, ICY title parser
- Radio Browser station/facet parsing, de-duplication, display fields, sort
- Directory host failover and 10-minute TTL cache (mocked transport)
- Logo candidate extraction, station identity, laut.fm slug, homepage cascade
- ID3v2.3/v2.4 title/artist/TXXX StreamTitle
- AIFF/AIFC parsing and WAV conversion (16-bit, 8-bit signed, `sowt`, rejected compression)
- Reorder-engine insertion slots, search folding, crossfade predicate
- Settings, playlist backup/reorder/missing-removal, session round-trip, radio persistence
- Folder scan/cache, Smart Refresh new files, incomplete inventory protection, Full Rescan reduction, playlist file parsing, index merge

## 3. Runtime checks

All of the following were exercised on Electron 45.5.0 with isolated profiles:

| Area | Check | Result |
|---|---|---|
| Library | 12-track demo folder scan; metadata/artwork; durations | PASS |
| Library | Folder cache persistence across restart; 12 tracks | PASS |
| Library | Smart Refresh detected a newly added AIFF file (11→12) | PASS |
| Library | Full Rescan reduction: confirmation shown, old cache preserved on cancel, applied on confirm | PASS |
| Library | Remove folder: library entry/cache removed, original files untouched | PASS |
| Audio | MP3/FLAC playback; play/pause; seek (90 s); progress | PASS |
| Audio | AIFF playback through cached WAV transcode (65 s duration) | PASS |
| Audio | Crossfade into next track at 3 s pre-roll; no stop/gap | PASS |
| Audio | Volume slider/mute/unmute persistence | PASS |
| Audio | Shuffle/repeat state and labels | PASS |
| Exclusivity | Radio start pauses music; music start stops radio | PASS |
| Session | Music session restored and auto-played at saved position on launch | PASS |
| Session | Queue/folder source and last route restored | PASS |
| Queue | Add all from folder (12), dedupe, search, selection | PASS |
| Queue | Drag reorder using original-slot engine | PASS |
| Queue | Drag queue track onto playlist (dedupe; 0-added path) | PASS |
| Playlists | Create, add selected queue tracks, open, play, remove selected | PASS |
| Playlists | Refresh missing-file flow with confirmation (1 missing removed) | PASS |
| Playlists | Drag reorder with persisted order | PASS |
| Search | Global search “hell” → 2/12; play result switches to music queue | PASS |
| Search | Search clear restores center/counts | PASS |
| Lite | Launch with one audio file from argv → 1100×190 Lite, queue untouched | PASS |
| Lite | Open Fader → transfer dialog; Cancel keeps Finder playback + queue 11 | PASS |
| Lite | Replace → queue becomes current track, Finder flag cleared, playback continues | PASS |
| Finder | Launch with two files → full window, 2-track temporary Finder list, queue unchanged | PASS |
| Finder | Second-instance file open delivered into running app | PASS |
| Radio | Directory home: 223 countries, 250 genres | PASS |
| Radio | Popular list 36 stations; station rows/hearts/play | PASS |
| Radio | Server search “jazz” (50+); in-list search “smooth” (350 ms); sort by name | PASS |
| Radio | Scroll pagination 50→100 stations, N+ counts | PASS |
| Radio | Inspect favorites → master–detail inspector; Full page; Back history | PASS |
| Radio | Favorite toggle via station page; persisted | PASS |
| Radio | Custom station add/check stream/save/edit; identity preserved; favorites updated | PASS |
| Radio | Custom station delete while playing → station/session cleared, route Home | PASS |
| Radio | Progressive ICY playback + live title/artist (Christmas FM) | PASS |
| Radio | HLS playback + HLS timed metadata (RTL; “La tournée d’RTL”) | PASS |
| Radio | HLS pause/resume | PASS |
| Radio | Next/previous within active list; stop keeps station ready | PASS |
| Radio | Dead station: 3 reconnects, 1/2/4 s backoff, human error displayed | PASS |
| Radio | Station page two-column/stacked, facts, homepage, “More from country” | PASS |
| Radio | Up Next filter/source toggle/paused-music footer/Show music queue | PASS |
| Radio | Logo cache: 357 files before/after reopening Popular, zero new downloads | PASS |
| UI | Read-only Music/Radio switch while radio continues | PASS |
| UI | Light/Dark/System, Windows accent, immediate theme change, persisted dark theme | PASS |
| UI | 1557×970 reference layout; 1200×760 default; 900×600 minimum with compact bar | PASS |
| UI | Sidebar/queue panel toggles; collapse states; resizable panes | PASS |
| Lite | Playback continues across Lite↔full resize | PASS |
| Logs | Final isolated-profile log: zero renderer errors | PASS |

Evidence screenshots are in `docs/screenshots/`. Example prepared profile statistics: 12 local tracks, 12 song index, radio directory 223 countries/250 genres, 36 popular stations, 357 cached station logo files.

## 4. Packaged-app smoke test (no Windows required)

The final `dist/win-unpacked/resources/app.asar` was launched with the local Electron binary (same Electron 45.5.0 version as the Windows package) on a clean profile:

- Renderer loaded from inside the asar through the loopback media server.
- Preload bridge and context isolation worked.
- `music-metadata` ESM loaded from asar; 12 tracks parsed with titles, artists, durations and embedded artwork.
- Audio playback worked (DONTTRUSTME at 0:04, advancing).
- Radio directory loaded: 223 countries / 250 genres, no error.
- HLS station RTL played through hls.js and the rewritten proxy with live metadata; music paused.
- Renderer log contained only the folder scan line; no errors.

This validates packaging, asar file access, renderer asset serving, ESM dependency loading, preload paths, media server, AIFF/media ranges and radio proxy behavior.

## 4.4 Adaptive radio center pane (2026-11-28 follow-up)

The radio center pane was verified at 320 px, 441 px, 605 px, 714 px and 914 px
content widths by resizing the Electron window and the splitter layout:

- `overflow-x: hidden` on the center scroll surfaces and `min-width: 0` on all
  flex/grid children removes the horizontal scrollbar.
- Container queries at 720 px and 540 px reflow the station identity/details,
  facts, station cards, radio cards, facets, transport and volume.
- Radio home, station pages and lists were checked for `scrollWidth` overflow:
  none.
- Window frame `1100 × 800` and source `radio → RTL` were saved, the app was
  closed and relaunched without a size argument; it reopened at `1100 × 800`
  directly on the RTL station page.
- Station route persistence was fixed (`Fader.radio.lastRoute = station` plus
  the last-station payload), so the station page no longer falls back to Home.
- Screenshots: `docs/screenshots/10-radio-responsive-narrow.png` and
  `11-radio-responsive-wide.png`.

## 4.5 Radio playback/clear and multi-selection follow-up

- Pressing Play on a station row, in the inspector, or in Up Next always opens
  that station in the center pane. This was verified by pressing Play on a row
  while the center was a station list: `.station-page` appeared with the station
  name.
- `Clear` in Recently Played and Favorites now calls implemented controller/store
  methods, asks for confirmation, clears the relevant JSON list and immediately
  re-renders the empty list. Verified through the UI modal: favorites `1 → 0`
  (custom/recent untouched), recents `1 → 0` (custom untouched).
- Music rows now have a visible selection circle. Clicking multiple circles
  selected both queue rows, enabled the batch actions and set
  `aria-pressed="true"`; Ctrl/Shift row selection remains supported.
- `npm test`: 32 tests, 32 passing.
- Screenshot: `docs/screenshots/12-multi-select.png` (two queue rows selected, batch actions enabled).

## 5. Windows artifacts

Built with electron-builder 26.18.0 for win32 x64:

| Artifact | Size | SHA-256 |
|---|---:|---|
| `dist/Fader-Setup-2.0.78-Windows.exe` | 120 MB | `7f8226a856193255ad807e2a2b06bd6bc06ea0e14803da6d91aaedf9290b1fdf` |
| `dist/Fader-Portable-2.0.78-Windows.exe` | 108 MB | `0905c5fb1b77d9eb2b19b77fb2dfa4efd16124e1ae94d5b72803dbb09b327e56` |
| `dist/Fader-2.0.78-Windows-x64.zip` | 151 MB | `9863eaa01d88ca0c4e930672dd3f261327ad422c39f3cf692802b7dbe4f32e17` |


Release checksums are in `RELEASE-CHECKSUMS.txt`; binaries are release assets, not committed.

Artifact checks:

```text
dist/win-unpacked/Fader.exe: PE32+ executable (GUI) x86-64, for MS Windows
Fader-Setup-2.0.78-Windows.exe: PE32 executable (GUI) ... Nullsoft Installer self-extracting archive
Installer: NSIS-3 Unicode, contains $PLUGINSDIR/app-64.7z and Uninstall Fader.exe
app.asar: 13 MB; includes src/main, src/renderer, src/shared, src/preload.js, music-metadata
```

Configured integration:

- file associations: mp3, m4a, aac, wav, aif, aiff, flac, ogg, oga, opus, mp4, m3u, m3u8, pls, xspf
- per-user NSIS install, optional install directory, Start-menu/desktop shortcuts
- appId `com.fader.player`; ProductName Fader; x64
- unsigned (no certificate configured), so SmartScreen warnings are expected
- uninstall keeps `%APPDATA%\FaderPlayer`

## 6. Not verified in this environment

- Installing/running the `.exe` on physical Windows 10/11. Wine is not installed and the host is macOS with only Command Line Tools.
- SmartScreen/code-signing behavior for a signed release (this build is unsigned).
- Runtime Explorer file-association registration (configuration is present; installer was not executed).
- Windows-specific codec/device matrix beyond Chromium capabilities (WMA unsupported by Chromium).
- iPhone stage: no Xcode/iOS SDK installed, so no iOS build is produced or claimed.

The Windows release checklist in `docs/PACKAGING.md` should be executed on real Windows before public distribution.

## 7. Reproduce

```sh
npm install
npm test
npm run build:renderer
npm run dist:win
```

On this sandboxed host the successful build command was:

```sh
HOME="$(pwd)/.build-home" npx electron-builder --win nsis zip portable --x64
```

See `docs/PACKAGING.md` for cache and signing details.
