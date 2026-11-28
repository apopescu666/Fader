'use strict';

import { icon } from '../icons.js';
import {
  artworkUrl, escapeHTML as esc, formatTime, durationText, absoluteServerUrl,
} from '../utils.js';

export { esc };

export function artworkHTML(track, mediaBase, className = 'artwork') {
  const url = artworkUrl(mediaBase, track?.artwork);
  if (url) {
    return `<div class="${className}"><img src="${url}" alt="" loading="lazy" draggable="false"></div>`;
  }
  return `<div class="${className}">${icon('musicNote', 16)}</div>`;
}

export function stationLogoHTML(station, app, className = 'station-logo', style = '') {
  if (!station) {
    return `<span class="${className}" style="${style}"><img src="assets/RadioFallback.png" alt="" draggable="false"></span>`;
  }
  const resolved = app.logoFor(station);
  const src = resolved || 'assets/RadioFallback.png';
  const fallbackClass = resolved ? '' : ' fallback';
  app.ensureLogo(station);
  return `<span class="${className}${fallbackClass}" style="${style}" data-station-logo="${esc(station.id)}">
    <img src="${src}" alt="" loading="lazy" draggable="false">
  </span>`;
}

export function liveBadge(isLive = true, label = null) {
  return `<span class="live-pill ${isLive ? '' : 'off'}" title="${isLive ? 'Live stream' : 'Stream stopped'}">
    <span class="dot"></span>${esc(label || (isLive ? 'LIVE' : 'OFF'))}
  </span>`;
}

export function sourceToggleHTML(app, { compact = false } = {}) {
  const mode = app.state.view.mode;
  const playing = app.player.isPlaying;
  const radioActive = app.radio.isActive;
  return `<div class="source-toggle ${compact ? 'compact' : ''}" role="group" aria-label="Audio source">
    <button data-action="mode" data-mode="music" class="${mode === 'music' ? 'selected' : ''}" title="Show music player">
      Music ${playing ? '<span class="dot"></span>' : ''}
    </button>
    <button data-action="mode" data-mode="radio" class="${mode === 'radio' ? 'selected' : ''}" title="Show radio player">
      Radio ${radioActive ? '<span class="dot"></span>' : ''}
    </button>
  </div>`;
}

export function volumeSliderHTML(value, { dataInput = 'player-volume', ticks = true, aria = 'Volume' } = {}) {
  const v = Math.max(0, Math.min(1, Number(value) || 0));
  const count = ticks ? 21 : 0;
  const marks = [];
  for (let i = 0; i < count; i += 1) {
    marks.push(`<i class="${i / (count - 1) <= v + 0.001 ? 'on' : ''}"></i>`);
  }
  return `<div class="tick-slider">
    ${ticks ? `<div class="ticks">${marks.join('')}</div>` : ''}
    <div class="fill" style="width: calc((100% - 8px) * ${v.toFixed(4)})"></div>
    <input class="range" type="range" min="0" max="1" step="0.01" value="${v}"
      data-input="${dataInput}" aria-label="${esc(aria)}" style="--range-value:${(v * 100).toFixed(1)}%">
  </div>`;
}

export function rangeHTML(value, min, max, step, dataInput, aria) {
  const span = max - min || 1;
  const percentage = Math.max(0, Math.min(100, ((value - min) / span) * 100));
  return `<input class="range" type="range" min="${min}" max="${max}" step="${step}" value="${value}"
    data-input="${dataInput}" aria-label="${esc(aria)}" style="--range-value:${percentage.toFixed(1)}%">`;
}

export function transportHTML(app, { showShuffle = true } = {}) {
  const player = app.player;
  const track = player.currentTrack;
  const progress = Math.max(0, Math.min(1, player.progress || 0));
  const currentTime = player.elapsed || 0;
  const duration = track?.duration || 0;
  const incoming = player.incoming;
  return `<div class="transport">
    <div class="transport-controls">
      ${showShuffle ? `<button data-action="shuffle" class="${player.shuffle ? 'toggle-on' : 'toggle-off'}" title="Shuffle ${player.shuffle ? 'on' : 'off'}">${icon('shuffle', 16)}</button>` : ''}
      <button data-action="previous" title="Previous">${icon('backwardFill', 17)}</button>
      <button data-action="play-pause" class="play-button" title="Play / Pause (Ctrl+K)">${icon(player.isPlaying ? 'pause' : 'play', 23)}</button>
      <button data-action="next" title="Next">${icon('forwardFill', 17)}</button>
      <button data-action="repeat" class="${player.repeatMode === 'off' ? 'toggle-off' : 'toggle-on'}" title="${player.repeatMode === 'one' ? 'Repeat one' : player.repeatMode === 'all' ? 'Repeat all' : 'Repeat off'}">
        ${icon(player.repeatMode === 'one' ? 'repeat1' : 'repeat', 16)}
      </button>
    </div>
    <div class="transport-progress">
      <span class="time-label" data-elapsed>${formatTime(currentTime)}</span>
      <div class="seek ${player.isCrossfading ? 'crossfading' : ''}" data-seek title="Seek">
        <div class="seek-track"><div class="seek-fill" data-seek-fill style="width:${(progress * 100).toFixed(2)}%"></div></div>
        <div class="seek-marker" data-seek-marker style="left:clamp(0px, calc(${(progress * 100).toFixed(2)}% - 9px), calc(100% - 18px))">${icon('play', 16)}</div>
      </div>
      <span class="time-label right" data-duration>${formatTime(duration)}</span>
    </div>
  </div>`;
}

