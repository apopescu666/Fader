'use strict';

import { icon } from '../icons.js';
import {
  artworkHTML, durationFor, emptyStateHTML, esc, sourceToggleHTML, stationLogoHTML,
} from './components.js';
import { radioCenterHTML, radioInspectorHTML, radioUpNextHTML } from './radio.js';
import { fold } from '../utils.js';

export function filterByQuery(tracks, query) {
  const q = fold(String(query || '').trim());
  if (!q) return tracks;
  return tracks.filter((track) => fold(`${track.title} ${track.artist} ${track.album}`).includes(q));
}

export function sourceName(app) {
  const player = app.player;
  if (player.isFinderPlayback) return 'Opened from Finder';
  if (!player.isFolderPlayback) return 'Current Queue';
  const configured = app.state.settings['Fader.playingSourceName'];
  if (configured) return configured;
  const route = app.state.route;
  if (route.kind === 'folder') {
    return String(route.path || '').split(/[\\/]/).filter(Boolean).pop() || 'Music Folder';
  }
  if (route.kind === 'playlist') {
    return app.state.library.playlists.find((item) => item.id === route.id)?.name || 'Playlist';
  }
  return 'Unknown source';
}

export function playlistEntries(app, playlist) {
  return app.playlistEntries(playlist);
}

function currentPathFor(app, kind) {
  const player = app.player;
  const path = player.currentTrack?.path;
  if (!path) return null;
  if (kind === 'queue' && (player.isFolderPlayback || player.isFinderPlayback)) return null;
  return path;
}

function rowActionsHTML(app, track, kind, index) {
  const player = app.player;
  const isCurrent = player.currentTrack?.path === track.path;
  const playIcon = isCurrent && player.isPlaying ? 'pauseCircle' : 'playCircle';
  const playTitle = isCurrent && player.isPlaying ? 'Pause' : 'Play from this track';
  const addQueue = kind !== 'queue' ? `<button class="row-btn" data-action="track-add-queue" data-kind="${kind}" data-index="${index}" title="Add to Queue">${icon('plusCircle', 16)}</button>` : '';
  const menu = kind === 'queue'
    ? `<button class="row-btn" data-action="track-menu" data-kind="queue" data-index="${index}" title="More actions">${icon('textBadgePlus', 16)}</button>
       <button class="row-btn danger" data-action="track-remove-queue" data-index="${index}" title="Remove from Current Queue (keep audio file)">${icon('minusCircle', 16)}</button>`
    : kind === 'playlist'
      ? `<button class="row-btn" data-action="track-menu" data-kind="playlist" data-index="${index}" title="Copy to Playlist / Remove">${icon('textBadgePlus', 16)}</button>`
      : kind === 'search'
        ? `<button class="row-btn" data-action="track-menu" data-kind="search" data-path="${esc(track.path)}" title="Add to Playlist / Go to Song">${icon('textBadgePlus', 16)}</button>
           <button class="row-btn" data-action="track-go-menu" data-path="${esc(track.path)}" title="Go to Song">${icon('arrowUpRight', 14)}</button>`
        : `<button class="row-btn" data-action="track-menu" data-kind="folder" data-index="${index}" title="Add to Playlist">${icon('textBadgePlus', 16)}</button>`;
  return `<div class="track-actions">
    <button class="row-btn accent" data-action="track-play" data-kind="${kind}" data-index="${index}" title="${playTitle}">${icon(playIcon, 16)}</button>
    ${addQueue}
    ${menu}
  </div>`;
}

