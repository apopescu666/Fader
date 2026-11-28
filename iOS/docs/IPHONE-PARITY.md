# iPhone feature parity

Reference: Fader 2.0 Build 78 / Fader Radio 2.1.7 Build 31, macOS commit
`e37d24b`.

Status:

- **Implemented** — source is present and wired.
- **Core verified** — platform-independent part is compiled and tested.
- **Simulator verified** — built and exercised on iPhone 17 Pro / iOS 27.2.
- **Device verification required** — needs a signed physical iPhone.

Verified in this build: launch/tabs/settings, local file playback, Radio Browser
Popular directory, ICY live playback, HLS live playback, WebDAV NAS browsing and
streaming, 10 FaderCore XCTest cases, 4 app unit tests, 2 UI tests, and
Debug/Release builds for simulator and arm64 device. See `VERIFICATION.md`.

| Area | macOS behavior | iPhone implementation | Status |
|---|---|---|---|
| Library shell | Sidebar, folder list, queue panel | Tabs + pushed library screens | Simulator verified |
| Add music | NSOpenPanel folder | Files folder picker + security-scoped bookmark | Implemented; device verification required |
| Add audio | NSOpenPanel files | Files audio picker, queue append, temp playback | Simulator verified for Files URL |
| Add playlist | File picker, m3u/pls/xspf | Same parsers; creates a playlist | Core verified |
| Open with | Finder/Fader Lite | Document types + `onOpenURL` | Simulator verified |
| NAS / WebDAV | (macOS uses mounted volumes) | HTTPS WebDAV browse + AVPlayer stream + Keychain + covers/duration | Simulator verified with local HTTPS fixture |
| NAS cache | Covers/durations cached | Persistent `RemoteMediaCache.json` | Simulator verified |
| Music favorites | Favorite tracks list | Local + NAS favorites, hearts in rows/player | Simulator verified |
| Multi-select | Long-press selection | Edit/select + batch queue/favorite/playlist | Simulator verified |
| Large NAS folders | — | Full list + lazy metadata | Simulator verified (1,500 files) |
| Scan | Recursive, metadata, artwork, 2 workers | Same rules, 2 concurrent AVFoundation tasks | Implemented; type-checked |
| Cache | Folder cache JSON | Same JSON cache in Application Support | Core stores verified |
| Smart Refresh | New/updated, strict guards | Same inventory comparison and guards | Implemented |
| Full Rescan | Reduction confirmation | Same flow, alert before applying | Implemented |
| Artwork | 256 px content-addressed | ImageIO/UIKit 256 px cache | Implemented |
| Playback | Dual AVAudioPlayer crossfade | Same two-slot engine; WebDAV uses AVPlayer | Simulator verified for local/radio/WebDAV |
| Crossfade | 0–10 s, pre-roll | Same for local files; disabled for remote NAS | Implemented |
| Seek | `currentTime` | Same for local; AVPlayer seek for NAS | Simulator verified |
| AIFF/AIFC | Cached WAV transcode | AVFoundation plays AIFF natively | Implemented |
| Queue | Add, reorder, remove, clear | Same + search/swipe | Core reorder verified |
| Playlists | Create, rename, delete, reorder, refresh | Same; remote paths supported | Core stores verified |
| Search | Folders + queue + playlists | Same in-memory index | Core search verified |
| Fader Lite | Separate small window | Temporary Files playback in full app | Simulator verified |
| Radio directory | Radio Browser HTTPS | Same actor client | Simulator verified (35 stations) |
| Facets | 223 countries / 250 genres | Same endpoints | Implemented |
| Radio search | Server 350 ms debounce + local filter | Server client + local filter | Core client verified |
| Pagination | N+ pages | Offset pages, max 20 × 50 | Implemented |
| Favorites/recent/custom | Persisted | Same | Core store verified |
| Logos | favicon/laut/homepage/alternates + cache | Same cascade, persistent per-station files | Simulator verified for directory |
| ICY metadata | AVPlayer metadata output | Same on AVPlayer | Simulator verified (station LIVE) |
| HLS | AVPlayer + proxy on Windows | Native AVPlayer HLS | Simulator verified (RTL LIVE) |
| Retry | 3 attempts, 1/2/4 s | Same | Implemented |
| Station page | Two-column, facts, more country | Stacked iPhone page | Simulator verified |
| Up Next | Inspector/filter | Sheet with list/favorites filter | Implemented |
| Music/radio exclusivity | One source at a time | Same callbacks | Implemented |
| Appearance | Light/Dark/System | Same, native dynamic colors | Simulator verified |
| Session | Restore queue, source, position | Same snapshots + bookmarks | Implemented |
| Auto-resume | Last source | Same; remote share reconnect before NAS resume | Implemented |
| Background audio | macOS app | AVAudioSession `.playback` + background mode | Configured; device verification required |
| Lock screen | MPNowPlayingInfoCenter | Same + remote commands | Implemented |
| AirPlay | System | AVRoutePickerView | Implemented |

## iOS restrictions

1. **No arbitrary filesystem.** A folder must be chosen from Files or a WebDAV
   share added in Fader.
2. **No Finder/Fader Lite mini-window.** Opening an audio document starts a
   temporary playback source in the full app.
3. **No folder watcher.** Smart Refresh is explicit; Full Rescan is available.
4. **Codec set** is AVFoundation's. OGG/WMA/Opus are not supported.
5. **NAS is WebDAV/HTTPS only**; SMB/SFTP are not implemented. Remote metadata
   comes from names; remote embedded tags/artwork are not extracted.
6. **Remote playback** uses AVPlayer and does not crossfade.
7. **Playlist files imported alone** carry access only for their own file; for
   persistent sibling audio, import the containing folder as a library folder.
8. **Radio** uses direct AVPlayer HLS/ICY; the Windows-only loopback HTTP proxy
   is not needed on iOS.
