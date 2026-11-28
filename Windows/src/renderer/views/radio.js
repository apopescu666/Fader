'use strict';

import { icon } from '../icons.js';
import {
  emptyStateHTML, esc, liveBadge, sourceToggleHTML, stationLogoHTML, stationMiniCardHTML,
  stationRowHTML, volumeSliderHTML, rangeHTML,
} from './components.js';
import {
  specKey, specTitle, specIsLocal, specSupportsPaging, titleCase,
} from '../radio-utils.js';
import { regionFlag, fold } from '../utils.js';

function isStationPlaying(app, station) {
  return app.radio.station?.id === station.id && app.radio.isPlaying;
}

function isStationCurrent(app, station) {
  return app.radio.station?.id === station.id;
}

function sortLabel(sort) {
  return sort === 'name' ? 'Name' : (sort === 'bitrate' ? 'Bitrate' : 'Popularity');
}

function searchPlaceholder(spec) {
  switch (spec.kind) {
    case 'country': return `Search all ${spec.name || ''} stations`;
    case 'genre': return `Search all ${spec.tag || ''} stations`;
    case 'popular':
    case 'search': return 'Search all stations';
    default: return 'Filter this list';
  }
}

function countText(app, spec, list) {
  if (specIsLocal(spec)) {
    const source = localStations(app, spec);
    const visible = filterLocal(source, list.searchText);
    return `${visible.length} station${visible.length === 1 ? '' : 's'}`;
  }
  const count = list.stations.length;
  if (list.loading && count === 0) return 'Searching…';
  return `${count}${list.hasMore ? '+' : ''} station${count === 1 ? '' : 's'}`;
}

function localStations(app, spec) {
  switch (spec.kind) {
    case 'favorites': return app.radio.favorites;
    case 'recent': return app.radio.recent;
    case 'custom': return app.radio.custom;
    default: return [];
  }
}

function filterLocal(stations, query) {
  const text = String(query || '').trim();
  if (!text) return stations;
  const q = fold(text);
  return stations.filter((station) =>
    fold(station.name).includes(q)
    || fold(station.countryName).includes(q)
    || station.tags.some((tag) => fold(tag).includes(q)));
}

export function visibleStations(app, spec) {
  const list = app.radioListState(spec);
  if (specIsLocal(spec)) return filterLocal(localStations(app, spec), list.searchText);
  return list.stations;
}