function trackRowHTML(app, track, {
  kind, index, selected = false, current = false, draggable = true,
} = {}) {
  return `<div class="track-row ${selected ? 'selected' : ''} ${current ? 'current' : ''}"
      data-row-kind="${kind}" data-index="${index}" data-path="${esc(track.path)}"
      ${draggable ? 'draggable="true"' : ''}>
    <button class="row-select ${selected ? 'selected' : ''}" data-action="track-select"
      data-kind="${kind}" data-index="${index}" data-path="${esc(track.path)}"
      title="Select for multi-actions" aria-label="Select ${esc(track.title)}" aria-pressed="${selected ? 'true' : 'false'}"></button>
    <span class="track-glyph">${icon(current ? 'speakerWaves' : 'musicNote', 13)}</span>
    ${artworkHTML(track, app.state.mediaBase)}
    <div class="track-meta">
      <div class="track-title" title="${esc(track.title)}">${esc(track.title)}</div>
      <div class="track-artist" title="${esc(track.artist)}">${esc(track.artist)}</div>
    </div>
    <span class="track-duration">${durationFor(track)}</span>
    ${rowActionsHTML(app, track, kind, index)}
  </div>`;
}

function queuePageHTML(app) {
  const player = app.player;
  const queue = player.queue;
  const filtered = filterByQuery(queue, app.state.searches.queue);
  const selectedCount = app.state.selection.queue.size;
  if (!queue.length) {
    return `<div class="page">
      <div class="page-header" style="justify-content:flex-end">
        <button class="text-button" data-action="add-folder">${icon('folderPlus', 15)} Add Music Folder</button>
      </div>
      ${emptyStateHTML({
        iconName: 'musicNoteList',
        title: 'Your queue is empty',
        message: 'Add a music folder or drag songs here to begin.',
        action: { action: 'add-folder', label: 'Add Music Folder', icon: 'folderPlus' },
      })}
    </div>`;
  }
  return `<div class="page" data-drop="queue">
    <div class="search-row" style="padding-top:12px">
      <div class="search-box">
        ${icon('search', 13)}
        <input type="text" data-input="queue-search" value="${esc(app.state.searches.queue)}" placeholder="Search" aria-label="Search Current Queue" spellcheck="false">
        ${app.state.searches.queue ? `<button class="clear" data-action="clear-queue-search" title="Clear search">${icon('xmarkCircle', 14)}</button>` : ''}
      </div>
      <span class="count-label" data-page-count>${app.state.searches.queue ? `${filtered.length} / ${queue.length}` : `${queue.length}`} tracks</span>
      <div class="row-actions-bar">
        <button class="row-btn" data-action="queue-add-playlist" title="Add selected to Playlist" ${selectedCount ? '' : 'disabled'}>${icon('textBadgePlus', 18)}</button>
        <button class="row-btn" data-action="queue-remove-selected" title="Remove Selected" ${selectedCount ? '' : 'disabled'}>${icon('broom', 18)}</button>
        <button class="row-btn danger" data-action="queue-clear" title="Clear Queue" ${queue.length ? '' : 'disabled'}>${icon('trash', 17)}</button>
      </div>
    </div>
    <div class="list-scroll" id="page-list">${filtered.length ? filtered.map((track) => {
      const index = queue.indexOf(track);
      return trackRowHTML(app, track, {
        kind: 'queue', index,
        selected: app.state.selection.queue.has(track.id),
        current: currentPathFor(app, 'queue') === track.path,
      });
    }).join('') : emptyStateHTML({ iconName: 'search', title: 'No matching songs', message: 'Try a different title, artist, or album.' })}</div>
    <div class="queue-drop-hint" style="display:none"></div>
  </div>`;
}

