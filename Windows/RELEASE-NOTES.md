# Fader for Windows 2.0.78

This is the first complete Windows edition of Fader, matching the latest Fader 2.0 Mac / Fader Radio 2.1.7 feature set.

## Highlights

- Adaptive center pane with no horizontal scrollbar; radio content reflows cleanly as the window or splitters resize.
- Play always opens the selected station in the center pane; Clear works for Recently Played and Favorites.
- Visible selection circles for multi-select batch actions.
- Last window frame/position and playback source restore on launch.
- Music library with folders, playlists, album art, global search, Smart Refresh and Full Rescan.
- Crossfade playback, seek, shuffle/repeat, session restore and automatic last-source resume.
- Fader Lite for opening a song from Explorer, with Add/Replace/Cancel queue transfer.
- Full Radio Browser discovery, favorites, recently played, custom stations, logos, ICY/HLS playback and live metadata.
- Favorites master–detail inspector, Up Next, station page and separate radio volume.
- Light/Dark/System appearance and Windows accent color.

## Install

Run `Fader-Setup-2.0.78-Windows.exe` (per-user, no admin required) or unpack the portable ZIP and run `Fader.exe`.

The build is unsigned. SmartScreen may warn; verify the SHA-256 checksums before running.

## Data

All user data goes to `%APPDATA%\FaderPlayer`. Music files are never modified. Uninstall keeps user data.

## Known limitations

- No code signing certificate.
- WMA is not decodable by Chromium and shows a friendly playback error.
- Radio remains HTTPS-only and has no seek/recording, matching the Mac/Android editions.
- The iPhone stage requires Xcode with the iOS SDK, which was not available in the current environment; no unverified iOS build is included.