export function radioHomeHTML(app) {
  const radio = app.radio;
  const facets = app.state.facets;
  app.ensureFacets();
  const facetPanel = (kind, title, iconName, source) => {
    const items = source.filter((facet) => kind !== 'countries' || facet.code).slice(0, 12);
    return `<div class="radio-facet-panel">
      <div class="radio-facet-header">${icon(iconName, 11)} ${title}<span style="flex:1"></span></div>
      ${facets.loading && !items.length ? `<div class="busy-bar" style="padding:1px 0"><span class="spinner"></span> Loading…</div>` : ''}
      ${!facets.loading && !items.length ? '<span style="font-size:10.5px;color:var(--tertiary)">Nothing to show</span>' : ''}
      ${items.length ? `<div class="radio-facet-grid">${items.map((facet) => `
        <button class="facet-chip" data-action="${kind === 'countries' ? 'radio-country' : 'radio-genre'}"
          ${kind === 'countries' ? `data-code="${esc(facet.code)}" data-name="${esc(facet.name)}"` : `data-tag="${esc(facet.name)}"`}
          title="${esc(facet.name)} · ${facet.count} stations">
          <span class="facet-name">${esc(facet.name)}</span><span class="facet-count">${facet.count || ''}</span>
        </button>`).join('')}</div>` : ''}
      ${source.length ? `<button class="radio-link" data-action="radio-facets" data-facet="${kind}">Show all ${icon('arrowRight', 10)}</button>` : ''}
    </div>`;
  };
  return `<div class="radio-home">
    <div class="radio-home-inner">
      <div class="radio-home-header">
        <div>
          <div class="radio-home-title">Radio</div>
          <div class="radio-home-subtitle">Live stations, logos and real-time track info</div>
        </div>
        <span class="spacer"></span>
        <button class="button small" data-action="add-station">${icon('plus', 13)} Add Station</button>
      </div>
      <div class="radio-search-field">
        ${icon('search', 14)}
        <input type="text" data-input="radio-home-search" data-submit="radio-home-search" placeholder="Search stations by name" value="${esc(app.state.searches.radioHome)}" spellcheck="false" aria-label="Search stations by name">
        ${app.state.searches.radioHome ? `<button class="clear" data-action="clear-radio-home-search">${icon('xmarkCircle', 14)}</button>` : ''}
      </div>
      <div class="radio-section">
        <div class="radio-section-label">Your Radio</div>
        <div class="radio-cards">
          <button class="radio-card" data-action="radio-list" data-spec="favorites">
            <span class="card-icon" style="color:var(--danger)">${icon('heartFill', 16)}</span>
            <span class="card-title">Favorites</span>
            <span class="card-value">${radio.favorites.length ? `${radio.favorites.length} station${radio.favorites.length === 1 ? '' : 's'}` : 'No favorite stations yet'}</span>
          </button>
          <button class="radio-card" data-action="radio-list" data-spec="recent">
            <span class="card-icon" style="color:var(--orange)">${icon('clock', 16)}</span>
            <span class="card-title">Recently Played</span>
            <span class="card-value">${radio.recent.length ? `${radio.recent.length} station${radio.recent.length === 1 ? '' : 's'}` : 'Stations you play appear here'}</span>
          </button>
          <button class="radio-card" data-action="radio-list" data-spec="custom">
            <span class="card-icon" style="color:var(--accent)">${icon('radioWaves', 16)}</span>
            <span class="card-title">My Stations</span>
            <span class="card-value">${radio.custom.length ? `${radio.custom.length} station${radio.custom.length === 1 ? '' : 's'}` : 'Add streams manually'}</span>
          </button>
        </div>
      </div>
      <div class="radio-section">
        <div class="radio-section-label">Discover</div>
        <button class="radio-discover-button" data-action="radio-list" data-spec="popular">
          <span class="flame">${icon('flame', 19)}</span>
          <span class="discover-copy">
            <span class="discover-title">Popular Stations</span>
            <span class="discover-subtitle">Most clicked stations in the directory</span>
          </span>
          ${icon('chevronRight', 13)}
        </button>
        ${facets.error ? `<div class="radio-notice">${icon('warning', 15)}<span>${esc(facets.error)}</span><button class="retry" data-action="reload-facets">Reload</button></div>` : ''}
        <div class="radio-facets">
          ${facetPanel('countries', 'Countries', 'globe', facets.countries)}
          ${facetPanel('genres', 'Genres', 'guitars', facets.genres)}
        </div>
      </div>
      <div class="radio-footer">Stations from radio-browser.info · HTTPS streams only · No account needed</div>
    </div>
  </div>`;
}