function folderPageHTML(app) {
  const folder = app.state.library.folders.find((item) => item.path === app.state.route.path);
  const path = app.state.route.path;
  const tracks = app.state.library.folderTracks;
  const query = app.state.searches.folder;
  const visible = filterByQuery(tracks, query);
  const loading = app.state.library.folderLoading.get(path);
  const selected = app.state.selection.folder;
  const title = folder?.name || String(path || '').split(/[\\/]/).filter(Boolean).pop() || 'Folder';
  const actionsDisabled = tracks.length === 0;
  let body;
  if (loading) {
    const progress = `<div class="progress-line" style="width:280px"><div data-folder-progress style="width:${loading.total ? Math.round((loading.completed / loading.total) * 100) : 0}%"></div></div>
         <p data-folder-progress-label>${loading.total ? `Reading songs: ${loading.completed} / ${loading.total}` : 'Finding audio files…'}</p>`;
    body = `<div class="empty-state"><span class="spinner"></span>${progress}</div>`;
  } else if (!tracks.length) {
    body = emptyStateHTML({
      iconName: 'musicNote',
      title: 'No Audio Files',
      message: app.state.library.folderError.get(path) || 'The folder is empty or unavailable.',
    });
  } else if (!visible.length) {
    body = emptyStateHTML({ iconName: 'search', title: 'No matching songs', message: 'Try a different title, artist, or album.' });
  } else {
    body = visible.map((track) => {
      const index = tracks.indexOf(track);
      return trackRowHTML(app, track, {
        kind: 'folder', index,
        selected: selected.has(track.path),
        current: app.player.isFolderPlayback && !app.player.isFinderPlayback && app.player.currentTrack?.path === track.path,
      });
    }).join('');
  }
  return `<div class="page">
    <div class="page-header"><h1 class="page-title">${esc(title)}</h1></div>
    <div class="search-row">
      <div class="search-box">
        ${icon('search', 13)}
        <input type="text" data-input="folder-search" value="${esc(query)}" placeholder="Search in this folder" aria-label="Search in this folder" spellcheck="false">
        ${query ? `<button class="clear" data-action="clear-folder-search" title="Clear search">${icon('xmarkCircle', 14)}</button>` : ''}
      </div>
      <span class="count-label" data-page-count>${query ? `${visible.length} / ${tracks.length}` : `${tracks.length}`} tracks</span>
      <div class="row-actions-bar">
        <button class="row-btn" data-action="folder-play" title="Play Folder" ${actionsDisabled ? 'disabled' : ''}>${icon('playCircle', 22)}</button>
        <button class="row-btn" data-action="folder-add-menu" title="Add to Playlist — all or selected songs" ${actionsDisabled || !app.state.library.playlists.length ? 'disabled' : ''}>${icon('textBadgePlus', 19)}</button>
        <button class="row-btn" data-action="folder-queue-menu" title="Add to Queue — all or selected songs" ${actionsDisabled ? 'disabled' : ''}>${icon('addQueue', 19)}</button>
      </div>
    </div>
    <div class="list-scroll" id="page-list">${body}</div>
  </div>`;
}

function playlistPageHTML(app) {
  const playlist = app.state.library.playlists.find((item) => item.id === app.state.route.id);
  if (!playlist) return queuePageHTML(app);
  const entries = playlistEntries(app, playlist);
  const query = app.state.searches.playlist;
  const visible = query
    ? entries.filter((entry) => fold(`${entry.track.title} ${entry.track.artist} ${entry.track.album}`).includes(fold(query)))
    : entries;
  const selected = app.state.selection.playlist;
  const busy = app.state.playlistBusy.has(playlist.id);
  let body;
  if (!playlist.trackPaths.length) {
    body = emptyStateHTML({
      iconName: 'musicNoteList',
      title: 'This playlist is empty.',
      message: 'Add songs from Current Queue to begin, or drag songs here.',
    });
  } else if (!visible.length) {
    body = emptyStateHTML({ iconName: 'search', title: 'No matching songs', message: 'Try a different title, artist, or album.' });
  } else {
    body = visible.map((entry) => trackRowHTML(app, entry.track, {
      kind: 'playlist', index: entry.originalIndex,
      selected: selected.has(entry.originalIndex),
      current: app.player.isFolderPlayback && app.player.currentTrack?.path === entry.track.path,
    })).join('');
  }
  return `<div class="page" data-drop="playlist" data-playlist-id="${esc(playlist.id)}">
    <div class="page-header"><h1 class="page-title large">${esc(playlist.name)}</h1></div>
    <div class="search-row">
      <div class="search-box">
        ${icon('search', 13)}
        <input type="text" data-input="playlist-search" value="${esc(query)}" placeholder="Search in this playlist" aria-label="Search in this playlist" spellcheck="false">
        ${query ? `<button class="clear" data-action="clear-playlist-search" title="Clear search">${icon('xmarkCircle', 14)}</button>` : ''}
      </div>
      <span class="count-label" data-page-count>${query ? `${visible.length} / ${playlist.trackPaths.length}` : `${playlist.trackPaths.length}`} tracks</span>
      <div class="row-actions-bar">
        <button class="row-btn" data-action="playlist-play" title="Play Playlist" ${playlist.trackPaths.length ? '' : 'disabled'}>${icon('playCircle', 22)}</button>
        <button class="row-btn" data-action="playlist-add-queue" title="Add all Current Queue tracks to this playlist" ${app.player.queue.length ? '' : 'disabled'}>${icon('textBadgePlus', 17)}</button>
        <button class="row-btn" data-action="playlist-refresh" title="Remove deleted songs from this playlist" ${busy ? 'disabled' : ''}>${busy ? '<span class="spinner"></span>' : icon('arrowClockwise', 16)}</button>
        <div class="divider"></div>
        <button class="row-btn" data-action="playlist-remove-selected" title="Remove selected songs from this playlist" ${selected.size ? '' : 'disabled'}>${icon('textBadgeMinus', 17)}</button>
      </div>
    </div>
    <div class="list-scroll" id="page-list">${body}</div>
  </div>`;
}

