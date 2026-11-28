'use strict';

import { icon } from '../icons.js';
import { escapeHTML as esc, formatCount } from '../utils.js';
import {
  artworkHTML, audioControlsHTML, nowPlayingHTML, radioBarsHTML, sourceToggleHTML,
  transportHTML, volumeSliderHTML, emptyStateHTML,
} from './components.js';

export function toolbarHTML(app) {
  const state = app.state;
  const active = state.globalSearchActive;
  const total = app.searchTotal;
  const matches = app.searchMatches;
  const countText = active
    ? `${matches == null ? '…' : matches} / ${total}`
    : `${total} song${total === 1 ? '' : 's'}`;
  return `<button class="icon-button" data-action="toggle-sidebar" title="${state.settings['Fader.showSidebar'] ? 'Hide Sidebar' : 'Show Sidebar'}">${icon('sidebarLeft', 17)}</button>
    <span class="toolbar-label">Music Library</span>
    <span class="spacer"></span>
    <div class="toolbar-search">
      ${icon('search', 13)}
      <input id="global-search" type="text" data-input="global-search" value="${esc(state.globalSearchText)}"
        placeholder="Global Search · title, artist or album" aria-label="Global Search" spellcheck="false">
      ${app.searchBusy ? '<span class="spinner"></span>' : ''}
      <span class="toolbar-count">${countText}</span>
      ${state.globalSearchText ? `<button class="icon-button" style="width:18px;height:18px" data-action="clear-global-search" title="Reset search" aria-label="Reset search">${icon('xmarkCircle', 14)}</button>` : ''}
    </div>
    <span class="spacer"></span>
    <button class="text-button" data-action="toggle-queue" title="${state.settings['Fader.premium.showQueuePanel'] ? 'Hide Playback & Queue panel' : 'Show Playback & Queue panel'}">
      ${icon('sidebarRight', 16)} ${state.settings['Fader.premium.showQueuePanel'] ? 'Hide Queue Panel' : 'Show Queue Panel'}
    </button>`;
}

export function sidebarHTML(app) {
  const s = app.state;
  const settings = s.settings;
  const folders = s.library.folders;
  const playlists = s.library.playlists;
  const radio = app.radio;
  const collapsedFolders = Boolean(settings['Fader.sidebar.foldersCollapsed']);
  const collapsedRadio = Boolean(settings['Fader.sidebar.radioCollapsed']);
  const collapsedPlaylists = Boolean(settings['Fader.sidebar.playlistsCollapsed']);
  const radioOpen = s.view.radioOpen;
  const selectedFolder = s.route.kind === 'folder' ? s.route.path : null;
  const selectedPlaylist = s.route.kind === 'playlist' ? s.route.id : null;
  const queueSelected = !radioOpen && !s.globalSearchActive && !selectedFolder && !selectedPlaylist;

  const folderRows = folders.map((folder) => `
    <div class="sidebar-folder-row ${selectedFolder === folder.path ? 'selected' : ''}"
      data-action="folder-select" data-path="${esc(folder.path)}" title="${esc(folder.path)}" draggable="true" data-drag-folder="${esc(folder.path)}">
      <span class="folder-glyph">${icon('folder', 14)}</span>
      <span class="name">${esc(folder.name)}</span>
      <span class="row-actions">
        <button class="row-btn" data-action="folder-menu" data-path="${esc(folder.path)}" title="Folder actions">${icon('ellipsis', 13)}</button>
      </span>
    </div>`).join('');

  const playlistRows = playlists.map((playlist) => `
    <div class="sidebar-playlist-row ${selectedPlaylist === playlist.id ? 'selected' : ''}" data-action="playlist-select" data-id="${esc(playlist.id)}" data-drop="playlist" data-playlist-id="${esc(playlist.id)}">
      <span class="folder-glyph">${icon('musicNoteList', 14)}</span>
      <span class="name">${esc(playlist.name)}</span>
      <span class="row-actions">
        <button class="row-btn" data-action="playlist-rename" data-id="${esc(playlist.id)}" title="Rename Playlist">${icon('pencil', 12)}</button>
        <button class="row-btn danger" data-action="playlist-remove" data-id="${esc(playlist.id)}" title="Remove Playlist">${icon('trash', 12)}</button>
      </span>
    </div>`).join('');

  return `<div class="sidebar-title">Library</div>
  <div class="sidebar-scroll" id="sidebar-scroll">
    <div class="sidebar-row ${queueSelected ? 'selected' : ''}" data-action="queue-select" data-drop="queue">
      ${icon('musicNoteList', 13)}
      <span class="row-label">Current Queue</span>
      ${app.player.queue.length ? `<span class="row-count">${app.player.queue.length}</span>` : ''}
    </div>

    <div class="zone music-zone ${collapsedFolders ? 'collapsed' : ''}" data-drop="folder-zone">
      <div class="section-header ${collapsedFolders ? 'collapsed' : ''}">
        <button class="chevron" data-action="toggle-folders" aria-label="${collapsedFolders ? 'Expand' : 'Collapse'} Music Folders">${icon('chevronRight', 8)}</button>
        <span class="section-title">Music Folders</span>
        <span class="section-spacer"></span>
        ${folders.length ? `<span class="section-count">${folders.length}</span>` : ''}
        <button class="section-add" data-action="add-folder" title="Add Music Folder" aria-label="Add Music Folder">${icon('plus', 11)}</button>
      </div>
      ${collapsedFolders ? '' : (folders.length ? folderRows : '<div class="sidebar-empty">Click + to add a folder</div>')}
    </div>

    <div class="zone radio-zone">
      <div class="section-header ${collapsedRadio ? 'collapsed' : ''} ${radioOpen ? 'radio-active' : ''}">
        <button class="chevron" data-action="toggle-radio" aria-label="${collapsedRadio ? 'Expand' : 'Collapse'} Radio">${icon('chevronRight', 8)}</button>
        <span class="section-title">Radio</span>
        ${radio.isPlaying ? '<span class="live-pill"><span class="dot"></span>LIVE</span>' : ''}
        <span class="section-spacer"></span>
        <button class="section-add" data-action="add-station" title="Add Radio Station" aria-label="Add Radio Station">${icon('plus', 11)}</button>
      </div>
      ${collapsedRadio ? '' : `<div class="radio-sidebar">
        <div class="sidebar-row radio-nav-row" data-action="radio-home">
          <span class="row-icon">${icon('radioWaves', 12)}</span><span class="row-label">Browse stations</span>
        </div>
        <div class="sidebar-row radio-nav-row" data-action="radio-list" data-spec="recent">
          <span class="row-icon">${icon('clock', 12)}</span><span class="row-label">Recently played</span>
          ${radio.recent.length ? `<span class="row-count">${radio.recent.length}</span>` : ''}
        </div>
        <div class="sidebar-row radio-nav-row" data-action="radio-list" data-spec="custom">
          <span class="row-icon">${icon('slider', 12)}</span><span class="row-label">My stations</span>
          ${radio.custom.length ? `<span class="row-count">${radio.custom.length}</span>` : ''}
        </div>
        <div class="sidebar-row radio-nav-row" data-action="radio-list" data-spec="favorites">
          <span class="row-icon">${icon('heart', 12)}</span><span class="row-label">Favorites</span>
          ${radio.favorites.length ? `<span class="row-count">${radio.favorites.length}</span>` : ''}
        </div>
        <div class="sidebar-row add-station-row" data-action="add-station">
          <span class="row-icon">${icon('plus', 10)}</span><span class="row-label">Add station…</span>
        </div>
      </div>`}
    </div>

    <div class="zone playlist-zone">
      <div class="section-header ${collapsedPlaylists ? 'collapsed' : ''}">
        <button class="chevron" data-action="toggle-playlists" aria-label="${collapsedPlaylists ? 'Expand' : 'Collapse'} Playlists">${icon('chevronRight', 8)}</button>
        <span class="section-title">Playlists</span>
        <span class="section-spacer"></span>
        ${playlists.length ? `<span class="section-count">${playlists.length}</span>` : ''}
        <button class="section-add" data-action="playlist-new" title="New Playlist" aria-label="New Playlist">${icon('plus', 11)}</button>
      </div>
      ${collapsedPlaylists ? '' : (playlists.length ? playlistRows : '<div class="sidebar-empty">Click + to create a playlist</div>')}
    </div>
    <div style="height:10px"></div>
  </div>`;
}