export function radioFacetPageHTML(app) {
  const facet = app.state.radioRoute.facet;
  const kind = facet === 'countries' ? 'countries' : 'genres';
  const title = kind === 'countries' ? 'Countries' : 'Genres';
  const source = kind === 'countries' ? app.state.facets.countries : app.state.facets.genres;
  const filtered = kind === 'countries' ? source.filter((item) => item.code) : source;
  const query = app.state.searches.facets;
  const visible = filterLocal(filtered.map((item) => ({
    ...item,
    name: item.name,
    countryName: '',
    tags: [],
  })), query);
  const loading = app.state.facets.loading;
  const error = app.state.facets.error;
  return `<div class="page">
    <div class="radio-page-header">
      <div class="radio-page-top">
        <button class="icon-button" data-action="radio-back" title="Back to Radio">${icon('chevronLeft', 15)}</button>
        ${icon(kind === 'countries' ? 'globe' : 'guitars', 13)}
        <div class="radio-page-heading">
          <div class="radio-page-title">${title}</div>
          <div class="radio-page-count" data-facet-count>${loading ? 'Loading…' : `${visible.length} ${visible.length === 1 ? 'entry' : 'entries'}`}</div>
        </div>
        <button class="icon-button" data-action="reload-facets" title="Reload from the directory" ${loading ? 'disabled' : ''}>${icon('arrowClockwise', 14)}</button>
      </div>
      <div class="radio-search-field" style="margin:0">
        ${icon('search', 13)}
        <input type="text" data-input="facet-search" value="${esc(query)}" placeholder="${kind === 'countries' ? 'Filter countries' : 'Filter genres'}" spellcheck="false">
        ${query ? `<button class="clear" data-action="clear-facet-search">${icon('xmarkCircle', 13)}</button>` : ''}
      </div>
    </div>
    <div style="height:1px;background:var(--separator)"></div>
    ${loading && !source.length ? '<div class="empty-state"><span class="spinner"></span><p>Loading…</p></div>' : `
      <div class="radio-facet-page-list" id="facet-list">
        ${error ? `<div class="radio-notice">${icon('warning', 15)}<span>${esc(error)}</span><button class="retry" data-action="reload-facets">Try Again</button></div>` : ''}
        ${visible.length ? visible.map((item) => `
          <div class="facet-row" data-action="${kind === 'countries' ? 'radio-country' : 'radio-genre'}"
            ${kind === 'countries' ? `data-code="${esc(item.code)}" data-name="${esc(item.name)}"` : `data-tag="${esc(item.name)}"`}>
            ${kind === 'countries' ? `<span class="facet-flag">${regionFlag(item.code)}</span>` : `<span class="facet-flag" style="font-size:13px;color:var(--secondary)">${icon('musicNote', 13)}</span>`}
            <span class="facet-name">${esc(item.name)}</span>
            <span class="facet-count">${item.count ? `${item.count} stations` : ''}</span>
            <span class="facet-chevron">${icon('chevronRight', 11)}</span>
          </div>`).join('') : emptyStateHTML({
            iconName: kind === 'countries' ? 'globe' : 'guitars',
            title: query ? 'No match' : 'Nothing to show',
            message: query ? `No ${title.toLowerCase()} match “${query}”.` : 'The directory returned an empty list.',
          })}
      </div>`}
  </div>`;
}

export function radioListBodyHTML(app, spec, list) {
  const stations = visibleStations(app, spec);
  const favoriteIds = new Set(app.radio.favorites.map((station) => station.id));
  if (list.loading && !stations.length) {
    return `<div class="empty-state"><span class="spinner"></span><p>Loading stations…</p></div>`;
  }
  if (list.error && !stations.length) {
    return `<div class="radio-notice">${icon('warning', 15)}<span>${esc(list.error)}</span><button class="retry" data-action="radio-retry">Try Again</button></div>`;
  }
  if (!stations.length) {
    let title = 'No stations available';
    let message = 'The directory returned an empty list. Try again later.';
    let action = null;
    if (spec.kind === 'favorites') {
      title = 'No favorite stations yet';
      message = 'Tap the heart on any station to keep it here.';
      action = { action: 'radio-home', label: 'Discover Stations' };
    } else if (spec.kind === 'recent') {
      title = 'Nothing played yet';
      message = 'Stations you play are listed here, newest first.';
    } else if (spec.kind === 'custom') {
      title = 'No custom stations';
      message = 'Add a stream URL that is not in the directory.';
      action = { action: 'add-station', label: 'Add Station' };
    } else if (spec.kind === 'search' && !list.appliedSearch) {
      title = 'Search all stations';
      message = 'Type a station name to search the entire directory.';
    } else if (spec.kind === 'search' || (spec.kind === 'popular' && list.appliedSearch)) {
      title = 'No stations found';
      message = list.appliedSearch ? `Nothing matched “${list.appliedSearch}”. Try another name.` : 'Type a station name to search the entire directory.';
    }
    return emptyStateHTML({ iconName: 'radioWaves', title, message, action });
  }
  return `<div class="radio-list" id="radio-list-body">
    ${list.error ? `<div class="radio-notice">${icon('warning', 15)}<span>${esc(list.error)}</span><button class="retry" data-action="radio-retry">Try Again</button></div>` : ''}
    ${stations.map((station) => stationRowHTML(app, station, {
      isCurrent: isStationCurrent(app, station),
      isPlaying: isStationPlaying(app, station),
      isFavorite: favoriteIds.has(station.id),
      showsQuality: true,
    })).join('')}
    <div class="radio-list-footer">
      ${list.hasMore ? `<button class="button small" data-action="radio-load-more" ${list.loadingMore ? 'disabled' : ''}>${list.loadingMore ? 'Loading more…' : 'Load More'}</button>` : ''}
    </div>
  </div>`;
}