function globalSearchPageHTML(app) {
  const query = app.state.globalSearchText.trim();
  const total = app.searchTotal;
  if (!query) {
    return `<div class="page">${emptyStateHTML({
      iconName: 'search',
      title: 'Search your music',
      message: `Indexed ${total} songs from Music Folders. Enter an artist, title, or album.`,
    })}</div>`;
  }
  const result = app.state.searchResult;
  const updating = result && result.query !== query;
  if (app.state.searchError) {
    return `<div class="page">${emptyStateHTML({ iconName: 'warning', title: 'Search unavailable', message: app.state.searchError })}</div>`;
  }
  if (!result) {
    return `<div class="page"><div class="empty-state"><span class="spinner"></span><h3>Preparing music search…</h3><p>Preparing your library for search.</p></div></div>`;
  }
  if (!result.count) {
    return `<div class="page">${emptyStateHTML({ iconName: 'musicNote', title: 'No results', message: 'Try a different title, artist, or album.' })}</div>`;
  }
  const shown = result.shown;
  return `<div class="page">
    <div class="page-header" style="padding-bottom:8px">
      <span class="count-label" style="font-size:11.5px">${updating ? `Updating results… (previous: ${result.count})` : `${result.count} matches (showing ${shown.length})`}</span>
    </div>
    <div class="list-scroll padded" id="page-list">
      ${shown.map((track) => `<div class="track-row search-row-item ${app.state.selection.global.has(track.path) ? 'selected' : ''} ${app.player.currentTrack?.path === track.path ? 'current' : ''}"
        data-row-kind="search" data-path="${esc(track.path)}" draggable="true">
        <button class="row-select ${app.state.selection.global.has(track.path) ? 'selected' : ''}" data-action="track-select"
          data-kind="search" data-path="${esc(track.path)}"
          title="Select for multi-actions" aria-label="Select ${esc(track.title)}" aria-pressed="${app.state.selection.global.has(track.path) ? 'true' : 'false'}"></button>
        ${artworkHTML(track, app.state.mediaBase)}
        <div class="track-meta">
          <div class="track-title">${esc(track.title)}</div>
          <div class="track-artist">${esc(track.artist)}</div>
          ${track.album ? `<div class="track-album">${esc(track.album)}</div>` : ''}
        </div>
        <div class="track-actions">
          <button class="row-btn accent" data-action="search-play" data-path="${esc(track.path)}" title="Play this song from Current Queue">${icon(app.player.currentTrack?.path === track.path && app.player.isPlaying ? 'pauseCircle' : 'playCircle', 18)}</button>
          <button class="row-btn" data-action="track-menu" data-kind="search" data-path="${esc(track.path)}" title="Add to Playlist (no duplicates)">${icon('textBadgePlus', 16)}</button>
          <button class="row-btn" data-action="track-go-menu" data-path="${esc(track.path)}" title="Go to Song in folder or playlist (does not play)">${icon('arrowUpRight', 14)}</button>
        </div>
      </div>`).join('')}
    </div>
  </div>`;
}

