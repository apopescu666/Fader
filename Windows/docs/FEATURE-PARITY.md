# Fader Windows — macOS feature parity map

Reference: `Fadere Mac Radio` at commit `e37d24b` — Fader 2.0 Build 78 / Fader Radio 2.1.7 Build 31.
Status values: **tested** (automated or exercised in the running app), **ported** (implemented, exercised only where noted), **adapted** (different technology, same behavior), **N/A** (not present in the reference).

## Music library

| macOS feature | Windows implementation | Status |
|---|---|---|
| MP3/M4A/AAC/WAV/FLAC/AIFF playback | Chromium media + Web Audio; AIFF/AIFC transcoded to cached WAV | tested |
| Metadata, duration, artwork | `music-metadata`; 256 px JPEG/PNG artwork cache | tested |
| Recursive folder import, 2 readers | `LibraryService.scanFolder` with two metadata workers | tested |
| Folder cache with size/mtime | `FolderCache/<sha256>.json`, atomic writes | tested |
| Smart Refresh | Inventory comparison, refuses incomplete inventories | tested |
| Full Rescan with verification | Pre/post inventory equality; empty/inconsistent guards | tested |
| Full Rescan reduction confirmation | Reduction dialog; cache preserved until accepted | tested |
| Remove folder without deleting files | Settings/cache removal only | tested |
| Folder search | In-memory filtering of cached tracks | tested |
| Play folder / play track / add all or selected to queue/playlists | Full action set in folder page and row menus | tested |
| Multi-select (Ctrl/Shift), drag out | Selection sets and `fader-tracks` payload | tested (drag source/payload) |
| Current Queue: dedupe, reorder, clear, remove, search | Player queue + drop/reorder engine | tested |
| Queue drag reorder | Native HTML5 drag with original-slot semantics | tested |
| Add selected queue tracks to playlist | Popover + API | tested |
| Playlists create/rename/delete/search | Main PlaylistStore + UI | tested |
| Playlist add files/folder drop | External paths resolved through metadata importer | ported |
| Playlist copy/reorder/remove selected | Drag reorder and context menu | tested |
| Playlist refresh missing with confirmation | Directory inventory, unchecked guard, confirm | tested |
| Playlist-only metadata recovery | `trackInfo` / `pathInfo` cache | tested |
| Global search across folders/queue/playlists | Renderer index built from main folder index + queue + playlist metadata | tested |
| Search counts, 200 visible cap, loading states | Toolbar/page states | tested |
| Play selected result from queue (dedupe) | Reuses queue path | tested |
| Go to song in folder/playlist | Navigation menu, selection and scroll | ported |
| Playlist backup (`previous.json`) | Atomic previous-valid copy | tested |
| Session restore queue/folder/index/position/shuffle/repeat | Atomic snapshot; IDs recreated | tested |
| Auto-resume last source with one fallback | Music/Radio fallback logic | tested |
| Last music route and playing source memory | `Fader.music.*`, `Fader.playingSource*` | tested |
| Empty/error states | Implemented | tested |
| No file mutations | All operations reference-only | tested |

## Playback engine

| macOS behavior | Windows implementation | Status |
|---|---|---|
| Two-slot crossfade, 1 s fade-in | Two audio elements + gain ramps, 30 ms tick | tested |
| Pre-roll at `remaining <= crossfade` | `Player.tick` port | tested |
| Instant switch at crossfade 0 | Same branch | tested |
| Fade out/stop at end of queue | `fadeOutAndStop` | ported |
| Previous restarts after 3 s | Same threshold | ported |
| Shuffle different-index / repeat one/all | Same index helpers | tested (state/UI) |
| Seek while preserving pause state | Wall-clock reference rebuild | tested |
| Volume, graduated volume, mute | Gain + persisted volume | tested |
| Speaker wave feedback | Variable speaker icon + halo animation | adapted |
| Queue vs folder vs Finder source | Separate lists and base-index bookkeeping | tested |
| Finder temporary playback | Full window or Lite depending on window visibility/count | tested |
| Lite transfer Add/Replace/Cancel | Single transaction dialog, current song included | tested |
| Playback source labels + Go to Playing | Session/source bookkeeping and navigation | tested |
| Music/Radio exclusivity | Music start stops radio; radio start pauses music | tested |

## Fader Lite