export function nowPlayingHTML(app) {
  const player = app.player;
  const track = player.currentTrack;
  const incoming = player.incoming;
  const title = incoming ? `↔ ${incoming.title}` : (track?.title || 'Nothing playing');
  const artist = incoming ? `crossfading · ${incoming.artist}` : (track?.artist || 'Add a folder or playlist to begin');
  const isError = /couldn.t|unavailable|failed/i.test(player.status || '');
  const showStatus = isError || player.isCrossfading;
  let sourceName = app.state.settings['Fader.playingSourceName'] || '';
  if (!sourceName && player.isFolderPlayback) {
    const route = app.state.route;
    if (route.kind === 'folder') sourceName = String(route.path || '').split(/[\\/]/).filter(Boolean).pop() || 'Music Folder';
    else if (route.kind === 'playlist') sourceName = app.state.library.playlists.find((item) => item.id === route.id)?.name || 'Playlist';
    else sourceName = 'Music Folder';
  }
  const isFinder = player.isFinderPlayback;
  const showSource = track && (isFinder || sourceName);
  const art = track ? artworkHTML(track, app.state.mediaBase, 'now-art') : `<div class="now-art">${icon('musicNote', 38)}</div>`;
  return `<div class="now-playing">
    ${art}
    <div class="now-meta">
      <div class="now-title" title="${esc(title)}">${esc(title)}</div>
      <div class="now-artist" title="${esc(artist)}">${esc(artist)}</div>
      ${showStatus ? `<div class="now-status ${isError ? 'error' : ''}">${isError ? icon('warning', 11) : `<span class="wave">${icon('waveform', 12)}</span>`} ${esc(player.status)}</div>` : ''}
      ${track && !isFinder ? `<button class="go-to-playing" data-action="go-playing">${icon('scope', 12)} Go to Playing</button>` : ''}
      ${showSource ? `<div class="now-source">${isFinder ? 'Opened from Finder' : `Playing from: ${esc(sourceName)}`}</div>` : ''}
    </div>
  </div>`;
}

export function audioControlsHTML(app) {
  const player = app.player;
  const percent = Math.round(Math.max(0, Math.min(1, player.volume)) * 100);
  const speaker = player.isMuted || player.volume === 0 ? 'speakerSlash' : 'speaker3';
  return `<div class="audio-controls">
    <div class="label">Crossfade</div>
    <div>${rangeHTML(player.crossfade, 0, 10, 0.5, 'crossfade', 'Crossfade seconds')}</div>
    <div class="value">${player.crossfade.toFixed(1)} s</div>
    <button class="volume-button ${player.isMuted ? 'muted' : ''}" data-action="mute" title="${player.isMuted ? 'Unmute' : 'Mute'}">
      <span class="halo"></span>${icon(speaker, 20)}
    </button>
    <div>${volumeSliderHTML(player.volume, { dataInput: 'player-volume' })}</div>
    <div class="value">${percent}%</div>
  </div>`;
}

export function radioBadgeFor(app) {
  const radio = app.radio;
  if (radio.status === 'playing' || radio.status === 'buffering' || radio.status === 'connecting' || radio.status === 'reconnecting') {
    return liveBadge(radio.status === 'playing');
  }
  return '';
}