export function centerHTML(app) {
  if (app.state.view.radioOpen) return radioCenterHTML(app);
  if (app.state.globalSearchActive) return globalSearchPageHTML(app);
  switch (app.state.route.kind) {
    case 'folder': return folderPageHTML(app);
    case 'playlist': return playlistPageHTML(app);
    default: return queuePageHTML(app);
  }
}

export function centerListHTML(app) {
  if (app.state.view.radioOpen) return null;
  if (app.state.globalSearchActive) return globalSearchPageHTML(app);
  const route = app.state.route;
  if (route.kind === 'folder') {
    const visible = filterByQuery(app.state.library.folderTracks, app.state.searches.folder);
    return visible.map((track) => trackRowHTML(app, track, {
      kind: 'folder', index: app.state.library.folderTracks.indexOf(track),
      selected: app.state.selection.folder.has(track.path),
      current: app.player.isFolderPlayback && !app.player.isFinderPlayback && app.player.currentTrack?.path === track.path,
    })).join('');
  }
  if (route.kind === 'playlist') {
    const playlist = app.state.library.playlists.find((item) => item.id === route.id);
    if (!playlist) return '';
    const entries = playlistEntries(app, playlist);
    const query = app.state.searches.playlist;
    const visible = query ? entries.filter((entry) => fold(`${entry.track.title} ${entry.track.artist} ${entry.track.album}`).includes(fold(query))) : entries;
    return visible.map((entry) => trackRowHTML(app, entry.track, {
      kind: 'playlist', index: entry.originalIndex,
      selected: app.state.selection.playlist.has(entry.originalIndex),
      current: app.player.isFolderPlayback && app.player.currentTrack?.path === entry.track.path,
    })).join('');
  }
  const filtered = filterByQuery(app.player.queue, app.state.searches.queue);
  return filtered.map((track) => trackRowHTML(app, track, {
    kind: 'queue', index: app.player.queue.indexOf(track),
    selected: app.state.selection.queue.has(track.id),
    current: currentPathFor(app, 'queue') === track.path,
  })).join('');
}

export function pageCountText(app) {
  if (app.state.view.radioOpen) return '';
  if (app.state.globalSearchActive) return '';
  const route = app.state.route;
  if (route.kind === 'folder') {
    const total = app.state.library.folderTracks.length;
    const count = filterByQuery(app.state.library.folderTracks, app.state.searches.folder).length;
    return app.state.searches.folder ? `${count} / ${total} tracks` : `${total} tracks`;
  }
  if (route.kind === 'playlist') {
    const playlist = app.state.library.playlists.find((item) => item.id === route.id);
    const total = playlist?.trackPaths.length || 0;
    if (!app.state.searches.playlist) return `${total} tracks`;
    const entries = playlistEntries(app, playlist);
    const count = entries.filter((entry) => fold(`${entry.track.title} ${entry.track.artist} ${entry.track.album}`).includes(fold(app.state.searches.playlist))).length;
    return `${count} / ${total} tracks`;
  }
  const total = app.player.queue.length;
  const count = filterByQuery(app.player.queue, app.state.searches.queue).length;
  return app.state.searches.queue ? `${count} / ${total} tracks` : `${total} tracks`;
}

export function queuePanelHTML(app) {
  if (app.state.radioInspector) return radioInspectorHTML(app);
  if (app.state.view.mode === 'radio') return radioUpNextHTML(app);
  return queuePanelMusicHTML(app);
}

