# Asset provenance

- `build/FaderIcon.png`, `src/renderer/assets/RadioFallback.png` — original Fader project assets from `../Fadere Mac Radio/Resources`, MIT, © 2026 Andrei Serban. The Windows ICO is generated from `FaderIcon.png` using `sips`/PNG frames; the fallback crest is the same image as the Android/`RadioFallback.png` used by the macOS Radio edition.
- UI icons — hand-authored inline SVG approximations in `src/renderer/icons.js`; no third-party icon font is bundled.
- `src/renderer/assets/RadioFallback.png` is the only station-logo fallback. Station logos are downloaded at runtime from the directory/homepages and stored per user; they are not bundled.
- Demo audio used only for local verification (not shipped) was synthesized with ffmpeg sine waves and solid-color covers. No commercial music or copyrighted artwork is included in the source or the installer.
- Electron, Chromium, hls.js and music-metadata retain their own licenses (MIT/BSD-style/Apache-2.0/MIT). Electron and Chromium notices are included by electron-builder in `LICENSE.electron.txt` and `LICENSES.chromium.html`.
- The macOS source and its prior feature work are the behavioral reference; this repository contains a new Windows implementation.