export function radioBarsHTML(app) {
  const radio = app.radio;
  const station = radio.station;
  if (!station) {
    return `<div class="radio-bar">
      ${icon('radioWaves', 18)}
      <div class="station-meta">
        <div class="station-name">No station selected</div>
        <div class="station-detail">Browse stations or pick a favorite.</div>
      </div>
      <div class="flex-spacer"></div>
      <button class="text-button accent" data-action="radio-open">${icon('arrowUpRight', 13)} Open Radio</button>
    </div>`;
  }
  const status = radio.status;
  const detail = radio.detailLine();
  const busy = status === 'connecting' || status === 'buffering' || status === 'reconnecting';
  return `<div class="radio-bar">
    ${stationLogoHTML(station, app, 'station-logo')}
    <div class="station-meta">
      <div class="station-name"><span>${esc(station.name)}</span>${radioBarsBadge(app)}</div>
      <div class="station-detail ${status === 'error' ? 'error' : ''}">${esc(detail)}</div>
    </div>
    ${busy ? '<span class="spinner"></span>' : ''}
    <div class="flex-spacer"></div>
    <div class="radio-transport">
      <button data-action="radio-previous" title="Previous station" ${radio.canGoPrevious ? '' : 'disabled'}>${icon('backwardFill', 13)}</button>
      <button class="radio-play" data-action="radio-play-pause" title="${radio.isPlaying ? 'Pause radio' : 'Play radio'}">${icon(radio.isPlaying ? 'pause' : 'play', 14)}</button>
      <button data-action="radio-stop" title="Stop radio" ${status === 'idle' ? 'disabled' : ''}>${icon('stop', 11)}</button>
      <button data-action="radio-next" title="Next station" ${radio.canGoNext ? '' : 'disabled'}>${icon('forwardFill', 13)}</button>
    </div>
    <div class="flex-spacer"></div>
    <div class="radio-volume">
      ${icon(radio.volume === 0 ? 'speakerSlash' : 'speaker2', 12)}
      ${rangeHTML(radio.volume, 0, 1, 0.01, 'radio-volume', 'Radio volume')}
      <span class="value">${Math.round(radio.volume * 100)}%</span>
    </div>
    <div style="width:1px;height:24px;background:var(--separator)"></div>
    <button class="text-button accent open-radio" data-action="radio-open">${icon('arrowUpRight', 12)} Open Radio</button>
  </div>`;
}

function radioBarsBadge(app) {
  const radio = app.radio;
  if (radio.isPlaying || radio.status === 'buffering' || radio.status === 'connecting' || radio.status === 'reconnecting') {
    return liveBadge(radio.isPlaying);
  }
  return '';
}

export function emptyStateHTML({ iconName = 'musicNote', title = '', message = '', action = null }) {
  return `<div class="empty-state">
    <span class="empty-icon">${icon(iconName, 40)}</span>
    <h3>${esc(title)}</h3>
    ${message ? `<p>${esc(message)}</p>` : ''}
    ${action ? `<button class="button primary" data-action="${action.action}">${action.icon ? icon(action.icon, 14) : ''} ${esc(action.label)}</button>` : ''}
  </div>`;
}

export function stationMiniCardHTML(app, station) {
  return `<div class="station-mini-card" data-action="radio-station-open" data-station-id="${esc(station.id)}">
    ${stationLogoHTML(station, app, 'station-logo')}
    <div class="station-mini-meta">
      <div class="station-mini-name">${esc(station.name)}</div>
      <div class="station-mini-sub">${esc(station.subtitle || 'Radio')}</div>
    </div>
    <button class="row-btn accent" data-action="radio-play-station" data-station-id="${esc(station.id)}" title="Play ${esc(station.name)}">${icon('playCircle', 14)}</button>
  </div>`;
}

export function checkboxRowHTML() { return ''; }

export function stationRowHTML(app, station, {
  isCurrent = false, isPlaying = false, isFavorite = false, showsQuality = false,
  compact = false, showsFavoriteButton = true,
} = {}) {
  const inspected = app.state.radioInspector?.id === station.id;
  const parts = [];
  if (station.countryName) parts.push(station.countryName);
  if (station.genreLabel) parts.push(station.genreLabel);
  if (showsQuality && station.qualityLabel) parts.push(station.qualityLabel);
  return `<div class="radio-row ${compact ? 'compact' : ''} ${isCurrent ? 'current' : ''} ${inspected ? 'inspected' : ''}"
      data-action="radio-station-open" data-station-id="${esc(station.id)}">
    ${stationLogoHTML(station, app, 'station-logo')}
    <div class="station-meta">
      <div class="station-name">${esc(station.name)}</div>
      ${parts.length ? `<div class="station-subtitle">${esc(parts.join(' · '))}</div>` : ''}
    </div>
    ${isCurrent && isPlaying ? `<span class="wave-icon" title="Playing">${icon('waveform', 13)}</span>` : ''}
    <div class="station-actions">
      ${showsFavoriteButton ? `<button class="row-btn ${isFavorite ? 'danger' : ''}" data-action="radio-favorite" data-station-id="${esc(station.id)}" title="${isFavorite ? 'Remove from favorites' : 'Add to favorites'}">${icon(isFavorite ? 'heartFill' : 'heart', 13)}</button>` : ''}
      <button class="row-btn accent" data-action="radio-play-station" data-station-id="${esc(station.id)}" title="${isCurrent && isPlaying ? 'Pause radio' : 'Play station'}">${icon(isCurrent && isPlaying ? 'pauseCircle' : 'playCircle', 18)}</button>
    </div>
  </div>`;
}

export function iconButton(action, iconName, title, { className = '', data = '' } = {}) {
  return `<button class="icon-button ${className}" data-action="${action}" ${data} title="${esc(title)}" aria-label="${esc(title)}">${icon(iconName, 16)}</button>`;
}

export function durationFor(track) {
  return durationText(track?.duration);
}

export function resolveClientUrl(mediaBase, pathValue) {
  return absoluteServerUrl(mediaBase, pathValue);
}