export function queuePanelMusicHTML(app) {
  const player = app.player;
  const mode = app.state.queuePanelMode;
  const sourceTracks = player.isFinderPlayback ? player.finderTracks
    : (player.isFolderPlayback ? player.folderTracks : player.queue);
  const tracks = mode === 0 ? sourceTracks : player.queue;
  const query = app.state.searches.panel;
  const visible = filterByQuery(tracks, query);
  const fromLabel = mode === 0 ? sourceName(app) : 'Current Queue';
  return `<div class="panel-body">
    <div class="panel-header">
      <span class="spacer"></span>
      <span class="panel-title">Playback &amp; Queue</span>
      <button class="icon-button" data-action="panel-help" title="Selection, playback and drag instructions" aria-label="Interaction instructions">${icon('info', 14)}</button>
    </div>
    <div class="panel-controls">
      ${sourceToggleHTML(app, { compact: true })}
      <div class="segmented" role="group" aria-label="Playback list">
        <button data-action="panel-mode" data-mode="0" class="${mode === 0 ? 'active' : ''}">Playing From</button>
        <button data-action="panel-mode" data-mode="1" class="${mode === 1 ? 'active' : ''}">Current Queue</button>
      </div>
    </div>
    <div class="panel-search-row">
      <div class="search-box">
        ${icon('search', 12)}
        <input type="text" data-input="panel-search" value="${esc(query)}" placeholder="Search in this list" aria-label="Search in this list" spellcheck="false">
        ${query ? `<button class="clear" data-action="clear-panel-search" title="Clear Playback & Queue search">${icon('xmarkCircle', 13)}</button>` : ''}
      </div>
      <span class="count-label" data-panel-count>${visible.length} / ${tracks.length}</span>
      <span class="panel-from-label" title="${esc(fromLabel)}">From: ${esc(fromLabel)}</span>
    </div>
    ${app.state.panelHelp ? `<div class="interaction-help">
      <span>${icon('scope', 12)} Click to select</span>
      <span>${icon('textBadgePlus', 12)} Ctrl / Shift for multiple songs</span>
      <span>${icon('playCircle', 12)} Double-click to play</span>
      <span>${icon('addQueue', 12)} Drag to a playlist or queue</span>
    </div>` : ''}
    <div class="panel-list" id="panel-list" data-drop="queue">${panelListHTML(app)}</div>
  </div>`;
}

export function panelListHTML(app) {
  const player = app.player;
  const mode = app.state.queuePanelMode;
  const sourceTracks = player.isFinderPlayback ? player.finderTracks
    : (player.isFolderPlayback ? player.folderTracks : player.queue);
  const tracks = mode === 0 ? sourceTracks : player.queue;
  const visible = filterByQuery(tracks, app.state.searches.panel);
  if (!tracks.length) {
    return `<div class="empty-state" style="min-height:200px">
      <span class="empty-icon">${icon(mode === 0 ? 'playCircle' : 'musicNoteList', 30)}</span>
      <h3>${mode === 0 ? 'Nothing playing' : 'Current Queue is empty'}</h3>
      <p>${mode === 0 ? 'Play a song in a folder, playlist or queue' : 'Playing a folder does not add its tracks here'}</p>
    </div>`;
  }
  if (!visible.length) {
    return emptyStateHTML({ iconName: 'search', title: 'No match', message: 'Try a different search.' });
  }
  return visible.map((track) => {
    const index = tracks.indexOf(track);
    const current = (mode === 1 || !player.isFolderPlayback) && player.currentTrack?.path === track.path;
    return `<div class="panel-row ${current ? 'current' : ''}" data-row-kind="panel" data-index="${index}" data-mode="${mode}" data-path="${esc(track.path)}" draggable="true">
      ${artworkHTML(track, app.state.mediaBase)}
      <div class="track-meta">
        <div class="track-title">${esc(track.title)}</div>
        <div class="track-artist">${esc(track.artist)}</div>
      </div>
      <button class="row-btn accent" data-action="panel-play" data-index="${index}" data-mode="${mode}" title="${current && player.isPlaying ? 'Pause' : 'Play this song'}">${icon(current && player.isPlaying ? 'pauseCircle' : 'playCircle', 17)}</button>
      <span class="track-duration">${track.duration > 0 ? durationFor(track) : ''}</span>
    </div>`;
  }).join('');
}

export function pagePanelHTML(app) {
  if (app.state.view.radioOpen) return '';
  return queuePanelMusicHTML(app);
}

export { trackRowHTML };
