# Fader iPhone architecture

## Layers

```text
SwiftUI views
   │  @EnvironmentObject AppState / FaderPlayer / RadioController / LibraryManager
   ▼
AppState ─────────────── routes, session, remote/lock screen, playlists, imports
   ├── LibraryManager ── FolderAccessStore, ArtworkStore, AVFoundation metadata
   ├── FaderPlayer ───── two AVAudioPlayer instances, crossfade timer
   └── RadioController ─ AVPlayer, metadata output, retries
          └── RadioBrowserClient (actor, FaderCore)
                RadioStore / PlaybackSessionStore (FaderCore)
```

## Why a shared core

`FaderCore` has no UIKit/SwiftUI dependency. It contains models, URL policy,
parsers, stores, reorder/search rules and the Radio Browser client. The Xcode
project compiles it as an embedded framework target (with the same sources also
kept as a Swift package for isolated XCTest runs), keeping the app target
focused on iOS integration while the core remains independently testable.

## Audio

- Two `AVAudioPlayer` slots; only one is active except during a crossfade.
- A 30 ms main-run-loop timer updates elapsed time, fades and the pre-roll.
- The next track is prepared `crossfade` seconds before the metadata duration
  ends. Outgoing volume ramps to 0 while incoming ramps to app volume.
- `audioPlayerDidFinishPlaying` is a fallback for when timers are delayed.
- Audio session: `.playback`, AirPlay and Bluetooth A2DP; background mode
  `audio`; interruptions pause and optionally resume; route loss pauses.
- `NowPlayingCenter` reads the current source and publishes metadata and remote
  commands. Music and radio are mutually exclusive through callbacks.

## Library

- Folders are imported with `UIDocumentPicker` and stored as bookmark records.
- `FolderAccessStore` starts security-scoped access and also stores bookmarks
  for individually opened files.
- `LibraryManager` enumerates audio extensions, extracts metadata with
  `AVURLAsset` (duration, common tags, embedded artwork), builds 256 px artwork
  via ImageIO, and caches sorted tracks per folder.
- `Smart Refresh` compares size + modification time; any missing file aborts
  without writing. `Full Rescan` requires confirmation before a reduction.
- Playlists store normalized paths; resolution consults folder caches and reads
  metadata for individually bookmarked files when needed.

## Radio

- `RadioBrowserClient` actor: HTTPS-only, host failover, 250 ms throttle,
  ten-minute cache, size-bounded responses, optional secure promotion probe.
- `RadioController` uses AVPlayer directly (native ICY and HLS) with
  `AVPlayerItemMetadataOutput` for stream title and HLS ID3; 20 s connect
  timeout; 1/2/4 s retries.
- `RadioLogoService` actor persists validated bitmaps per station and applies
  favicon → laut.fm → homepage icons → same-name alternate cascade.
- `RadioStore` persists favorites, custom stations, recent and session JSON.

## Data

`Application Support/FaderPlayer`:

```text
Folders.json             folder bookmarks
Files.json               individually opened file bookmarks
Playlists.json           playlists
Playlists.previous.json  best-effort backup
PlaybackSession.json     queue/folder/index/flags
FolderCache/<hash>.json  per-folder track cache
Artwork/<hash>           album artwork
Radio/Favorites.json
Radio/CustomStations.json
Radio/RecentlyPlayed.json
Radio/Session.json
Radio/Artwork/<hash>     station logos
```

All writes go through the atomic file helper. Audio files are never modified or
copied.

## Navigation

`NavigationStack(path:)` is backed by `AppState.libraryPath` /
`AppState.radioPath`, so the last folder/playlist/station route is restored.
`AppState.presentation` chooses the Music or Radio face of Now Playing and is
independent from which source is actually loaded — matching the macOS toggle.