export function radioListPageHTML(app) {
  const spec = app.state.radioRoute.spec;
  const list = app.radioListState(spec);
  app.ensureRadioList(spec, list);
  const local = specIsLocal(spec);
  const pageable = specSupportsPaging(spec) || (spec.kind === 'popular' && list.appliedSearch);
  const showSort = pageable || spec.kind === 'popular';
  const clearRecent = spec.kind === 'recent' && app.radio.recent.length;
  const clearFavorites = spec.kind === 'favorites' && app.radio.favorites.length;
  const addCustom = spec.kind === 'custom';
  const displayTitle = spec.kind === 'search'
    ? (list.appliedSearch?.trim() ? `Search: ${list.appliedSearch}` : 'Search Stations')
    : (spec.kind === 'popular' && list.appliedSearch ? `Search: ${list.appliedSearch}` : specTitle(spec));
  return `<div class="page">
    <div class="radio-page-header">
      <div class="radio-page-top">
        <button class="icon-button" data-action="radio-back" title="Back to Radio">${icon('chevronLeft', 15)}</button>
        <div class="radio-page-heading">
          <div class="radio-page-title" data-radio-title>${esc(displayTitle)}</div>
          <div class="radio-page-count" data-radio-count>${countText(app, spec, list)}</div>
        </div>
        <span class="spacer" style="flex:1"></span>
        ${clearRecent ? `<button class="text-button danger" data-action="radio-clear-recent">${icon('trash', 12)} Clear</button>` : ''}
        ${clearFavorites ? `<button class="text-button danger" data-action="radio-clear-favorites">${icon('trash', 12)} Clear</button>` : ''}
        ${addCustom ? `<button class="text-button accent" data-action="add-station">${icon('plus', 12)} Add</button>` : ''}
        ${showSort ? `<button class="text-button" data-action="radio-sort-menu">${icon('slider', 12)} ${sortLabel(list.sort)}</button>` : ''}
      </div>
      <div class="radio-search-field" style="margin:0">
        ${icon('search', 13)}
        <input type="text" data-input="radio-list-search" value="${esc(list.searchText)}" placeholder="${esc(searchPlaceholder(spec))}" spellcheck="false" aria-label="${esc(searchPlaceholder(spec))}">
        ${list.searchText ? `<button class="clear" data-action="clear-radio-search">${icon('xmarkCircle', 13)}</button>` : ''}
        ${list.loading && list.stations.length ? '<span class="spinner"></span>' : ''}
      </div>
    </div>
    <div style="height:1px;background:var(--separator)"></div>
    ${radioListBodyHTML(app, spec, list)}
  </div>`;
}