export function bottomBarHTML(app) {
  const mode = app.state.view.mode;
  const compact = app.layout?.compactBottom ? ' compact' : '';
  return `<div class="bottom-bar${compact}" id="bottom-bar">
    ${sourceToggleHTML(app)}
    <div class="source-divider"></div>
    ${mode === 'radio' ? radioBarsHTML(app) : `<div class="player-bar">
      ${nowPlayingHTML(app)}
      <div class="player-inner-divider" style="width:1px;height:110px;background:var(--separator)"></div>
      ${transportHTML(app)}
      <div class="player-inner-divider" style="width:1px;height:110px;background:var(--separator)"></div>
      ${audioControlsHTML(app)}
    </div>`}
  </div>`;
}

export function liteHTML(app) {
  const player = app.player;
  const track = player.currentTrack;
  const isError = /couldn.t|unavailable|failed/i.test(player.status || '');
  const art = track ? artworkHTML(track, app.state.mediaBase, 'lite-art') : `<div class="lite-art">${icon('musicNote', 32)}</div>`;
  return `<div class="lite-shell">
    <div class="lite-card">
      <div class="lite-now">
        ${art}
        <div class="lite-meta">
          <div class="lite-title" title="${esc(track?.title || 'Nothing playing')}">${esc(track?.title || 'Nothing playing')}</div>
          <div class="lite-artist">${esc(track?.artist || 'Open a song from Explorer')}</div>
          <div class="lite-source">${esc(player.isFinderPlayback ? 'Opened from Finder' : (app.state.settings['Fader.playingSourceName'] || 'Fader'))}</div>
          ${isError ? `<div class="lite-error">${esc(player.status)}</div>` : ''}
        </div>
      </div>
      <div class="lite-divider"></div>
      <div class="lite-transport">${transportHTML(app, { showShuffle: false })}</div>
      <div class="lite-divider"></div>
      <div class="lite-right">
        <div class="lite-actions">
          <button class="text-button" data-action="lite-add">${icon('plus', 14)} Add tracks</button>
          <button class="text-button" data-action="show-full">${icon('arrowUpRight', 13)} Open Fader</button>
        </div>
        <div class="lite-volume">
          <button class="icon-button" data-action="mute" title="${player.isMuted ? 'Unmute' : 'Mute'}">${icon(player.isMuted || player.volume === 0 ? 'speakerSlash' : 'speaker3', 19)}</button>
          ${volumeSliderHTML(player.volume, { dataInput: 'player-volume' })}
          <span class="value">${Math.round(player.volume * 100)}%</span>
        </div>
      </div>
    </div>
  </div>`;
}
