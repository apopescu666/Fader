# Changelog

## 2.0.78 — Stage 2 iPhone (verified on simulator)

- New SwiftUI iPhone app derived from Fader 2.0 Build 78.
- Shared FaderCore Swift package: models, Radio Browser client, HTTPS policy,
  ICY/ID3 metadata, radio/playlist/session stores, reorder, search and playlist
  file parsing.
- Two-AVAudioPlayer crossfade engine, background audio, lock-screen metadata,
  remote commands, interruption/route handling.
- Security-scoped Files folder and file bookmarks, recursive metadata scan,
  folder cache, Smart Refresh and Full Rescan.
- Library, folder, playlist, queue, search, settings and Now Playing screens.
- Fader Radio: home, countries/genres, popular, paginated search, sort,
  favorites, recent, custom stations, editor/test, logos, station pages and
  Up Next.
- Generated Xcode project with app, FaderCore framework, unit-test and UI-test
  targets; asset catalog, privacy manifest and build scripts.
- Debug and Release builds succeed for iOS Simulator and arm64 device.
- 11 FaderCore XCTest cases, 4 app unit tests and 2 UI tests pass on iPhone 17
  Pro / iOS 27.2; ICY and HLS stations play LIVE; a local WAV opens in Now
  Playing. Runtime screenshots included.
- WebDAV NAS: Add NAS from Library, HTTPS Basic auth, folder browser, AVPlayer
  streaming, credential persistence, queue/playlist integration.
- 11 FaderCore tests (including WebDAV) and the NAS UI fixture pass.
- NAS covers/embedded tags/duration, folder covers, system-folder filtering
  (`#recycle`, `@eaDir`), full large-folder lists, multi-select, favorites,
  back-to-list, target and mini-player previous/progress/target.
- Persistent `RemoteMediaCache` so NAS covers/durations are not re-downloaded
  when a folder is reopened.
- NAS paths in playlists are no longer converted to local file paths, so remote
  songs resolve instead of showing as “missing”; playlist rows reuse cached
  NAS metadata/artwork.
- Physical-device signing remains external: no signing identity or iPhone was
  available here.