export function radioStationPageHTML(app) {
  const routeStation = app.state.radioRoute.station;
  const current = app.radio.station?.id === routeStation.id;
  const station = current ? (app.radio.station || routeStation) : routeStation;
  const radio = app.radio;
  const isPlaying = current && radio.isPlaying;
  const wide = (app.layout?.centerWidth || 700) > 720;
  app.loadMoreStations(station);
  const moreEntry = app.state.radioMore.get(station.id);
  const more = (moreEntry?.stations || []).filter((item) => item.id !== station.id).slice(0, 3);
  const recent = radio.recent.filter((item) => item.id !== station.id && item.isPlayable !== false).slice(0, 3);
  const facts = [];
  if (station.countryName) facts.push(['Country', station.countryName]);
  if (station.genreLabel) facts.push(['Genre', station.genreLabel]);
  if (station.codec) facts.push(['Codec', station.codec]);
  if (station.bitrateKbps > 0) facts.push(['Bitrate', `${station.bitrateKbps} kbps`]);
  if (station.languages?.length) facts.push(['Languages', station.languages.slice(0, 2).join(', ')]);
  const half = Math.ceil(facts.length / 2);
  const factColumns = [facts.slice(0, half), facts.slice(half)];
  const homepage = /^https:\/\//i.test(station.homepage || '') ? station.homepage : null;
  const nowTitle = current && radio.status !== 'idle'
    ? (radio.title || (radio.status === 'playing' ? 'Live stream' : radio.statusText))
    : 'Live radio · no seeking';
  const nowSub = current && radio.status !== 'idle'
    ? (radio.artist && radio.artist !== radio.title ? radio.artist : (station.subtitle ? `${station.subtitle} · live stream` : 'Live stream'))
    : 'Press play to listen to this station.';
  const volumePercent = Math.round(radio.volume * 100);
  return `<div class="station-page">
    <div class="station-page-scroll" id="station-page-scroll">
      <div class="station-page-inner">
        <div class="station-topbar">
          <button class="text-button" data-action="radio-back">${icon('chevronLeft', 12)} Back</button>
          <span class="spacer"></span>
          <button class="button small" data-action="radio-favorite-page" title="${radio.isFavorite(station) ? 'Remove from favorites' : 'Add to favorites'}" style="${radio.isFavorite(station) ? 'color:var(--danger)' : ''}">
            ${icon(radio.isFavorite(station) ? 'heartFill' : 'heart', 13)} ${radio.isFavorite(station) ? 'Favorited' : 'Favorite'}
          </button>
          <button class="icon-button" data-action="radio-station-menu" title="Station actions">${icon('ellipsis', 16)}</button>
        </div>
        <div class="station-layout ${wide ? '' : 'narrow'}">
          <div class="station-identity">
            ${stationLogoHTML(station, app, 'station-logo')}
            <div class="station-name">${esc(station.name)}</div>
            ${station.subtitle ? `<div class="station-subtitle">${esc(station.subtitle)}</div>` : ''}
            <div class="station-badges">
              ${liveBadge(isPlaying)}
              ${station.qualityLabel ? `<span class="quality-badge">${esc(station.qualityLabel)}</span>` : ''}
            </div>
          </div>
          <div class="station-details">
            <div class="now-label">NOW PLAYING</div>
            <div class="now-track" data-radio-now-title>${esc(nowTitle)}</div>
            <div class="now-sub" data-radio-now-sub>${esc(nowSub)}</div>
            ${current && radio.error ? `<div class="radio-notice" style="margin:8px 0 0">${icon('warning', 14)}<span>${esc(radio.error)}</span><button class="retry" data-action="radio-retry">Retry</button></div>` : ''}
            <div class="station-transport">
              ${current ? `
                <button class="row-btn" data-action="radio-previous" title="Previous station" ${radio.canGoPrevious ? '' : 'disabled'}>${icon('backwardFill', 13)}</button>
                <button class="station-play" data-action="radio-play-pause" title="${isPlaying ? 'Pause radio' : 'Play radio'}">${icon(isPlaying ? 'pause' : 'play', 16)}</button>
                <button class="row-btn" data-action="radio-stop" title="Stop radio" ${radio.status === 'idle' ? 'disabled' : ''}>${icon('stop', 12)}</button>
                <button class="row-btn" data-action="radio-next" title="Next station" ${radio.canGoNext ? '' : 'disabled'}>${icon('forwardFill', 13)}</button>
              ` : `
                <button class="button primary" data-action="radio-play-page" style="height:32px">${icon('play', 12)} Play Station</button>
              `}
              <div class="station-volume">
                <button class="row-btn" data-action="radio-mute" title="${radio.volume === 0 ? 'Unmute radio' : 'Mute radio'}">${icon(radio.volume === 0 ? 'speakerSlash' : 'speaker2', 12)}</button>
                ${rangeHTML(radio.volume, 0, 1, 0.01, 'radio-volume', 'Radio volume')}
                <span class="value">${volumePercent}%</span>
              </div>
            </div>
            <div class="station-divider"></div>
            ${facts.length ? `<div class="facts-grid">${factColumns.map((column) => `<div class="fact-column">${column.map(([label, value]) => `<div class="fact-row"><span class="fact-label">${esc(label)}</span><span class="fact-value" title="${esc(value)}">${esc(value)}</span></div>`).join('')}</div>`).join('')}</div>` : ''}
            ${homepage ? `<button class="homepage-link" data-action="open-homepage" data-url="${esc(homepage)}">${icon('link', 10)} ${esc(new URL(homepage).host)} ${icon('arrowUpRight', 8)}</button>` : ''}
            ${recent.length ? `<div class="station-section">
              <div class="station-section-header">
                <span class="station-section-title">YOU ALSO PLAYED</span>
                <button class="station-section-action" data-action="radio-list" data-spec="recent">All recently played →</button>
              </div>
              <div class="station-cards">${recent.map((item) => stationMiniCardHTML(app, item)).join('')}</div>
            </div>` : ''}
            ${more.length ? `<div class="station-section">
              <div class="station-section-header">
                <span class="station-section-title">MORE FROM ${esc((station.countryName || 'RADIO').toUpperCase())}</span>
                ${station.countryCode ? `<button class="station-section-action" data-action="radio-country" data-code="${esc(station.countryCode)}" data-name="${esc(station.countryName)}">All ${esc(station.countryName)} stations →</button>` : ''}
              </div>
              <div class="station-cards">${more.map((item) => stationMiniCardHTML(app, item)).join('')}</div>
            </div>` : ''}
          </div>
        </div>
        ${station.description ? `<div class="station-description">${esc(station.description)}</div>` : ''}
      </div>
    </div>
  </div>`;
}