| macOS behavior | Windows implementation | Status |
|---|---|---|
| Single Explorer file starts Lite when no full window | Startup mode and 1100×190 window | tested |
| Lite formatting and transport | Same engine, no shuffle | tested |
| Add tracks / Open Fader | File chooser and one batch transfer dialog | tested (Open Fader) / ported (Add tracks) |
| Add to Current Queue / Replace / Cancel | Modal, current track included, cancel preserves queue | tested |
| Finder playback continues during dialog | Audio stays live | tested |
| Multiple Finder files stay temporary | Full window temporary Finder list | tested |
| Previously saved queue base preserved | Finder base index/session snapshot | tested |

## Radio

| macOS feature | Windows implementation | Status |
|---|---|---|
| Radio Browser HTTPS, UA, failover, cache, throttle | Main-process client | tested (failover/cache) |
| Popular/countries/genres/facets | Shared parsing + views | tested |
| Country/genre/global server-side search 350 ms, paging | Debounced IPC query, Load More/scroll | tested |
| Search sort popularity/name/bitrate | Server params/local sort | tested |
| Favorites (toggle, list, count, inspector) | RadioStore + master-detail | tested |
| Recently played (max 50, clear, remove) | RadioStore | tested |
| Custom stations add/edit/delete, HTTPS only, duplicate URL | Editor + store | tested |
| Check Stream | 3 s HTTPS header probe | tested |
| Delete custom clears route/session | Controller + store | tested |
| Logo cascade favicon→laut.fm→homepage icons→duplicate→fallback | `RadioLogoResolver` | tested (rendered); unit helpers |
| Persistent per-station logo cache, bounded | Signature files under Radio/Artwork | tested (no new files on reopen) |
| Progressive stream proxy, ICY stripping, StreamTitle | Loopback server | tested |
| HLS + timed metadata | hls.js + rewritten proxy | tested |
| 3 retry attempts/backoff, stability reset, 20 s timeout | RadioController | tested |
| HTTP-only promotion + HTTPS probe | Client promotion path | ported (unit policy tested) |
| Buffer states/spinner | Connecting/Buffering/Reconnecting | tested |
| Play/pause/stop/previous/next no wrap | RadioController | tested |
| Separate persisted radio volume | Settings + audio.volume | tested |
| Radio mini bar + Open Radio | Bottom bar | tested |
| Music/radio exclusivity | App callbacks | tested |
| Station page two-column/stacked | Responsive layout | tested |
| Up Next active list, filter, paused footer, show music queue | Right panel | tested |
| Favorites master-detail inspector | Right panel | tested |
| Navigation history Back | Route stack | tested |
| Last radio page restore | `Fader.radio.lastRoute/Station` | tested |
| Delete custom clears stored route | Settings/session cleanup | tested |
| No click reporting/download/seek | No code for these | N/A |
| HTTPS-only, no credentials | URL policy | tested |

## Shell/UI

| macOS element | Windows implementation | Status |
|---|---|---|
| Three-pane Library, toolbar, single bottom bar | CSS grid/flex equivalents | tested |
| Sidebar zones/rails/collapse state | Tinted zones, chevrons, persisted | tested |
| Queue panel width/splitter memory | Drag splitter + fraction persistence | ported |
| Window frame persistence + fit to display | Main-process bounds logic | ported |
| Appearance settings light/dark/system + accent | Settings modal; Windows accent | tested |
| Menus/shortcuts | Native Electron menu | ported |
| Explorer/ Finder open events | Single-instance argv, file associations | tested (argv/single-instance) |
| Drag & drop (files/folders/playlists/queue/playlists) | Document drop handling, path resolution | tested (internal/URL helpers); external ported |
| Fader icon/fallback crest | Original project assets | included |
| Lite presentation | Same window, resized and re-rendered | tested |

## Deliberate technical differences

- Electron/Chromium desktop shell rather than SwiftUI/AppKit.
- Chromium media/Web Audio rather than AVFoundation/AVAudioPlayer.
- AIFF is transcoded to WAV because Chromium cannot decode it.
- Radio stream/HLS network work is proxied through the main process (Chromium cannot attach ICY metadata to `<audio>` directly and needs same-origin HLS).
- No SQLite index: search behavior and data set are reproduced with an in-memory/background index. Users see the same search scope, matching and counts.
- WMA is not decoded by Chromium. It remains in the extension list; playback shows the standard unsupported-format error.
- No macOS Quick Look/NSOpenPanel/AVAssetReader equivalents; standard Windows dialogs and parsers are used.

## Stage 2 — iPhone

The iOS target is not built here. It requires an Xcode installation with the iOS SDK/simulator, which is absent from the current command-line-only environment. The shared core, persistence contracts, radio proxy semantics and this parity map are the reference for that port. No unverified iOS artifact is included.
