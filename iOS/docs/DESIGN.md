# Fader iPhone visual language

The iPhone edition keeps the Fader identity rather than adopting a generic
iOS look. It translates the macOS three-pane layout into a tabbed phone flow.

## Tokens

| Token | Light | Dark |
|---|---|---|
| Background | `#ECECEE` | `#151517` |
| Card | `#FFFFFF` | `#232326` |
| Sidebar / field | `#F5F5F7` | `#1C1C1F` |
| Separator | `#E3E3E6` | `#37373C` |
| Primary text | `#1C1C1E` | `#F4F4F6` |
| Secondary text | `#6B6B70` | `#A3A3AA` |
| Accent | `#4B8DF8` | `#4B8DF8` |
| Accent deep | `#2D65D9` | `#2D65D9` |
| Live | `#F7544D` | `#F7544D` |

- Corner radius: 14 pt for cards, 8–10 pt for artwork, 12 pt for controls.
- Type: SF Pro (system), rounded design for headings/titles; 28 pt bold tab
  headers; 13–14 pt row titles; 10–11 pt section labels in uppercase tracking.
- Cards: white/dark elevated surface, 0.5 pt separator border, soft shadow.
- Blue gradient is reserved for primary actions, active source, play button and
  the Fader mark.
- Live radio uses a small red dot + “LIVE” capsule.
- Artwork is the visual anchor: 44 pt rows, 300 pt Now Playing, 100 pt station.
- Haptics: light impact for play, selection for source, success for imports.

## Screens

1. **Library** — large title, queue row, music folders card, playlists card;
   add menu and Settings in the navigation bar.
2. **Folder/Playlist/Queue** — plain list with artwork rows, inline playback,
   search, EditButton, context menus and a compact summary header.
3. **Radio** — Home with Your Radio rows, Popular card, Countries/Genres cards,
   search field and Add Station. Lists use the same row anatomy as macOS.
4. **Station** — large station logo, Listen/Favorite/AirPlay, live metadata,
   transport + volume, facts card, About, More from country.
5. **Now Playing** — source toggle, large artwork/logo, title/artist, seek,
   transport with shuffle/repeat, volume, crossfade, Queue/Playlist or Up Next.
6. **Mini player** — sits above the tab bar on Library/Radio/Search, with live
   badge, play/pause and next.
7. **Settings** — appearance preview cards, crossfade, radio metadata, folder
   list, About.

The macOS “Music / Radio” toggle is preserved inside Now Playing; choosing a
source never starts or stops audio by itself — it only changes the visible
player, matching the reference behavior.

## iPhone adaptations

- Tab bar replaces the sidebar; pushed screens replace side-by-side panes.
- The queue panel becomes a Queue screen; folder and playlist rows remain
  accessible from Library.
- Fader Lite has no separate window on iOS; Files opens the full app and the
  opened file plays as a temporary source.
- Player volume is an app-level volume because iOS does not expose system
  volume control to apps.