export function radioCenterHTML(app) {
  const route = app.state.radioRoute;
  switch (route.kind) {
    case 'facets': return radioFacetPageHTML(app);
    case 'list': return radioListPageHTML(app);
    case 'station': return radioStationPageHTML(app);
    default: return radioHomeHTML(app);
  }
}

export function radioUpNextHTML(app) {
  const radio = app.radio;
  const source = radio.activeList?.stations?.length ? radio.activeList.stations : radio.favorites;
  const seen = new Set();
  const all = source.filter((station) => {
    if (seen.has(station.id)) return false;
    seen.add(station.id);
    return true;
  });
  const query = app.state.searches.upnext;
  const visible = filterLocal(all, query);
  const count = visible.length;
  return `<div class="panel-body" style="background:color-mix(in srgb,var(--sidebar) 38%,var(--card))">
    <div class="panel-header">
      <span class="spacer"></span>
      <span class="panel-title" style="padding-left:0">Up Next</span>
      <button class="icon-button" data-action="radio-upnext-help" title="The station list that Next/Previous follow. Music queue is paused.">${icon('info', 14)}</button>
    </div>
    <div style="display:flex;justify-content:center;padding-bottom:8px">${sourceToggleHTML(app, { compact: true })}</div>
    <div class="panel-search-row">
      <div class="search-box" style="height:28px">
        ${icon('search', 11)}
        <input type="text" data-input="upnext-search" value="${esc(query)}" placeholder="Filter stations" aria-label="Filter stations" spellcheck="false">
        ${query ? `<button class="clear" data-action="clear-upnext-search">${icon('xmarkCircle', 13)}</button>` : ''}
      </div>
      <span class="count-label" style="font-size:9px">${count} station${count === 1 ? '' : 's'}</span>
    </div>
    <div class="panel-list" id="upnext-list">
      ${visible.length ? visible.map((station) => stationRowHTML(app, station, {
        isCurrent: radio.station?.id === station.id,
        isPlaying: radio.isPlaying && radio.station?.id === station.id,
        isFavorite: radio.isFavorite(station),
        compact: true,
        showsFavoriteButton: false,
      })).join('') : `<div class="empty-state" style="min-height:180px">
        <span class="empty-icon">${icon('radioWaves', 30)}</span>
        <h3>${radio.favorites.length ? 'No match' : 'No radio stations yet'}</h3>
        <p>${radio.favorites.length ? `Nothing matches “${esc(query)}”.` : 'Play a station and its list appears here.'}</p>
        ${radio.favorites.length ? '' : `<button class="button primary small" data-action="radio-home">Open Radio</button>`}
      </div>`}
    </div>
    <div class="panel-assist">
      <strong>${app.player.isPlaying ? 'Music is still playing' : 'Music queue is paused'}</strong>
      ${app.player.isPlaying
        ? 'Choose a station to switch the audio source.'
        : (app.player.queue.length ? `${app.player.queue.length} songs are waiting. Radio plays alone.` : 'Radio plays alone.')}
      <br><button class="accent-link" data-action="radio-show-music">Show music queue</button>
    </div>
  </div>`;
}

