# Changelog

## 2.0.78 — Windows · Build 78 (2026-11-27)

Initial complete Windows port of Fader 2.0 Build 78 / Fader Radio 2.1.7 Build 31.

- Three-pane Library with tinted Music/RADIO/Playlists zones, collapsible sections and persisted widths.
- Two-slot crossfade engine, seek, shuffle/repeat, volume/mute, queue/folder/Finder sources and session auto-resume.
- Folder cache, Smart Refresh, verified Full Rescan with reduction confirmation, safe playlist refresh.
- Playlists with backups, reorder, multi-selection, copy/add, missing-file cleanup and playlist-only metadata.
- Global search across folders, queue and playlists with go-to-song.
- Fader Lite file launch and Add/Replace/Cancel queue transfer.
- Full Radio Browser: Home, facets, server-side search, paging, sort, favorites, recents, custom stations.
- Radio logos cascade + persistent cache; progressive ICY and HLS playback with retries; ICY/ID3 metadata.
- Favorites master–detail inspector, station page, Up Next, station editor, separate radio volume, navigation history.
- Light/Dark/System appearance and Windows accent; native menus; drag and drop; single instance; file associations.
- Adaptive center pane: container-query reflow for radio home, station page and lists; no horizontal scrollbar at any center width.
- Window frame/position and last playback source (music source or radio station/list) restore on launch.
- Play from a station row, inspector or Up Next always opens the station page in the center pane.
- Clear Recently Played and Clear Favorites work, with confirmation; custom stations are kept.
- Visible multi-selection circles on music rows (Ctrl/Shift still supported).
- Windows NSIS installer and portable ZIP; 32 automated tests.

## Reference baseline

macOS: Fader 2.0 Build 78 / Fader Radio 2.1.7 Build 31, commit `e37d24b`.

## Roadmap

- Stage 2: iPhone application. Requires an Xcode environment with iOS SDK/simulator, unavailable in the current build environment.