export function radioInspectorHTML(app) {
  const station = app.state.radioInspector;
  if (!station) return '';
  const current = app.radio.station?.id === station.id;
  const details = current ? (app.radio.station || station) : station;
  const isPlaying = current && app.radio.isPlaying;
  const facts = [
    ['Country', details.countryName],
    ['Genre', details.genreLabel],
    ['Codec', details.codec],
    ['Bitrate', details.bitrateKbps > 0 ? `${details.bitrateKbps} kbps` : ''],
  ].filter(([, value]) => value);
  return `<div class="inspector">
    <div class="inspector-header">
      <span class="inspector-kicker">STATION</span>
      <button class="icon-button" data-action="radio-inspector-close" title="Close station details">${icon('xmark', 13)}</button>
    </div>
    <div class="inspector-scroll">
      <div class="inspector-body">
        ${stationLogoHTML(details, app, 'station-logo')}
        <div class="inspector-name">${esc(details.name)}</div>
        ${details.subtitle ? `<div class="inspector-sub">${esc(details.subtitle)}</div>` : ''}
        <div class="station-badges">${liveBadge(isPlaying)}${details.qualityLabel ? `<span class="quality-badge">${esc(details.qualityLabel)}</span>` : ''}</div>
        <div class="inspector-now">
          ${current && app.radio.status !== 'idle' ? `
            <div class="title">${esc(app.radio.title || (app.radio.status === 'playing' ? 'Live stream' : app.radio.statusText))}</div>
            ${app.radio.artist ? `<div class="sub">${esc(app.radio.artist)}</div>` : ''}
            ${app.radio.error ? `<div class="sub" style="color:var(--orange)">${esc(app.radio.error)}</div>` : ''}
          ` : `<div class="title" style="font-weight:400;color:var(--secondary)">${esc(current ? app.radio.statusText : 'Not playing')}</div>`}
        </div>
        <div class="inspector-transport">
          ${current ? `
            <button class="row-btn" data-action="radio-previous" title="Previous" ${app.radio.canGoPrevious ? '' : 'disabled'}>${icon('backwardFill', 11)}</button>
            <button class="station-play" data-action="radio-play-pause" title="${isPlaying ? 'Pause' : 'Play'}">${icon(isPlaying ? 'pause' : 'play', 14)}</button>
            <button class="row-btn" data-action="radio-stop" title="Stop" ${app.radio.status === 'idle' ? 'disabled' : ''}>${icon('stop', 10)}</button>
            <button class="row-btn" data-action="radio-next" title="Next" ${app.radio.canGoNext ? '' : 'disabled'}>${icon('forwardFill', 11)}</button>
          ` : `<button class="button primary small" data-action="radio-play-inspector">${icon('play', 11)} Play Station</button>`}
        </div>
        <div class="inspector-buttons">
          <button class="button small" data-action="radio-favorite-inspector" style="${app.radio.isFavorite(details) ? 'color:var(--danger)' : ''}">${icon(app.radio.isFavorite(details) ? 'heartFill' : 'heart', 12)} ${app.radio.isFavorite(details) ? 'Favorite' : 'Add Favorite'}</button>
          <button class="button small" data-action="radio-full-page">${icon('arrowUpRight', 12)} Full page</button>
        </div>
        <div class="inspector-facts">
          ${facts.map(([label, value]) => `<div class="fact-row"><span class="fact-label">${esc(label)}</span><span class="fact-value">${esc(value)}</span></div>`).join('')}
        </div>
      </div>
    </div>
  </div>`;
}

export function refreshRadioListBody(app) {
  const route = app.state.radioRoute;
  if (route.kind !== 'list') return;
  const spec = route.spec;
  const list = app.radioListState(spec);
  const container = document.getElementById('radio-list-body');
  const wrapper = document.querySelector('.radio-list');
  const html = radioListBodyHTML(app, spec, list);
  if (!container && !wrapper) {
    // The list page was rendering its initial loading state. Rebuild the page
    // once the data is available.
    if (app.state.view.radioOpen && app.state.radioRoute.kind === 'list') {
      app.renderCenter({ preserveScroll: false });
    }
    return;
  }
  if (container) {
    const scrollTop = container.scrollTop;
    const parent = container.parentElement;
    const temp = document.createElement('div');
    temp.innerHTML = html;
    const next = temp.firstElementChild;
    container.replaceWith(next);
    next.scrollTop = scrollTop;
  } else if (wrapper) {
    const temp = document.createElement('div');
    temp.innerHTML = html;
    wrapper.replaceWith(temp.firstElementChild);
  }
  const count = document.querySelector('[data-radio-count]');
  if (count) count.textContent = countText(app, spec, list);
  const title = document.querySelector('[data-radio-title]');
  if (title) {
    if (spec.kind === 'search') title.textContent = list.appliedSearch?.trim() ? `Search: ${list.appliedSearch}` : 'Search Stations';
    else if (spec.kind === 'popular' && list.appliedSearch) title.textContent = `Search: ${list.appliedSearch}`;
    else title.textContent = specTitle(spec);
  }
}

export function refreshFacetList(app) {
  const route = app.state.radioRoute;
  if (route.kind !== 'facets') return;
  const current = document.getElementById('facet-list');
  if (!current) return;
  const scrollTop = current.scrollTop;
  const temp = document.createElement('div');
  temp.innerHTML = radioFacetPageHTML(app);
  const next = temp.querySelector('#facet-list');
  if (next) {
    current.replaceWith(next);
    next.scrollTop = scrollTop;
  }
  const count = document.querySelector('[data-facet-count]');
  if (count) count.textContent = count.textContent;
}
