'use strict';

import { Player } from './player.js';
import { RadioController } from './radio.js';
import { icon } from './icons.js';
import {
  clamp, debounce, encodeTrackPaths, escapeHTML as esc, fold, formatCount,
  formatTime, mediaUrl,
} from './utils.js';
import {
  filterByQuery, playlistEntries as buildPlaylistEntries, queuePanelHTML,
  panelListHTML, centerHTML, centerListHTML, pageCountText, sourceName,
  trackRowHTML,
} from './views/music.js';
import {
  toolbarHTML, sidebarHTML, bottomBarHTML, liteHTML,
} from './views/shell.js';
import { renderModal } from './views/modals.js';
import {
  radioCenterHTML, radioListBodyHTML, visibleStations, refreshRadioListBody,
  radioListPageHTML, radioUpNextHTML, radioInspectorHTML,
} from './views/radio.js';
import {
  emptyListState, specKey, specTitle, specOrigin, specIsLocal, specSupportsPaging,
  routeToStorage, storageToRoute,
} from './radio-utils.js';

const api = window.fader;

const state = {
  info: null,
  settings: {},
  mediaBase: '',
  ready: false,
  lite: false,
  route: { kind: 'queue' },
  radioRoute: { kind: 'home' },
  radioHistory: [],
  radioInspector: null,
  view: { mode: 'music', radioOpen: false },
  globalSearchText: '',
  globalSearchActive: false,
  searchResult: null,
  searchError: null,
  searchBusy: false,
  searches: {
    queue: '', folder: '', playlist: '', panel: '', upnext: '', radioHome: '',
    facets: '', radioList: '',
  },
  selection: {
    queue: new Set(), folder: new Set(), playlist: new Set(), global: new Set(),
  },
  anchors: { queue: null, folder: null, playlist: null, global: null },
  library: {
    folders: [],
    playlists: [],
    index: [],
    folderTracks: [],
    folderCache: new Map(),
    folderLoading: new Map(),
    folderError: new Map(),
    trackInfo: new Map(),
    playlistMetadataPending: new Set(),
  },
  playlistBusy: new Set(),
  queuePanelMode: 0,
  panelHelp: false,
  radioLists: new Map(),
  facets: { countries: [], genres: [], loading: false, error: null, loaded: false },
  radioMore: new Map(),
  logos: new Map(),
  logoPending: new Map(),
  modal: null,
  layout: { centerWidth: 700, compactBottom: false, sidebarWidth: 262, queueWidth: 470 },
  pendingTransfer: null,
  startupOpenPaths: [],
  lastFolderError: null,
  toastTimer: null,
};

let player = null;
let radio = null;
let saveSessionDebounced = null;
let saveSettingsDebounced = null;
let searchDebounce = null;
let mountedShell = false;
let centerThresholdWide = null;
let resizeObserver = null;
let booted = false;
let splashHidden = false;

const app = {
  state,
  get player() { return player; },
  get radio() { return radio; },
  get layout() { return state.layout; },
  get searchTotal() { return computeSearchIndex().size; },
  get searchMatches() {
    if (!state.globalSearchActive) return null;
    return state.searchResult ? state.searchResult.count : null;
  },
  get searchBusy() {
    return state.searchBusy;
  },
  get api() { return api; },

  // --------------------------------------------------------------- startup

  async boot() {
    const startup = await api.startup();
    if (startup.__error) throw new Error(startup.message);
    state.info = startup;
    state.mediaBase = startup.mediaBase;
    state.lite = startup.mode === 'lite';
    state.startupOpenPaths = startup.openPaths || [];
    state.settings = await api.getSettings();
    applyTheme();

    saveSettingsDebounced = debounce((entries) => {
      api.patchSettings(entries).catch(() => {});
    }, 140);
    saveSessionDebounced = debounce((snapshot) => {
      api.session.save(snapshot).catch(() => {});
    }, 280);
    searchDebounce = debounce(() => runGlobalSearch(), 250);

    const [playlists, folders, session] = await Promise.all([
      api.playlists.all(),
      api.library.folders(),
      api.session.load(),
    ]);
    state.library.playlists = Array.isArray(playlists) ? playlists : [];
    state.library.folders = (folders || []).map((path) => ({ path, name: folderName(path) }));

    player = new Player({
      mediaBase: state.mediaBase,
      settings: state.settings,
      onChange: (reason) => onPlayerChange(reason),
      onTick: () => onPlayerTick(),
      onPersist: (snapshot) => saveSessionDebounced?.(snapshot),
      onSettings: (entries) => patchSettings(entries),
    });
    radio = new RadioController({
      api: window.fader.radio,
      mediaBase: state.mediaBase,
      settings: state.settings,
      onChange: () => onRadioChange(),
      onStarted: () => onRadioStarted(),
      onUnavailable: () => onRadioUnavailable(),
      onStateChange: () => {},
    });
    await radio.init();

    const savedPosition = Number.isFinite(state.settings['Fader.lastPlaybackPosition'])
      ? state.settings['Fader.lastPlaybackPosition'] : 0;
    const restored = await player.restoreSession(session, savedPosition);
    restoreMusicRoute(restored);
    restoreRadioRoute();
    ensureSourceMetadata();

    state.route = validMusicRoute(state.route) ? state.route : { kind: 'queue' };
    if (state.settings['Fader.lastSource'] === 'radio') {
      state.view.mode = 'radio';
    } else {
      state.view.mode = 'music';
    }

    await applyStartupFiles();

    if (state.lite) {
      state.view.mode = 'music';
      renderLite();
    } else {
      // Restore the last source: radio must reopen its saved station/list/home,
      // not silently fall back to the music queue.
      if (state.settings['Fader.lastSource'] === 'radio') {
        state.view.mode = 'radio';
        state.view.radioOpen = true;
      }
      renderFullShell();
      renderAll();
    }
    bindWindowEvents();
    hideSplash();
    state.ready = true;

    if (!state.startupOpenPaths.length && !player.isFinderPlayback) {
      scheduleAutoResume();
    }
    refreshSearchCounts();
    if (state.startupOpenPaths.length) {
      const last = state.startupOpenPaths[state.startupOpenPaths.length - 1];
      if (isAudioPath(last) && state.startupOpenPaths.length === 1) {
        // Single file launches in Lite; it has already been opened.
      }
    }
  },

  // ---------------------------------------------------------------- render

  renderAll(options = {}) {
    if (state.lite) {
      renderLite();
      return;
    }
    if (!mountedShell) renderFullShell();
    renderToolbar();
    renderSidebar();
    renderCenter({ preserveScroll: true });
    renderQueuePanel({ preserveScroll: true });
    renderBottomBar();
    applyLayout();
    if (state.modal) renderModal(app);
  },

  renderCenter,
  renderQueuePanel,
  renderBottomBar,
  renderSidebar,
  renderToolbar,

  // ---------------------------------------------------------------- events

  onCommand(command) {
    switch (command) {
      case 'open-audio': return chooseAudioFiles();
      case 'open-folder': return chooseFolderForLibrary();
      case 'open-playlist': return choosePlaylistFiles();
      case 'play-pause': return musicOrRadioPlayPause();
      case 'stop':
        if (state.view.mode === 'radio') radio.stop(); else player.stop();
        renderAll();
        return;
      case 'next':
        if (state.view.mode === 'radio') radio.next(); else player.next(true);
        return;
      case 'previous':
        if (state.view.mode === 'radio') radio.previous(); else player.previous();
        return;
      case 'toggle-sidebar': return toggleSidebar();
      case 'toggle-queue': return toggleQueuePanel();
      case 'go-playing': return goToPlaying();
      case 'show-radio': return openRadio(state.radioRoute?.kind === 'home' ? { kind: 'home' } : state.radioRoute);
      case 'add-station': return openStationEditor(null);
      case 'settings': return openAppearance();
      case 'show-full': return showFull();
      case 'show-lite': return showLite();
      case 'about': return openModal({ type: 'about' });
      default:
    }
  },

  handleOpenPaths(paths) {
    if (!Array.isArray(paths) || !paths.length) return;
    handleExternalOpen(paths);
  },

  // -------------------------------------------------------------- functions

  openAppearance,
  closeModal,
  openModal,
  bindModal,
  toast,
  showPopover,

  logoFor(station) {
    return state.logos.get(station.id) || null;
  },

  ensureLogo(station) {
    if (!station || state.logos.has(station.id) || state.logoPending.has(station.id)) return;
    const promise = api.radio.logo(station).then((result) => {
      const url = result && !result.__error ? `${state.mediaBase}${result}` : null;
      state.logos.set(station.id, url);
      state.logoPending.delete(station.id);
      for (const el of document.querySelectorAll(`[data-station-logo="${cssEscape(station.id)}"] img`)) {
        if (url) {
          el.src = url;
          el.closest('.station-logo')?.classList.remove('fallback');
        }
      }
      return url;
    }).catch(() => {
      state.logoPending.delete(station.id);
      state.logos.set(station.id, null);
      return null;
    });
    state.logoPending.set(station.id, promise);
  },

  playlistEntries(playlist) {
    return buildPlaylistEntriesFromLocal(playlist);
  },

  radioListState(spec) {
    const key = specKey(spec);
    if (!state.radioLists.has(key)) {
      const initial = spec?.kind === 'search' ? (spec.text || '') : '';
      state.radioLists.set(key, emptyListState(spec, initial));
    }
    return state.radioLists.get(key);
  },

  ensureRadioList(spec, list) {
    if (!specIsLocal(spec) && !list.loaded && !list.loading) {
      loadRadioList(spec, list, true);
    } else if (specIsLocal(spec)) {
      list.loaded = true;
    }
  },

  ensureFacets,
  loadMoreStations,
  findStation,
  openRadio,
  radioBack,
  radioHome,
  openRadioSpec,
  openRadioCountry,
  openRadioGenre,
  openStationFromList,
  playRadioStation,
  playRadioPage,
  playRadioInspector,
  playRadioUpNext,
  toggleFavoriteStation,
  openStationEditor,
  editStation,
  deleteCustomStation,
  loadRadioList,
  refreshRadioList,
  radioListSearchInput,
  setRadioSort,
  radioStationMenu,
  showRadioFavorite,
  currentRadioSpecList,
};

// ---------------------------------------------------------------------------
// helpers

function folderName(folderPath) {
  if (!folderPath) return 'Folder';
  const parts = String(folderPath).split(/[\\/]/).filter(Boolean);
  return parts[parts.length - 1] || folderPath;
}

function isAudioPath(filePath) {
  return /\.(mp3|m4a|aac|flac|wav|aiff?|ogg|oga|wma|opus|mp4)$/i.test(String(filePath));
}

function cssEscape(value) {
  if (window.CSS?.escape) return CSS.escape(String(value));
  return String(value).replace(/["\\]/g, '\\$&');
}

function applyTheme() {
  const settings = state.settings;
  const mode = settings['Fader.appearance.mode'] || 'system';
  const dark = mode === 'dark' || (mode === 'system' && state.info?.systemDark);
  document.documentElement.dataset.theme = dark ? 'dark' : 'light';
  const accent = settings['Fader.appearance.useSystemAccent'] !== false
    ? (state.info?.accent || '#4B8DF8')
    : (settings['Fader.appearance.accentHex'] || '#4B8DF8');
  const rgb = hexToRgb(accent);
  if (rgb) {
    const root = document.documentElement;
    root.style.setProperty('--accent', accent);
    root.style.setProperty('--accent-rgb', `${rgb.r}, ${rgb.g}, ${rgb.b}`);
  }
}

function hexToRgb(hex) {
  const value = String(hex || '').replace('#', '');
  if (!/^[0-9a-f]{6}$/i.test(value)) return null;
  return {
    r: parseInt(value.slice(0, 2), 16),
    g: parseInt(value.slice(2, 4), 16),
    b: parseInt(value.slice(4, 6), 16),
  };
}

function patchSettings(entries) {
  Object.assign(state.settings, entries);
  const highFrequency = ['Fader.lastPlaybackPosition', 'Fader.savedVolume', 'Fader.radio.volume', 'Fader.savedCrossfade'];
  const keys = Object.keys(entries);
  if (keys.length && keys.every((key) => highFrequency.includes(key))) {
    saveSettingsDebounced?.(entries);
  } else {
    saveSettingsDebounced?.(entries);
    saveSettingsDebounced?.flush();
  }
  if ('Fader.appearance.mode' in entries || 'Fader.appearance.useSystemAccent' in entries
    || 'Fader.appearance.accentHex' in entries) {
    applyTheme();
  }
}

function saveMusicRoute() {
  if (state.route.kind === 'queue') {
    patchSettings({ 'Fader.music.lastKind': 'queue', 'Fader.music.lastFolder': '', 'Fader.music.lastPlaylist': '' });
  } else if (state.route.kind === 'folder') {
    patchSettings({ 'Fader.music.lastKind': 'folder', 'Fader.music.lastFolder': state.route.path, 'Fader.music.lastPlaylist': '' });
  } else if (state.route.kind === 'playlist') {
    patchSettings({ 'Fader.music.lastKind': 'playlist', 'Fader.music.lastFolder': '', 'Fader.music.lastPlaylist': state.route.id });
  }
}

function saveRadioRoute() {
  const route = state.radioRoute;
  const value = routeToStorage(route);
  const lastStation = route.kind === 'station' ? route.station : (radio?.station || null);
  patchSettings({
    'Fader.radio.lastRoute': value,
    'Fader.radio.lastStation': lastStation,
  });
}

function validMusicRoute(route) {
  if (!route) return false;
  if (route.kind === 'folder') return state.library.folders.some((folder) => folder.path === route.path);
  if (route.kind === 'playlist') return state.library.playlists.some((playlist) => playlist.id === route.id);
  return route.kind === 'queue';
}

function restoreMusicRoute(restored) {
  const kind = state.settings['Fader.playingSourceKind'] || '';
  const identifier = state.settings['Fader.playingSourceID'] || '';
  if (player.isFolderPlayback) {
    if (kind === 'folder' && state.library.folders.some((folder) => folder.path === identifier)) {
      state.route = { kind: 'folder', path: identifier };
      return;
    }
    if (kind === 'playlist' && state.library.playlists.some((playlist) => playlist.id === identifier)) {
      state.route = { kind: 'playlist', id: identifier };
      return;
    }
  } else if (player.currentTrack) {
    state.route = { kind: 'queue' };
    return;
  }
  const memoryKind = state.settings['Fader.music.lastKind'];
  if (memoryKind === 'folder') {
    const path = state.settings['Fader.music.lastFolder'];
    if (state.library.folders.some((folder) => folder.path === path)) {
      state.route = { kind: 'folder', path };
      return;
    }
  }
  if (memoryKind === 'playlist') {
    const id = state.settings['Fader.music.lastPlaylist'];
    if (state.library.playlists.some((playlist) => playlist.id === id)) {
      state.route = { kind: 'playlist', id };
      return;
    }
  }
  if (memoryKind === 'queue') {
    state.route = { kind: 'queue' };
    return;
  }
  if (state.library.folders[0]) {
    state.route = { kind: 'folder', path: state.library.folders[0].path };
  } else if (state.library.playlists[0]) {
    state.route = { kind: 'playlist', id: state.library.playlists[0].id };
  } else {
    state.route = { kind: 'queue' };
  }
}

function ensureSourceMetadata() {
  const configuredKind = state.settings['Fader.playingSourceKind'];
  const configuredName = state.settings['Fader.playingSourceName'];
  if (configuredKind) {
    player.source = {
      kind: configuredKind,
      name: configuredName || (configuredKind === 'queue' ? 'Current Queue' : ''),
      id: state.settings['Fader.playingSourceID'] || '',
    };
    return;
  }
  if (!player?.isFolderPlayback) {
    if (player?.currentTrack) player.setSourceInfo('queue', 'Current Queue', '');
    return;
  }
  if (state.route.kind === 'folder') {
    player.setSourceInfo('folder', folderName(state.route.path), state.route.path);
  } else if (state.route.kind === 'playlist') {
    const playlist = state.library.playlists.find((item) => item.id === state.route.id);
    if (playlist) player.setSourceInfo('playlist', playlist.name, playlist.id);
  } else {
    player.setSourceInfo('queue', 'Current Queue', '');
  }
}

function restoreRadioRoute() {
  const raw = state.settings['Fader.radio.lastRoute'];
  let route = storageToRoute(raw);
  if (!route) {
    const stored = state.settings['Fader.radio.lastStation'];
    route = stored ? { kind: 'station', station: stored } : { kind: 'home' };
  }
  if (route.kind === 'station') {
    const stored = state.settings['Fader.radio.lastStation'];
    let station = route.station || stored;
    if (!station || !station.id || !station.url) {
      route = radio.station ? { kind: 'station', station: radio.station } : { kind: 'home' };
    } else if (radio.station && radio.station.id === station.id) {
      station = radio.station;
    }
    if (route.kind === 'station') {
      route = { kind: 'station', station };
    }
  }
  state.radioRoute = route;
  if (state.settings['Fader.lastSource'] === 'radio') {
    state.view.radioOpen = route.kind !== 'home' || Boolean(radio.station);
    if (!state.view.radioOpen && radio.station) {
      state.radioRoute = { kind: 'station', station: radio.station };
      state.view.radioOpen = true;
    }
  }
}

function hideSplash() {
  if (splashHidden) return;
  splashHidden = true;
  document.body.classList.remove('booting');
  const splash = document.getElementById('boot');
  if (splash) {
    splash.classList.add('hidden');
    setTimeout(() => splash.remove(), 300);
  }
}

// ---------------------------------------------------------------------------
// rendering

function renderFullShell() {
  const root = document.getElementById('app');
  root.className = 'app';
  root.innerHTML = `
    <div class="toolbar" id="toolbar"></div>
    <div class="workspace" id="workspace">
      <aside class="sidebar card" id="sidebar"></aside>
      <div class="splitter" id="splitter-sidebar" title="Resize sidebar"></div>
      <section class="center card" id="center"></section>
      <div class="splitter" id="splitter-queue" title="Resize queue panel"></div>
      <aside class="queue-panel card" id="queue-panel"></aside>
    </div>
    <div id="bottom-host"></div>
  `;
  mountedShell = true;
  document.body.classList.remove('lite-mode');
  bindSplitters();
  observeLayout();
}

function renderLite() {
  mountedShell = false;
  const root = document.getElementById('app');
  root.className = 'app';
  document.body.classList.add('lite-mode');
  root.innerHTML = liteHTML(app);
  bindVolumeVisuals();
  bindSeekControls();
}

function renderToolbar() {
  const el = document.getElementById('toolbar');
  if (!el) return;
  el.className = 'toolbar';
  const active = document.activeElement;
  const focused = active?.id === 'global-search';
  const selectionStart = focused ? active.selectionStart : null;
  el.innerHTML = toolbarHTML(app);
  if (focused) {
    const input = el.querySelector('#global-search');
    if (input) {
      input.focus();
      try { input.setSelectionRange(selectionStart, selectionStart); } catch { /* ignore */ }
    }
  }
  el.querySelectorAll('[data-action]').forEach((button) => {
    // Click handling is delegated at the document level.
  });
  bindVolumeVisuals();
}

function renderSidebar() {
  const el = document.getElementById('sidebar');
  if (!el) return;
  const scroll = document.getElementById('sidebar-scroll')?.scrollTop || 0;
  el.innerHTML = sidebarHTML(app);
  const next = document.getElementById('sidebar-scroll');
  if (next) next.scrollTop = scroll;
  const hidden = !state.settings['Fader.showSidebar'];
  el.classList.toggle('hidden', hidden);
  document.getElementById('splitter-sidebar')?.classList.toggle('hidden', hidden);
  bindDropTargets();
}

function renderCenter({ preserveScroll = true } = {}) {
  const el = document.getElementById('center');
  if (!el) return;
  const scroll = preserveScroll ? captureCenterScroll() : null;
  const focus = captureCenterFocus();
  el.innerHTML = centerHTML(app);
  if (scroll) restoreCenterScroll(scroll);
  restoreCenterFocus(focus);
  el.classList.toggle('hidden', state.lite);
  bindDropTargets();
  bindSeekControls();
  bindVolumeVisuals();
  afterCenterRender();
}

function captureCenterFocus() {
  const active = document.activeElement;
  if (!active || !active.closest?.('#center')) return null;
  const key = active.dataset?.input || active.id;
  if (!key) return null;
  return {
    key,
    isData: Boolean(active.dataset?.input),
    start: active.selectionStart,
    end: active.selectionEnd,
  };
}

function restoreCenterFocus(focus) {
  if (!focus) return;
  const selector = focus.isData ? `[data-input="${focus.key}"]` : `#${focus.key}`;
  const input = document.querySelector(`#center ${selector}`);
  if (!input) return;
  input.focus();
  try {
    if (focus.start != null) input.setSelectionRange(focus.start, focus.end ?? focus.start);
  } catch {
    // Some inputs (e.g. range) do not expose selection ranges.
  }
}

function captureCenterScroll() {
  const candidates = ['#page-list', '.radio-home', '.radio-list', '.station-page-scroll', '.radio-facet-page-list', '.attached-list'];
  const values = {};
  for (const selector of candidates) {
    const node = document.querySelector(`#center ${selector}`);
    if (node) values[selector] = node.scrollTop;
  }
  return values;
}

function restoreCenterScroll(values) {
  for (const [selector, value] of Object.entries(values || {})) {
    const node = document.querySelector(`#center ${selector}`);
    if (node) node.scrollTop = value;
  }
}

function afterCenterRender() {
  if (state.view.radioOpen) {
    const route = state.radioRoute;
    if (route.kind === 'home' || route.kind === 'facets') ensureFacets();
    if (route.kind === 'list') {
      const list = radioListStateForRoute(route.spec);
      app.ensureRadioList(route.spec, list);
      bindRadioScrollLoad(route.spec);
    }
    if (route.kind === 'station') {
      loadMoreStations(route.station);
      if ((state.layout.centerWidth || 700) > 720) {
        state.layout.stationWide = true;
      }
    }
  } else if (state.globalSearchActive) {
    // toolbar search drives this page
  } else if (state.route.kind === 'playlist') {
    const playlist = state.library.playlists.find((item) => item.id === state.route.id);
    if (playlist) ensurePlaylistMetadata(playlist);
  } else if (state.route.kind === 'folder') {
    const path = state.route.path;
    if (state.library.folderCache.has(path) && state.library.folderTracksPath !== path) {
      state.library.folderTracks = state.library.folderCache.get(path);
      state.library.folderTracksPath = path;
      if (!state.library.folderLoading.has(path)) renderCenter({ preserveScroll: true });
    } else if (!state.library.folderCache.has(path) && !state.library.folderLoading.has(path)) {
      loadFolder(path);
    }
  }
  restorePendingScroll();
}

function renderQueuePanel({ preserveScroll = true } = {}) {
  const el = document.getElementById('queue-panel');
  if (!el) return;
  const hidden = !state.settings['Fader.premium.showQueuePanel'];
  el.classList.toggle('hidden', hidden);
  document.getElementById('splitter-queue')?.classList.toggle('hidden', hidden);
  if (hidden) return;
  const scroll = preserveScroll ? el.querySelector('.panel-list, .radio-list, .inspector-scroll')?.scrollTop || 0 : 0;
  el.innerHTML = queuePanelHTML(app);
  const next = el.querySelector('.panel-list, .radio-list, .inspector-scroll');
  if (next && scroll) next.scrollTop = scroll;
  bindDropTargets();
  bindVolumeVisuals();
  if (state.view.mode === 'radio' && radio.activeList?.stations?.length) {
    for (const station of radio.activeList.stations.slice(0, 30)) app.ensureLogo(station);
  }
}

function renderBottomBar() {
  const host = document.getElementById('bottom-host');
  if (!host) return;
  host.innerHTML = bottomBarHTML(app);
  bindSeekControls();
  bindVolumeVisuals();
  const station = radio?.station;
  if (station) app.ensureLogo(station);
}

function applyLayout() {
  if (!mountedShell) return;
  const workspace = document.getElementById('workspace');
  if (!workspace) return;
  const sidebarHidden = !state.settings['Fader.showSidebar'];
  const queueHidden = !state.settings['Fader.premium.showQueuePanel'];
  const sidebar = document.getElementById('sidebar');
  const queue = document.getElementById('queue-panel');
  const splitSidebar = document.getElementById('splitter-sidebar');
  const splitQueue = document.getElementById('splitter-queue');
  if (sidebar) sidebar.classList.toggle('hidden', sidebarHidden);
  if (splitSidebar) splitSidebar.classList.toggle('hidden', sidebarHidden);
  if (queue) queue.classList.toggle('hidden', queueHidden);
  if (splitQueue) splitQueue.classList.toggle('hidden', queueHidden);

  const width = workspace.clientWidth;
  let sidebarWidth = Number(state.settings['Fader.split.sidebar.fraction']);
  sidebarWidth = Number.isFinite(sidebarWidth) && sidebarWidth > 0 && sidebarWidth < 1
    ? width * sidebarWidth : state.layout.sidebarWidth;
  sidebarWidth = clamp(sidebarWidth, 240, 340);
  const remaining = Math.max(320, width - (sidebarHidden ? 0 : sidebarWidth) - (sidebarHidden ? 0 : 8));
  let centerFraction = Number(state.settings['Fader.split.queue.responsive.fraction']);
  centerFraction = Number.isFinite(centerFraction) && centerFraction > 0 && centerFraction < 1 ? centerFraction : 0.55;
  let queueWidth = queueHidden ? 0 : Math.max(296, remaining * (1 - centerFraction) - 8);
  let centerWidth = remaining - (queueHidden ? 0 : queueWidth) - (queueHidden ? 0 : 8);
  if (centerWidth < 320) {
    queueWidth = Math.max(0, remaining - 320 - 8);
    centerWidth = 320;
  }
  state.layout.sidebarWidth = sidebarWidth;
  state.layout.queueWidth = queueWidth;
  state.layout.centerWidth = centerWidth;
  document.documentElement.style.setProperty('--sidebar-width', `${sidebarWidth}px`);
  document.documentElement.style.setProperty('--queue-width', `${queueWidth}px`);
  const compact = window.innerWidth < 1080;
  if (state.layout.compactBottom !== compact) {
    state.layout.compactBottom = compact;
    const bottom = document.getElementById('bottom-bar');
    if (bottom) bottom.classList.toggle('compact', compact);
  }
  if (center && centerThresholdWide !== (centerWidth > 720)) {
    centerThresholdWide = centerWidth > 720;
    if (state.view.radioOpen && state.radioRoute.kind === 'station') {
      // Re-render once when the two-column threshold changes.
      requestAnimationFrame(() => renderCenter({ preserveScroll: true }));
    }
  }
}

function bindSplitters() {
  const workspace = document.getElementById('workspace');
  if (!workspace) return;
  for (const [id, kind] of [['splitter-sidebar', 'sidebar'], ['splitter-queue', 'queue']]) {
    const splitter = document.getElementById(id);
    if (!splitter || splitter.dataset.bound) continue;
    splitter.dataset.bound = '1';
    splitter.addEventListener('pointerdown', (event) => {
      event.preventDefault();
      const startX = event.clientX;
      const rect = workspace.getBoundingClientRect();
      const startSidebar = state.layout.sidebarWidth;
      const startQueue = state.layout.queueWidth;
      splitter.classList.add('dragging');
      document.body.classList.add('resizing');
      const onMove = (moveEvent) => {
        const delta = moveEvent.clientX - startX;
        if (kind === 'sidebar') {
          const next = clamp(startSidebar + delta, 240, 340);
          state.layout.sidebarWidth = next;
          document.documentElement.style.setProperty('--sidebar-width', `${next}px`);
        } else {
          const next = clamp(startQueue - delta, 296, Math.max(296, rect.width - state.layout.sidebarWidth - 320 - 16));
          state.layout.queueWidth = next;
          document.documentElement.style.setProperty('--queue-width', `${next}px`);
        }
        applyLayout();
      };
      const onUp = () => {
        splitter.classList.remove('dragging');
        document.body.classList.remove('resizing');
        window.removeEventListener('pointermove', onMove);
        window.removeEventListener('pointerup', onUp);
        if (kind === 'sidebar') {
          const width = workspace.clientWidth;
          patchSettings({ 'Fader.split.sidebar.fraction': state.layout.sidebarWidth / Math.max(1, width) });
        } else {
          const width = workspace.clientWidth - state.layout.sidebarWidth - 8;
          patchSettings({ 'Fader.split.queue.responsive.fraction': Math.max(0.2, state.layout.centerWidth / Math.max(1, width)) });
        }
        renderCenter({ preserveScroll: true });
      };
      window.addEventListener('pointermove', onMove);
      window.addEventListener('pointerup', onUp, { once: true });
    });
  }
}

function observeLayout() {
  if (resizeObserver) resizeObserver.disconnect();
  const target = document.getElementById('workspace');
  if (!target) return;
  let lastWidth = target.clientWidth;
  resizeObserver = new ResizeObserver(() => {
    if (target.clientWidth !== lastWidth) {
      lastWidth = target.clientWidth;
      applyLayout();
    }
  });
  resizeObserver.observe(target);
}

function bindWindowEvents() {
  window.addEventListener('resize', () => {
    applyLayout();
    updateCompactBottom();
  });
  document.addEventListener('click', onDocumentClick);
  document.addEventListener('dblclick', onDocumentDoubleClick);
  document.addEventListener('input', onDocumentInput, true);
  document.addEventListener('change', onDocumentChange, true);
  document.addEventListener('keydown', onDocumentKeyDown, true);
  document.addEventListener('contextmenu', onDocumentContextMenu);
  document.addEventListener('dragstart', onDragStart, true);
  document.addEventListener('dragover', onDragOver, true);
  document.addEventListener('dragleave', onDragLeave, true);
  document.addEventListener('drop', onDrop, true);
  document.addEventListener('dragend', () => {
    app.drag = null;
    document.querySelectorAll('.dragover').forEach((node) => node.classList.remove('dragover'));
  });
  api.onCommand((command) => app.onCommand(command));
  api.onOpenPaths((paths) => app.handleOpenPaths(paths));
  api.onLibraryProgress((payload) => onLibraryProgress(payload));
  api.onLibraryIndex((tracks) => onLibraryIndex(tracks));
  api.onLibraryFolders((folders) => {
    state.library.folders = (folders || []).map((path) => ({ path, name: folderName(path) }));
    renderSidebar();
    renderCenter({ preserveScroll: true });
  });
  api.onRadioChanged((radioState) => {
    if (radioState) radio.applyState(radioState);
  });
  api.onRadioMetadata(({ raw }) => radio.applyIcyString(raw));
  api.onRadioEnded(({ token, reason }) => radio.handleMainEnd(token, reason));
  api.onSystemTheme(({ dark, accent }) => {
    state.info.systemDark = dark;
    state.info.accent = accent;
    applyTheme();
  });
  api.onWindowMode((mode) => {
    const lite = mode === 'lite';
    if (state.lite !== lite) {
      state.lite = lite;
      if (lite) renderLite(); else { renderFullShell(); renderAll(); }
    }
  });
  window.addEventListener('beforeunload', () => {
    saveSessionDebounced?.flush();
    saveSettingsDebounced?.flush();
    api.session.save(player.snapshot()).catch(() => {});
    api.flushSettings().catch(() => {});
  });
}

function updateCompactBottom() {
  const compact = window.innerWidth < 1080;
  if (compact !== state.layout.compactBottom) {
    state.layout.compactBottom = compact;
    document.getElementById('bottom-bar')?.classList.toggle('compact', compact);
  }
}

// ---------------------------------------------------------------------------
// player callbacks

function onPlayerChange(reason) {
  if (!state.ready && reason !== 'restore') return;
  if (player?.isPlaying && (reason === 'track' || reason === 'playing')) {
    radio.stopForMusic();
    if (state.view.mode !== 'music') {
      state.view.mode = 'music';
      patchSettings({ 'Fader.playerMode': 'music', 'Fader.lastSource': 'music' });
    }
  }
  if (state.lite) {
    renderLite();
    return;
  }
  if (reason === 'track' || reason === 'queue' || reason === 'restore' || reason === 'finder'
    || reason === 'finished' || reason === 'stopped' || reason === 'error') {
    renderBottomBar();
    renderQueuePanel({ preserveScroll: true });
    if (reason === 'queue' || reason === 'restore' || reason === 'error') {
      renderCenter({ preserveScroll: true });
    } else {
      refreshTrackIndicators();
    }
    renderSidebar();
    refreshSearchCounts();
  } else if (reason === 'playing' || reason === 'paused' || reason === 'shuffle'
    || reason === 'repeat' || reason === 'crossfade-done' || reason === 'status') {
    if (reason !== 'volume' && reason !== 'crossfade') {
      renderBottomBar();
      renderQueuePanel({ preserveScroll: true });
    }
    if (reason === 'shuffle' || reason === 'repeat') renderCenter({ preserveScroll: true });
  }
  if (reason === 'playing') {
    state.awaitingMusic = false;
  }
}

function onPlayerTick() {
  updateProgressDOM();
}

function updateProgressDOM() {
  const playerRef = player;
  if (!playerRef) return;
  const elapsed = playerRef.elapsed || 0;
  const duration = playerRef.currentTrack?.duration || 0;
  const progress = Math.max(0, Math.min(1, playerRef.progress || 0));
  for (const node of document.querySelectorAll('[data-elapsed]')) node.textContent = formatTime(elapsed);
  for (const node of document.querySelectorAll('[data-duration]')) node.textContent = formatTime(duration);
  for (const node of document.querySelectorAll('[data-seek-fill]')) node.style.width = `${(progress * 100).toFixed(2)}%`;
  for (const node of document.querySelectorAll('[data-seek-marker]')) {
    node.style.left = `clamp(0px, calc(${(progress * 100).toFixed(2)}% - 9px), calc(100% - 18px))`;
  }
  for (const node of document.querySelectorAll('[data-seek]')) {
    node.classList.toggle('crossfading', Boolean(playerRef.isCrossfading));
  }
}

function refreshTrackIndicators() {
  const currentPath = player.currentTrack?.path;
  const playing = player.isPlaying;
  for (const row of document.querySelectorAll('.track-row[data-path], .panel-row[data-path]')) {
    const rowPath = row.getAttribute('data-path');
    const rowKind = row.getAttribute('data-row-kind');
    let isCurrent = rowPath === currentPath;
    if (rowKind === 'queue' || rowKind === 'folder' || rowKind === 'playlist') {
      isCurrent = isCurrent && player.isFolderPlayback && !player.isFinderPlayback;
    }
    row.classList.toggle('current', isCurrent);
    const playButton = row.querySelector('[data-action="track-play"], [data-action="panel-play"], [data-action="search-play"]');
    if (playButton) {
      const actionName = playButton.getAttribute('data-action');
      const isPanel = actionName === 'panel-play';
      const isSearch = actionName === 'search-play';
      const kind = row.getAttribute('data-row-kind');
      const current = isPanel || isSearch ? isCurrent : (kind === 'folder' || kind === 'playlist'
        ? player.isFolderPlayback && isCurrent
        : isCurrent);
      playButton.innerHTML = icon(current && playing ? 'pauseCircle' : 'playCircle', isPanel ? 17 : (isSearch ? 18 : 16));
    }
  }
  const bottomPlay = document.querySelector('[data-action="play-pause"]');
  if (bottomPlay) bottomPlay.innerHTML = icon(playing ? 'pause' : 'play', 23);
}

function updateRadioNowPlayingDOM() {
  if (!state.view.radioOpen || state.radioRoute.kind !== 'station') return;
  const station = state.radioRoute.station;
  if (radio.station?.id !== station.id) return;
  const title = document.querySelector('[data-radio-now-title]');
  const sub = document.querySelector('[data-radio-now-sub]');
  if (title) {
    title.textContent = radio.status !== 'idle'
      ? (radio.title || (radio.status === 'playing' ? 'Live stream' : radio.statusText))
      : 'Live radio · no seeking';
  }
  if (sub) {
    sub.textContent = radio.status !== 'idle'
      ? (radio.artist && radio.artist !== radio.title
        ? radio.artist
        : (station.subtitle ? `${station.subtitle} · live stream` : 'Live stream'))
      : 'Press play to listen to this station.';
  }
}

// ---------------------------------------------------------------------------
// radio callbacks

function onRadioChange() {
  if (!state.ready && !radio.station) return;
  updateRadioNowPlayingDOM();
  if (state.lite) {
    renderLite();
    return;
  }
  renderBottomBar();
  renderSidebar();
  if (state.settings['Fader.premium.showQueuePanel']) renderQueuePanel({ preserveScroll: true });
  if (state.view.radioOpen) {
    if (state.radioRoute.kind === 'station' || state.radioRoute.kind === 'home') {
      // Metadata updates on the station page; preserve scroll.
      if (state.radioRoute.kind === 'station') renderCenter({ preserveScroll: true });
    }
    if (state.radioRoute.kind === 'list') {
      refreshRadioListBody(app);
    }
  }
  renderToolbar();
  refreshSearchCounts();
  if (radio.status === 'playing') {
    state.awaitingRadio = false;
    state.awaitingMusic = false;
    if (state.settings['Fader.lastSource'] !== 'radio') {
      patchSettings({ 'Fader.lastSource': 'radio', 'Fader.playerMode': 'radio' });
    }
  }
}

function onRadioStarted() {
  if (player.isPlaying) player.pause();
  if (state.view.mode !== 'radio') {
    state.view.mode = 'radio';
    patchSettings({ 'Fader.playerMode': 'radio', 'Fader.lastSource': 'radio' });
    renderBottomBar();
    renderSidebar();
    if (state.settings['Fader.premium.showQueuePanel']) renderQueuePanel({ preserveScroll: true });
  }
}

function onRadioUnavailable() {
  if (!state.awaitingRadio) return;
  state.awaitingRadio = false;
  if (!player.currentTrack && !player.queue.length) return;
  if (state.view.radioOpen) {
    // Keep the station page visible with its error, but fall back to music.
  }
  startMusicAutoplayFallback();
}

// ---------------------------------------------------------------------------
// auto resume

function scheduleAutoResume() {
  if (state.startupOpenPaths.length) return;
  const lastSource = state.settings['Fader.lastSource'] === 'radio' ? 'radio' : 'music';
  if (lastSource === 'radio') {
    startRadioAutoResume();
  } else {
    startMusicAutoResume();
  }
}

function canPlayMusic() {
  return Boolean(player.currentTrack || player.queue.length || player.folderTracks.length);
}

function canPlayRadio() {
  return Boolean(radio.station?.url);
}

function startMusicAutoResume() {
  if (!canPlayMusic()) {
    if (canPlayRadio()) startRadioAutoResume();
    return;
  }
  state.view.mode = 'music';
  patchSettings({ 'Fader.lastSource': 'music', 'Fader.playerMode': 'music' });
  state.awaitingMusic = true;
  player.play();
  setTimeout(() => {
    if (!state.awaitingMusic) return;
    if (player.isPlaying) {
      state.awaitingMusic = false;
      return;
    }
    state.awaitingMusic = false;
    if (canPlayRadio()) {
      startRadioAutoResume();
    }
  }, 4500);
}

function startRadioAutoResume() {
  if (!canPlayRadio()) {
    if (canPlayMusic()) startMusicAutoResume();
    return;
  }
  state.view.mode = 'radio';
  state.view.radioOpen = true;
  if (state.radioRoute.kind === 'home' && radio.station) {
    state.radioRoute = { kind: 'station', station: radio.station };
  }
  state.awaitingRadio = true;
  patchSettings({ 'Fader.lastSource': 'radio', 'Fader.playerMode': 'radio' });
  radio.play(radio.station, {
    origin: radio.activeList?.origin || 'other',
    title: radio.activeList?.title || radio.station.name,
  });
  renderAll();
  setTimeout(() => {
    if (!state.awaitingRadio) return;
    if (radio.status === 'error') {
      state.awaitingRadio = false;
      if (canPlayMusic()) startMusicAutoResume();
    }
  }, 8000);
}

function startMusicAutoplayFallback() {
  if (!canPlayMusic()) return;
  state.view.mode = 'music';
  patchSettings({ 'Fader.lastSource': 'music', 'Fader.playerMode': 'music' });
  player.play();
  renderAll();
  setTimeout(() => {
    if (!player.isPlaying && radio.station) startRadioAutoResume();
  }, 4000);
}

// ---------------------------------------------------------------------------
// startup file handling

async function applyStartupFiles() {
  const paths = state.startupOpenPaths || [];
  if (!paths.length) {
    if (state.lite) {
      // A Lite window without a file still shows the current session track.
      state.route = { kind: 'queue' };
    }
    return;
  }
  try {
    const tracks = await api.library.importPaths(paths);
    if (!tracks || tracks.__error) {
      toast(tracks?.message || 'No supported audio files found.');
      return;
    }
    if (!tracks.length) {
      toast('No supported audio files found.');
      return;
    }
    if (state.lite) {
      player.openFinderTracks(tracks, { forceTemporary: true });
      state.view.mode = 'music';
      state.view.radioOpen = false;
      state.radioInspector = null;
      state.route = { kind: 'queue' };
      patchSettings({ 'Fader.playerMode': 'music', 'Fader.lastSource': 'music' });
    } else {
      player.openFinderTracks(tracks, { forceTemporary: true });
      state.view.mode = 'music';
      state.view.radioOpen = false;
      state.radioInspector = null;
      state.route = { kind: 'queue' };
      state.queuePanelMode = 0;
      patchSettings({ 'Fader.playerMode': 'music', 'Fader.lastSource': 'music' });
    }
  } catch (error) {
    toast(error.message || 'No supported audio files found.');
  }
}

async function handleExternalOpen(paths) {
  if (!paths.length) return;
  try {
    const tracks = await api.library.importPaths(paths);
    if (tracks?.__error) {
      toast(tracks.message || 'Could not open these files.');
      return;
    }
    if (!tracks || !tracks.length) {
      toast('No supported audio files found.');
      return;
    }
    if (state.lite) {
      if (player.isFinderPlayback || player.currentTrack) {
        beginQueueTransfer(tracks, { includeCurrent: true });
      } else {
        player.openFinderTracks(tracks, { forceTemporary: true });
        state.view.mode = 'music';
        state.view.radioOpen = false;
        state.radioInspector = null;
        patchSettings({ 'Fader.playerMode': 'music', 'Fader.lastSource': 'music' });
        renderLite();
      }
      return;
    }
    player.openFinderTracks(tracks, { forceTemporary: true });
    state.view.mode = 'music';
    state.view.radioOpen = false;
    state.radioInspector = null;
    state.queuePanelMode = 0;
    state.route = { kind: 'queue' };
    patchSettings({ 'Fader.playerMode': 'music', 'Fader.lastSource': 'music' });
    renderAll();
  } catch (error) {
    toast(error.message || 'Could not open these files.');
  }
}

// ---------------------------------------------------------------------------
// library

async function loadFolder(folderPath, { force = false } = {}) {
  if (!folderPath) return;
  if (state.library.folderLoading.has(folderPath) && !force) return;
  state.library.folderLoading.set(folderPath, { completed: 0, total: 0 });
  state.library.folderError.delete(folderPath);
  if (state.route.kind === 'folder' && state.route.path === folderPath) {
    renderCenter({ preserveScroll: false });
  }
  try {
    const result = await api.library.openFolder(folderPath, force);
    if (result?.__error) throw new Error(result.message);
    const tracks = result?.tracks || [];
    state.library.folderCache.set(folderPath, tracks);
    if (state.route.kind === 'folder' && state.route.path === folderPath) {
      state.library.folderTracks = tracks;
      state.library.folderTracksPath = folderPath;
      renderCenter({ preserveScroll: true });
    }
  } catch (error) {
    state.library.folderError.set(folderPath, error.message || 'The folder is unavailable.');
    if (state.route.kind === 'folder' && state.route.path === folderPath) {
      state.library.folderTracks = [];
      renderCenter({ preserveScroll: true });
    }
    toast(error.message || 'The folder is unavailable.');
  } finally {
    state.library.folderLoading.delete(folderPath);
    if (state.route.kind === 'folder' && state.route.path === folderPath) {
      renderCenter({ preserveScroll: true });
    }
    refreshSearchCounts();
  }
}

function onLibraryProgress(payload) {
  if (!payload?.folder) return;
  const current = state.library.folderLoading.get(payload.folder) || { completed: 0, total: 0 };
  current.completed = payload.completed;
  current.total = payload.total;
  state.library.folderLoading.set(payload.folder, current);
  if (state.route.kind === 'folder' && state.route.path === payload.folder && !state.lite) {
    const progress = document.querySelector('[data-folder-progress]');
    if (progress) {
      progress.style.width = `${payload.total ? Math.round((payload.completed / payload.total) * 100) : 0}%`;
      const label = document.querySelector('[data-folder-progress-label]');
      if (label) label.textContent = `Reading songs: ${payload.completed} / ${payload.total}`;
    }
  }
}

function onLibraryIndex(tracks) {
  if (!Array.isArray(tracks)) return;
  state.library.index = tracks;
  if (state.globalSearchActive) {
    runGlobalSearch();
  }
  refreshSearchCounts();
  if (state.route.kind === 'playlist') {
    const playlist = state.library.playlists.find((item) => item.id === state.route.id);
    if (playlist) ensurePlaylistMetadata(playlist);
  }
}

function refreshSearchCounts() {
  const count = document.querySelector('.toolbar-count');
  if (count) {
    const total = computeSearchIndex().size;
    const active = state.globalSearchActive;
    count.textContent = active
      ? `${state.searchResult ? state.searchResult.count : '…'} / ${total}`
      : `${total} song${total === 1 ? '' : 's'}`;
  }
  const spinner = document.querySelector('.toolbar-search .spinner');
  if (!state.searchBusy && spinner) spinner.remove();
  if (state.searchBusy && !spinner) {
    const field = document.querySelector('.toolbar-search');
    if (field) {
      const span = document.createElement('span');
      span.className = 'spinner';
      const countEl = field.querySelector('.toolbar-count');
      field.insertBefore(span, countEl);
    }
  }
}

function computeSearchIndex() {
  const map = new Map();
  const add = (track) => {
    if (!track?.path || map.has(track.path)) return;
    map.set(track.path, track);
  };
  for (const track of state.library.index) add(track);
  for (const track of state.library.folderTracks) add(track);
  for (const tracks of state.library.folderCache.values()) for (const track of tracks) add(track);
  for (const track of player?.queue || []) add(track);
  for (const track of player?.folderTracks || []) add(track);
  for (const track of state.library.trackInfo.values()) add(track);
  for (const playlist of state.library.playlists) {
    for (const entry of buildPlaylistEntriesFromLocal(playlist)) add(entry.track);
  }
  return map;
}

function runGlobalSearch() {
  if (!state.globalSearchActive) {
    state.searchResult = null;
    state.searchBusy = false;
    refreshSearchCounts();
    return;
  }
  const query = state.globalSearchText.trim();
  if (!query) return;
  state.searchBusy = true;
  refreshSearchCounts();
  const map = computeSearchIndex();
  const q = fold(query);
  const matches = [];
  for (const track of map.values()) {
    if (fold(`${track.title} ${track.artist} ${track.album}`).includes(q)) matches.push(track);
  }
  matches.sort((a, b) => `${a.artist} ${a.title}`.localeCompare(`${b.artist} ${b.title}`, 'en', { sensitivity: 'base' }));
  state.searchResult = { query, count: matches.length, shown: matches.slice(0, 200) };
  state.searchBusy = false;
  refreshSearchCounts();
  if (state.globalSearchActive && !state.lite) renderCenter({ preserveScroll: false });
}

function ensurePlaylistMetadata(playlist) {
  if (!playlist) return;
  const known = new Set();
  for (const track of state.library.index) known.add(track.path);
  for (const tracks of state.library.folderCache.values()) for (const track of tracks) known.add(track.path);
  for (const track of player.queue) known.add(track.path);
  for (const track of player.folderTracks) known.add(track.path);
  for (const track of state.library.trackInfo.values()) known.add(track.path);
  const missing = playlist.trackPaths.filter((path) => !known.has(path) && !state.library.playlistMetadataPending.has(path));
  if (!missing.length) return;
  for (const path of missing) state.library.playlistMetadataPending.add(path);
  api.library.trackInfo(missing).then((tracks) => {
    for (const track of tracks || []) {
      if (track && track.path) state.library.trackInfo.set(track.path, track);
    }
    for (const path of missing) state.library.playlistMetadataPending.delete(path);
    if (state.route.kind === 'playlist' && state.route.id === playlist.id) {
      renderCenter({ preserveScroll: true });
    }
    if (state.view.mode === 'music' && state.settings['Fader.premium.showQueuePanel']) {
      renderQueuePanel({ preserveScroll: true });
    }
    refreshSearchCounts();
  }).catch(() => {
    for (const path of missing) state.library.playlistMetadataPending.delete(path);
  });
}

function buildPlaylistEntriesFromLocal(playlist) {
  if (!playlist) return [];
  const map = new Map();
  const add = (track) => { if (track && !map.has(track.path)) map.set(track.path, track); };
  for (const track of player?.queue || []) add(track);
  for (const track of player?.folderTracks || []) add(track);
  for (const tracks of state.library.folderCache.values()) for (const track of tracks) add(track);
  for (const track of state.library.index) add(track);
  for (const track of state.library.trackInfo.values()) add(track);
  return playlist.trackPaths.map((path, originalIndex) => {
    const known = map.get(path);
    if (known) return { originalIndex, track: known };
    const fileName = path.split(/[\\/]/).pop() || path;
    const base = fileName.replace(/\.[^.]+$/, '');
    const splitIndex = base.indexOf(' - ');
    return {
      originalIndex,
      track: {
        id: `placeholder:${path}`,
        path,
        title: splitIndex > 0 ? base.slice(splitIndex + 3) : base,
        artist: splitIndex > 0 ? base.slice(0, splitIndex) : 'Unknown',
        album: '',
        duration: 0,
        format: '',
        artwork: null,
      },
    };
  });
}

// ---------------------------------------------------------------------------
// navigation

function selectQueue() {
  state.route = { kind: 'queue' };
  state.view.radioOpen = false;
  state.globalSearchActive = false;
  state.globalSearchText = '';
  state.radioInspector = null;
  saveMusicRoute();
  patchSettings({ 'Fader.lastSelectedFolder': '' });
  renderAll();
}

async function selectFolder(folderPath) {
  const folder = state.library.folders.find((item) => item.path === folderPath);
  if (!folder) return;
  state.route = { kind: 'folder', path: folderPath };
  state.view.radioOpen = false;
  state.globalSearchActive = false;
  state.globalSearchText = '';
  state.radioInspector = null;
  state.selection.folder.clear();
  state.anchors.folder = null;
  state.library.folderTracks = state.library.folderCache.get(folderPath) || [];
  state.library.folderTracksPath = folderPath;
  saveMusicRoute();
  patchSettings({ 'Fader.lastSelectedFolder': folderPath });
  renderAll();
  if (!state.library.folderCache.has(folderPath)) loadFolder(folderPath);
}

function selectPlaylist(playlistId) {
  const playlist = state.library.playlists.find((item) => item.id === playlistId);
  if (!playlist) return;
  state.route = { kind: 'playlist', id: playlistId };
  state.view.radioOpen = false;
  state.globalSearchActive = false;
  state.globalSearchText = '';
  state.radioInspector = null;
  state.selection.playlist.clear();
  state.anchors.playlist = null;
  state.searches.playlist = '';
  saveMusicRoute();
  patchSettings({ 'Fader.lastSelectedFolder': '' });
  renderAll();
  ensurePlaylistMetadata(playlist);
}

function showQueueCenter() {
  if (state.view.mode === 'radio') {
    // The music queue remains the saved center; just switch the bottom bar.
    return;
  }
  selectQueue();
}

function toggleSidebar() {
  const value = !state.settings['Fader.showSidebar'];
  patchSettings({ 'Fader.showSidebar': value });
  renderAll();
}

function toggleQueuePanel() {
  const value = !state.settings['Fader.premium.showQueuePanel'];
  patchSettings({ 'Fader.premium.showQueuePanel': value });
  state.settings['Fader.premium.showQueuePanel'] = value;
  renderAll();
}

function setMode(mode, { navigate = true, silent = false } = {}) {
  if (mode !== 'music' && mode !== 'radio') return;
  state.view.mode = mode;
  patchSettings({ 'Fader.playerMode': mode, 'Fader.lastSource': mode });
  if (navigate) {
    if (mode === 'radio') {
      if (!state.view.radioOpen) openRadio(state.radioRoute || { kind: 'home' });
    } else if (state.view.radioOpen) {
      state.view.radioOpen = false;
      state.radioInspector = null;
      if (!validMusicRoute(state.route)) state.route = { kind: 'queue' };
    }
  }
  if (!silent) {
    renderBottomBar();
    renderSidebar();
    renderQueuePanel({ preserveScroll: true });
    if (navigate) renderCenter({ preserveScroll: true });
  }
}

async function goToPlaying() {
  if (state.view.mode === 'radio' && radio.station) {
    openRadio({ kind: 'station', station: radio.station });
    return;
  }
  const track = player.currentTrack;
  if (!track) return;
  if (player.isFinderPlayback) {
    state.route = { kind: 'queue' };
    state.view.radioOpen = false;
    renderAll();
    return;
  }
  if (player.isFolderPlayback) {
    const kind = state.settings['Fader.playingSourceKind'];
    const id = state.settings['Fader.playingSourceID'];
    if (kind === 'playlist' && state.library.playlists.some((item) => item.id === id)) {
      selectPlaylist(id);
      state.selection.playlist.add(player.currentIndex);
    } else if (kind === 'folder' && state.library.folders.some((item) => item.path === id)) {
      await selectFolder(id);
      state.selection.folder.add(track.path);
    } else {
      showQueueCenter();
    }
  } else {
    selectQueue();
    state.selection.queue.clear();
    state.selection.queue.add(track.id);
  }
  requestAnimationFrame(() => scrollToPath(track.path));
}

function scrollToPath(path) {
  const node = document.querySelector(`.track-row[data-path="${cssEscape(path)}"]`);
  if (node) node.scrollIntoView({ block: 'center', behavior: 'smooth' });
  state.pendingScrollPath = null;
}

function restorePendingScroll() {
  if (!state.pendingScrollPath) return;
  const path = state.pendingScrollPath;
  requestAnimationFrame(() => scrollToPath(path));
}

// ---------------------------------------------------------------------------
// folder / playlist actions

async function chooseAudioFiles() {
  const paths = await api.library.chooseAudio();
  if (!paths?.length) return;
  if (state.lite) {
    const tracks = await api.library.importPaths(paths);
    beginQueueTransfer(tracks || [], { includeCurrent: true });
    return;
  }
  const tracks = await api.library.importPaths(paths);
  if (tracks?.length) {
    player.append(tracks);
    toast(`Added ${tracks.length} track${tracks.length === 1 ? '' : 's'} to Current Queue.`);
    renderAll();
  }
}

async function chooseFolderForLibrary() {
  const paths = await api.library.chooseFolders();
  if (!paths?.length) return;
  if (state.lite) {
    const tracks = await api.library.importPaths(paths);
    beginQueueTransfer(tracks || [], { includeCurrent: true });
    return;
  }
  await addFoldersToLibrary(paths, { selectLast: true });
}

async function addFoldersToLibrary(paths, { selectLast = false } = {}) {
  const result = await api.library.addFolders(paths);
  if (!result || result.__error) {
    toast(result?.message || 'Could not add the folder.');
    return;
  }
  state.library.folders = (result.folders || []).map((path) => ({ path, name: folderName(path) }));
  renderSidebar();
  if (selectLast && paths.length) await selectFolder(paths[paths.length - 1]);
  else renderAll();
  refreshSearchCounts();
}

async function choosePlaylistFiles() {
  const paths = await api.library.choosePlaylists();
  if (!paths?.length) return;
  const parsed = await api.library.parsePlaylists(paths);
  if (parsed?.__error) return;
  if (state.lite) {
    const tracks = (parsed || []).flatMap((item) => item.tracks || []);
    if (tracks.length) beginQueueTransfer(tracks, { includeCurrent: true });
    else toast('No supported audio files found in the playlist.');
    return;
  }
  let lastId = null;
  for (const item of parsed || []) {
    if (!item.tracks.length) continue;
    let existing = state.library.playlists.find((playlist) =>
      playlist.name === item.name && JSON.stringify(playlist.trackPaths) === JSON.stringify(item.tracks.map((track) => track.path)));
    if (!existing) {
      const created = await api.playlists.create(item.name);
      if (!created?.ok) continue;
      await api.playlists.addPaths(created.playlist.id, item.tracks.map((track) => track.path));
      existing = created.playlist;
      for (const track of item.tracks) state.library.trackInfo.set(track.path, track);
    }
    lastId = existing.id;
  }
  state.library.playlists = await api.playlists.all();
  renderAll();
  if (lastId) selectPlaylist(lastId);
  else toast('No new playlist imported (empty or already present).');
}

function openFolderMenu(anchor, path) {
  const folder = state.library.folders.find((item) => item.path === path);
  if (!folder) return;
  showPopover(anchor, [
    { label: 'Smart Refresh', iconName: 'arrowClockwise', action: () => smartRefreshFolder(path, anchor) },
    { label: 'Full Rescan', iconName: 'arrowCounterclockwise', action: () => fullRescanFolder(path) },
    { separator: true },
    { label: 'Remove from Library', iconName: 'trash', danger: true, action: () => confirmRemoveFolder(folder) },
  ]);
}

async function smartRefreshFolder(path, anchor) {
  state.library.folderLoading.set(path, { completed: 0, total: 0 });
  if (state.route.kind === 'folder' && state.route.path === path) renderCenter({ preserveScroll: false });
  try {
    const result = await api.library.smartRefresh(path);
    if (result?.__error) throw new Error(result.message);
    state.library.folderLoading.delete(path);
    state.library.folderCache.set(path, result.tracks);
    if (state.route.kind === 'folder' && state.route.path === path) {
      state.library.folderTracks = result.tracks;
      renderCenter({ preserveScroll: true });
    }
    toast(`Smart Refresh: ${result.tracks.length} tracks (${result.unchanged} unchanged, ${result.updated} updated, ${result.added} new) in ${result.elapsed.toFixed(2)}s.`);
    refreshSearchCounts();
  } catch (error) {
    state.library.folderLoading.delete(path);
    toast(error.message || 'Smart Refresh stopped.');
    if (state.route.kind === 'folder' && state.route.path === path) renderCenter({ preserveScroll: true });
  }
}

async function fullRescanFolder(path, options = {}) {
  const folder = state.library.folders.find((item) => item.path === path);
  if (!folder) return;
  state.library.folderLoading.set(path, { completed: 0, total: 0 });
  if (state.route.kind === 'folder' && state.route.path === path) renderCenter({ preserveScroll: false });
  try {
    const result = await api.library.fullRescan(path, options);
    if (result?.__error) throw new Error(result.message);
    if (result.needsConfirmation) {
      state.library.folderLoading.delete(path);
      openModal({
        type: 'reduction',
        folderName: folder.name,
        previousCount: result.previousCount,
        count: result.count,
        missing: result.missing,
        onConfirm: async () => {
          closeModal();
          await fullRescanFolder(path, { confirmReduction: true, previousCount: result.previousCount });
        },
      });
      return;
    }
    state.library.folderLoading.delete(path);
    state.library.folderCache.set(path, result.tracks);
    if (state.route.kind === 'folder' && state.route.path === path) {
      state.library.folderTracks = result.tracks;
      renderCenter({ preserveScroll: true });
    }
    toast(`Full Rescan: ${result.count} tracks.`);
    refreshSearchCounts();
  } catch (error) {
    state.library.folderLoading.delete(path);
    toast(error.message || 'Full Rescan stopped. Cache preserved.');
    if (state.route.kind === 'folder' && state.route.path === path) renderCenter({ preserveScroll: true });
  }
}

function confirmRemoveFolder(folder) {
  openModal({
    type: 'confirm',
    title: 'Remove this folder from Fader?',
    message: 'Removing this folder will NOT delete the original audio files!',
    confirmLabel: 'Remove Folder',
    danger: true,
    onConfirm: async () => {
      closeModal();
      const folders = await api.library.removeFolder(folder.path);
      state.library.folders = (folders || []).map((path) => ({ path, name: folderName(path) }));
      state.library.folderCache.delete(folder.path);
      if (state.route.kind === 'folder' && state.route.path === folder.path) {
        state.route = { kind: 'queue' };
        state.library.folderTracks = [];
      }
      renderAll();
    },
  });
}

function createPlaylist() {
  state.modal = null;
  openModal({
    type: 'playlist-name',
    editing: false,
    name: '',
    values: { name: '' },
    onSave: async (name) => {
      const result = await api.playlists.create(name);
      if (!result?.ok) {
        state.modal.error = result?.error || 'Choose a playlist name.';
        renderModal(app);
        return;
      }
      state.library.playlists = result.playlists || await api.playlists.all();
      closeModal();
      selectPlaylist(result.playlist.id);
    },
  });
}

function renamePlaylist(id) {
  const playlist = state.library.playlists.find((item) => item.id === id);
  if (!playlist) return;
  openModal({
    type: 'playlist-name',
    editing: true,
    name: playlist.name,
    values: { name: playlist.name },
    onSave: async (name) => {
      const result = await api.playlists.rename(id, name);
      if (!result?.ok) {
        state.modal.error = result?.error || 'Choose a playlist name.';
        renderModal(app);
        return;
      }
      state.library.playlists = result.playlists || await api.playlists.all();
      if (state.settings['Fader.playingSourceID'] === id) {
        player.setSourceInfo('playlist', name, id);
      }
      closeModal();
      renderAll();
    },
  });
}

function confirmRemovePlaylist(id) {
  const playlist = state.library.playlists.find((item) => item.id === id);
  if (!playlist) return;
  openModal({
    type: 'confirm',
    title: 'Remove this playlist from Fader?',
    message: 'The original audio files will NOT be deleted!',
    confirmLabel: 'Remove Playlist',
    danger: true,
    onConfirm: async () => {
      closeModal();
      const result = await api.playlists.remove(id);
      if (result?.__error) {
        toast(result.message);
        return;
      }
      state.library.playlists = result.playlists || await api.playlists.all();
      if (state.route.kind === 'playlist' && state.route.id === id) state.route = { kind: 'queue' };
      state.selection.playlist.clear();
      renderAll();
      refreshSearchCounts();
    },
  });
}

async function addPathsToPlaylist(id, paths, slot = null) {
  if (!paths.length) return;
  const result = await api.playlists.addPaths(id, paths, slot);
  if (result?.__error) {
    toast(result.message);
    return;
  }
  state.library.playlists = result.playlists || await api.playlists.all();
  const playlist = state.library.playlists.find((item) => item.id === id);
  if (playlist) {
    for (const path of paths) {
      const track = computeSearchIndex().get(path);
      if (track) state.library.trackInfo.set(path, track);
    }
  }
  toast(`Added ${result.added} song${result.added === 1 ? '' : 's'} to ${playlist?.name || 'playlist'}.`);
  renderAll();
  refreshSearchCounts();
}

async function addTracksToPlaylist(id, tracks, slot = null) {
  await addPathsToPlaylist(id, tracks.map((track) => track.path), slot);
}

async function addQueueToPlaylist(id) {
  const playlist = state.library.playlists.find((item) => item.id === id);
  if (!playlist) return;
  await addPathsToPlaylist(id, player.queue.map((track) => track.path));
}

async function removePlaylistSelected(id) {
  const indexes = [...state.selection.playlist];
  if (!indexes.length) return;
  openModal({
    type: 'confirm',
    title: 'Remove selected songs from this playlist?',
    message: 'The original audio files will NOT be deleted!',
    confirmLabel: 'Remove Selected',
    danger: true,
    onConfirm: async () => {
      closeModal();
      const result = await api.playlists.removeIndexes(id, indexes);
      if (result?.__error) {
        toast(result.message);
        return;
      }
      state.library.playlists = result.playlists || await api.playlists.all();
      state.selection.playlist.clear();
      renderAll();
      refreshSearchCounts();
    },
  });
}

async function refreshPlaylist(id) {
  const playlist = state.library.playlists.find((item) => item.id === id);
  if (!playlist) return;
  state.playlistBusy.add(id);
  renderCenter({ preserveScroll: true });
  const result = await api.library.checkMissing(id);
  state.playlistBusy.delete(id);
  if (result?.__error) {
    toast(result.message);
    renderCenter({ preserveScroll: true });
    return;
  }
  if (result.unchecked > 0) {
    toast(`Refresh incomplete: ${result.unchecked} song(s) could not be checked. Nothing removed.`);
    renderCenter({ preserveScroll: true });
    return;
  }
  if (!result.missing.length) {
    toast('Playlist checked: all songs found.');
    renderCenter({ preserveScroll: true });
    return;
  }
  openModal({
    type: 'confirm',
    title: 'Remove missing songs from playlist?',
    message: `${result.missing.length} song(s) were not found. They may be temporarily unavailable on the network. Remove their references from this playlist? Original audio files will not be deleted.`,
    confirmLabel: 'Remove Missing Songs',
    cancelLabel: 'Keep All Songs',
    danger: true,
    onConfirm: async () => {
      closeModal();
      const removed = await api.playlists.removeMissing(id, result.missing);
      if (removed?.__error) {
        toast(removed.message);
        return;
      }
      state.library.playlists = removed.playlists || await api.playlists.all();
      state.selection.playlist.clear();
      renderAll();
      refreshSearchCounts();
      toast(`Removed ${removed.removed} missing song(s) from playlist.`);
    },
  });
  renderCenter({ preserveScroll: true });
}

// ---------------------------------------------------------------------------
// queue actions

function playFolderAll(path, startingAt = 0) {
  const tracks = state.library.folderTracks;
  if (!tracks.length) return;
  player.setSourceInfo('folder', folderName(path), path);
  player.playFolder(tracks, startingAt);
  patchSettings({ 'Fader.playerMode': 'music', 'Fader.lastSource': 'music' });
  state.view.mode = 'music';
  radio.stopForMusic();
  renderAll();
}

function playFolderTrack(path, index) {
  const tracks = state.library.folderTracks;
  if (!tracks[index]) return;
  state.selection.folder = new Set([tracks[index].path]);
  player.setSourceInfo('folder', folderName(path), path);
  player.playFolder(tracks, index);
  state.view.mode = 'music';
  radio.stopForMusic();
  renderAll();
}

function playPlaylist(playlistId, startingAt = null) {
  const playlist = state.library.playlists.find((item) => item.id === playlistId);
  if (!playlist) return;
  const entries = buildPlaylistEntriesFromLocal(playlist);
  if (!entries.length) return;
  let index = 0;
  if (startingAt != null) {
    const found = entries.findIndex((entry) => entry.originalIndex === startingAt);
    if (found < 0) return;
    index = found;
  }
  player.setSourceInfo('playlist', playlist.name, playlist.id);
  player.playFolder(entries.map((entry) => entry.track), index);
  state.view.mode = 'music';
  radio.stopForMusic();
  renderAll();
}

function playQueueTrack(index) {
  if (!player.queue[index]) return;
  player.playQueueIndex(index);
  state.view.mode = 'music';
  radio.stopForMusic();
  renderAll();
}

function playSearchTrack(path) {
  if (player.currentTrack?.path === path) {
    player.togglePlay();
    renderAll();
    return;
  }
  let index = player.queue.findIndex((track) => track.path === path);
  if (index < 0) {
    const track = computeSearchIndex().get(path);
    if (!track) return;
    player.append([track]);
    index = player.queue.findIndex((item) => item.path === path);
  }
  if (index >= 0) {
    player.playQueueIndex(index);
    state.view.mode = 'music';
    radio.stopForMusic();
    renderAll();
  }
}

function rowTrackFromRow(row) {
  const kind = row.getAttribute('data-row-kind');
  const path = row.getAttribute('data-path');
  const index = Number(row.getAttribute('data-index'));
  if (kind === 'queue') return { kind, index, track: player.queue[index] };
  if (kind === 'folder') return { kind, index, track: state.library.folderTracks[index] };
  if (kind === 'playlist') {
    if (state.route.kind !== 'playlist') return null;
    const playlist = state.library.playlists.find((item) => item.id === state.route.id);
    if (!playlist) return null;
    const entry = buildPlaylistEntriesFromLocal(playlist).find((item) => item.originalIndex === index);
    return { kind, index, track: entry?.track };
  }
  if (kind === 'search') {
    const track = computeSearchIndex().get(path);
    return { kind, path, track };
  }
  return null;
}

function trackActionMenu(kind, index, path, anchor) {
  if (kind === 'playlist' && state.route.kind === 'playlist') {
    const playlistId = state.route.id;
    const entry = buildPlaylistEntriesFromLocal(state.library.playlists.find((item) => item.id === playlistId))
      .find((item) => item.originalIndex === index);
    showPopover(anchor, [
      { label: 'Add to Current Queue', iconName: 'plusCircle', action: () => { player.append([entry.track]); renderAll(); } },
      { label: 'Copy to Playlist…', iconName: 'textBadgePlus', action: () => choosePlaylistForTrack(entry.track, anchor, false) },
      { separator: true },
      { label: 'Remove from Playlist', iconName: 'trash', danger: true, action: async () => {
        const result = await api.playlists.removeIndex(playlistId, index);
        if (result?.__error) return toast(result.message);
        state.library.playlists = result.playlists || await api.playlists.all();
        state.selection.playlist.clear();
        renderAll();
      } },
    ]);
    return;
  }
  if (kind === 'queue') {
    const track = player.queue[index];
    if (!track) return;
    showPopover(anchor, [
      { label: 'Add to Playlist…', iconName: 'textBadgePlus', action: () => choosePlaylistForTrack(track, anchor, false) },
      { label: 'Go to Playing', iconName: 'scope', action: goToPlaying },
      { separator: true },
      { label: 'Remove from Current Queue', iconName: 'minusCircle', danger: true, action: () => {
        player.removeIndexes([index]);
        state.selection.queue.delete(track.id);
        renderAll();
      } },
    ]);
    return;
  }
  if (kind === 'folder') {
    const track = state.library.folderTracks[index];
    if (!track) return;
    choosePlaylistForTrack(track, anchor, true);
    return;
  }
  if (kind === 'search') {
    const track = computeSearchIndex().get(path);
    if (!track) return;
    choosePlaylistForTrack(track, anchor, true);
  }
}

function choosePlaylistForTrack(track, anchor, includeQueue) {
  if (!track) return;
  const items = [];
  if (includeQueue) {
    items.push({ label: 'Add to Current Queue', iconName: 'plusCircle', action: () => {
      player.append([track]);
      toast('Added to Current Queue.');
      renderAll();
    } });
    if (items.length) items.push({ separator: true });
  }
  if (!state.library.playlists.length) {
    items.push({ label: 'Create a playlist first', disabled: true });
  } else {
    for (const playlist of state.library.playlists) {
      if (playlist.trackPaths.includes(track.path)) continue;
      items.push({ label: playlist.name, iconName: 'musicNoteList', action: () => addTracksToPlaylist(playlist.id, [track]) });
    }
    if (items.filter((item) => !item.separator && !item.disabled).length === 0) {
      items.push({ label: 'Already in all playlists', disabled: true });
    }
  }
  showPopover(anchor, items);
}

// ---------------------------------------------------------------------------
// popovers and modals

function showPopover(anchor, items) {
  closePopover();
  if (!items || !items.length) return;
  const pop = document.createElement('div');
  pop.className = 'popover';
  pop.setAttribute('role', 'menu');
  for (const item of items) {
    if (item.separator) {
      const divider = document.createElement('div');
      divider.className = 'popover-separator';
      pop.appendChild(divider);
      continue;
    }
    const button = document.createElement('button');
    button.className = `popover-item ${item.danger ? 'danger' : ''}`;
    button.disabled = Boolean(item.disabled);
    button.innerHTML = `${item.iconName ? icon(item.iconName, 14) : '<span style="width:14px"></span>'}
      <span>${esc(item.label)}</span>`;
    if (!item.disabled) {
      button.addEventListener('click', () => {
        closePopover();
        item.action?.();
      });
    }
    pop.appendChild(button);
  }
  document.body.appendChild(pop);
  const rect = anchor.getBoundingClientRect();
  const popRect = pop.getBoundingClientRect();
  let left = Math.min(rect.left, window.innerWidth - popRect.width - 10);
  let top = rect.bottom + 5;
  if (top + popRect.height > window.innerHeight - 8) top = Math.max(8, rect.top - popRect.height - 5);
  pop.style.left = `${Math.max(8, left)}px`;
  pop.style.top = `${top}px`;
  app.popover = pop;
  setTimeout(() => {
    const close = (event) => {
      if (!pop.contains(event.target)) {
        closePopover();
        document.removeEventListener('mousedown', close, true);
      }
    };
    document.addEventListener('mousedown', close, true);
    pop.dataset.closer = '1';
  }, 0);
}

function closePopover() {
  if (app.popover) {
    app.popover.remove();
    app.popover = null;
  }
  document.querySelectorAll('.popover').forEach((node) => node.remove());
}

function openModal(config) {
  state.modal = config;
  renderModal(app);
}

function closeModal() {
  state.modal = null;
  renderModal(app);
}

function bindModal(modal) {
  const root = document.getElementById('modal-root');
  if (!root) return;
  root.querySelectorAll('[data-modal-field]').forEach((input) => {
    input.addEventListener('input', () => {
      if (!state.modal) return;
      if (!state.modal.values) state.modal.values = {};
      state.modal.values[input.dataset.modalField] = input.value;
      if (state.modal.type === 'station-editor') validateStationEditorModal();
    });
    input.addEventListener('keydown', (event) => {
      if (event.key === 'Enter' && state.modal?.type === 'playlist-name') {
        event.preventDefault();
        root.querySelector('[data-action="save-playlist-name"]')?.click();
      }
    });
  });
  if (modal.type === 'playlist-name') {
    const input = root.querySelector('[data-modal-field="name"]');
    input?.focus();
    input?.select();
  }
  if (modal.type === 'station-editor') {
    const input = root.querySelector('[data-modal-field="name"]');
    if (!modal.station) input?.focus();
    validateStationEditorModal();
  }
}

function validateStationEditorModal() {
  const modal = state.modal;
  if (!modal || modal.type !== 'station-editor') return;
  const values = modal.values;
  const urlValid = !values.url || /^https:\/\/[^\s]+$/i.test(values.url.trim());
  const logoValid = !values.logo || /^https:\/\/[^\s]+$/i.test(values.logo.trim());
  const canSave = Boolean(values.name.trim()) && urlValid && logoValid;
  const save = document.querySelector('[data-action="save-station"]');
  if (save) save.disabled = !canSave;
  const test = document.querySelector('[data-action="test-stream"]');
  if (test) test.disabled = !values.url || !urlValid;
  const urlField = document.querySelector('[data-modal-field="url"]')?.closest('.field');
  if (urlField) {
    let error = urlField.querySelector('.field-error');
    if (values.url && !urlValid) {
      if (!error) {
        error = document.createElement('span');
        error.className = 'field-error';
        urlField.querySelector('input')?.insertAdjacentElement('afterend', error);
      }
      error.textContent = 'Enter a valid HTTPS stream URL.';
    } else if (error) {
      error.remove();
    }
  }
  const logoField = document.querySelector('[data-modal-field="logo"]')?.closest('.field');
  if (logoField) {
    let error = logoField.querySelector('.field-error');
    if (values.logo && !logoValid) {
      if (!error) {
        error = document.createElement('span');
        error.className = 'field-error';
        logoField.querySelector('input')?.insertAdjacentElement('afterend', error);
      }
      error.textContent = 'Logos must use HTTPS.';
    } else if (error) {
      error.remove();
    }
  }
}

function toast(message) {
  if (!message) return;
  clearTimeout(state.toastTimer);
  const root = document.getElementById('toast-root');
  root.innerHTML = `<div class="toast">${esc(message)}</div>`;
  state.toastTimer = setTimeout(() => {
    root.innerHTML = '';
  }, 4200);
}

function openAppearance() {
  openModal({ type: 'appearance' });
}

async function openStationEditor(station) {
  const values = station ? {
    name: station.name,
    url: station.url,
    country: station.countryName || '',
    genre: station.genreLabel || '',
    logo: station.faviconURL || '',
    notes: station.description || '',
  } : { name: '', url: '', country: '', genre: '', logo: '', notes: '' };
  openModal({
    type: 'station-editor',
    station: station || null,
    values,
    testing: false,
    testResult: null,
    testOK: false,
    error: null,
  });
}

function editStation(station) {
  if (station) openStationEditor(station);
}

function deleteCustomStation(station) {
  openModal({
    type: 'confirm',
    title: 'Delete this station?',
    message: `Remove “${station.name}” from My Stations? Its radio history and favorites entry are kept only if they are separate stations.`,
    confirmLabel: 'Delete Station',
    danger: true,
    onConfirm: async () => {
      closeModal();
      const result = await radio.removeCustom(station.id);
      if (result?.__error) {
        toast(result.message);
        return;
      }
      if (state.radioRoute.kind === 'station' && state.radioRoute.station.id === station.id) {
        state.radioRoute = { kind: 'home' };
        state.radioHistory = [];
        patchSettings({ 'Fader.radio.lastRoute': 'home', 'Fader.radio.lastStation': null });
      }
      if (state.radioInspector?.id === station.id) state.radioInspector = null;
      renderAll();
    },
  });
}

// ---------------------------------------------------------------------------
// radio data

function radioListStateForRoute(spec) {
  return app.radioListState(spec);
}

async function loadRadioList(spec, list, reset) {
  if (!list) return;
  const request = ++list.request;
  const targetPage = reset ? 0 : list.page + 1;
  if (reset) {
    list.loading = true;
    list.error = null;
  } else {
    list.loadingMore = true;
  }
  if (state.view.radioOpen && state.radioRoute.kind === 'list' && specKey(state.radioRoute.spec) === specKey(spec)) {
    refreshRadioListBody(app);
  }
  let result;
  try {
    if (spec.kind === 'popular') {
      if (list.appliedSearch) {
        result = await api.radio.search({
          text: list.appliedSearch,
          page: targetPage,
          pageSize: 50,
          sort: list.sort,
        });
      } else {
        result = await api.radio.popular(60);
      }
    } else if (spec.kind === 'country') {
      result = await api.radio.search({
        text: list.appliedSearch,
        countryCode: spec.code,
        page: targetPage,
        pageSize: 50,
        sort: list.sort,
      });
    } else if (spec.kind === 'genre') {
      result = await api.radio.search({
        text: list.appliedSearch,
        tag: spec.tag,
        page: targetPage,
        pageSize: 50,
        sort: list.sort,
      });
    } else if (spec.kind === 'search') {
      result = await api.radio.search({
        text: list.appliedSearch || spec.text || '',
        page: targetPage,
        pageSize: 50,
        sort: list.sort,
      });
    } else {
      result = [];
    }
  } catch (error) {
    result = { __error: true, message: error.message };
  }
  if (request !== list.request) return;
  list.loading = false;
  list.loadingMore = false;
  list.loaded = true;
  if (result?.__error) {
    list.error = result.message || 'The radio directory is unreachable.';
    if (reset) {
      list.stations = [];
      list.hasMore = false;
    }
  } else if (!Array.isArray(result)) {
    list.error = 'The radio directory is unreachable.';
  } else {
    const values = result;
    if (reset) {
      list.stations = values;
    } else {
      const known = new Set(list.stations.map((station) => station.id));
      list.stations.push(...values.filter((station) => {
        if (known.has(station.id)) return false;
        known.add(station.id);
        return true;
      }));
    }
    list.page = targetPage;
    const pageable = specSupportsPaging(spec) || (spec.kind === 'popular' && Boolean(list.appliedSearch));
    list.hasMore = pageable && values.length >= 50;
    list.error = null;
    if (spec.kind === 'popular' && !list.appliedSearch) {
      list.hasMore = false;
      if (list.sort !== 'popularity') {
        list.stations = sortRadioLocally(list.stations, list.sort);
      }
    }
  }
  if (state.view.radioOpen && state.radioRoute.kind === 'list' && specKey(state.radioRoute.spec) === specKey(spec)) {
    refreshRadioListBody(app);
    bindRadioScrollLoad(spec);
  }
}

function sortRadioLocally(stations, sort) {
  if (sort === 'name') {
    return [...stations].sort((a, b) => a.name.localeCompare(b.name, 'en', { sensitivity: 'base' }));
  }
  if (sort === 'bitrate') {
    return [...stations].sort((a, b) => b.bitrateKbps - a.bitrateKbps);
  }
  return [...stations];
}

function radioListSearchInput(value) {
  const route = state.radioRoute;
  if (route.kind !== 'list') return;
  const spec = route.spec;
  const list = app.radioListState(spec);
  list.searchText = value;
  if (specIsLocal(spec)) {
    refreshRadioListBody(app);
    return;
  }
  if (list.searchTimer) clearTimeout(list.searchTimer);
  const query = value.trim();
  if (query === list.appliedSearch) return;
  list.searchTimer = setTimeout(() => {
    list.searchTimer = null;
    list.appliedSearch = query;
    list.stations = [];
    list.page = 0;
    list.hasMore = false;
    loadRadioList(spec, list, true);
  }, 350);
  refreshRadioListBody(app);
}

function setRadioSort(sort) {
  if (state.radioRoute.kind !== 'list') return;
  const spec = state.radioRoute.spec;
  const list = app.radioListState(spec);
  list.sort = sort;
  if (specSupportsPaging(spec) || spec.kind === 'popular' || list.appliedSearch) {
    list.page = 0;
    list.hasMore = false;
    list.stations = [];
    loadRadioList(spec, list, true);
  } else {
    list.stations = sortRadioLocally(list.stations, sort);
    refreshRadioListBody(app);
  }
}

function updateInspectorSelection() {
  const id = state.radioInspector?.id || null;
  for (const row of document.querySelectorAll('#center .radio-row')) {
    row.classList.toggle('inspected', Boolean(id) && row.dataset.stationId === id);
  }
}

function refreshRadioList() {
  if (state.radioRoute.kind === 'list') {
    refreshRadioListBody(app);
  }
}

function bindRadioScrollLoad(spec) {
  const listNode = document.querySelector('#center .radio-list');
  if (!listNode || listNode.dataset.scrollBound) return;
  listNode.dataset.scrollBound = '1';
  listNode.addEventListener('scroll', () => {
    if (state.radioRoute.kind !== 'list' || specKey(state.radioRoute.spec) !== specKey(spec)) return;
    const list = app.radioListState(spec);
    if (!list.hasMore || list.loading || list.loadingMore) return;
    if (listNode.scrollTop + listNode.clientHeight >= listNode.scrollHeight - 160) {
      loadRadioList(spec, list, false);
    }
  }, { passive: true });
}

function currentRadioSpecList() {
  if (state.radioRoute.kind !== 'list') return [];
  return visibleStations(app, state.radioRoute.spec);
}

function findStation(id) {
  const candidates = [
    state.radioRoute.kind === 'station' ? state.radioRoute.station : null,
    state.radioInspector,
    radio.station,
    ...radio.favorites,
    ...radio.custom,
    ...radio.recent,
    ...(radio.activeList?.stations || []),
  ];
  for (const list of state.radioLists.values()) candidates.push(...list.stations);
  for (const entry of state.radioMore.values()) candidates.push(...(entry.stations || []));
  for (const station of candidates) {
    if (station?.id === id) return station;
  }
  const stored = state.settings['Fader.radio.lastStation'];
  if (stored?.id === id) return stored;
  if (state.radioRoute.kind === 'station' && state.radioRoute.station.id === id) return state.radioRoute.station;
  return null;
}

async function ensureFacets(force = false) {
  if (!force && (state.facets.loaded || state.facets.loading)) return;
  state.facets.loading = true;
  state.facets.error = null;
  const [countriesResult, genresResult] = await Promise.allSettled([
    api.radio.countries(250),
    api.radio.genres(250),
  ]);
  const countries = countriesResult.status === 'fulfilled' && !countriesResult.value?.__error
    ? countriesResult.value : null;
  const genres = genresResult.status === 'fulfilled' && !genresResult.value?.__error
    ? genresResult.value : null;
  if (countries) state.facets.countries = countries;
  if (genres) state.facets.genres = genres;
  if (!countries || !genres) {
    state.facets.error = (countriesResult.value?.message || genresResult.value?.message
      || 'The radio directory is unreachable.');
  }
  state.facets.loading = false;
  state.facets.loaded = Boolean(countries && genres);
  if (state.view.radioOpen) {
    if (state.radioRoute.kind === 'home') renderCenter({ preserveScroll: true });
    else if (state.radioRoute.kind === 'facets') refreshFacetDOM();
  }
}

function refreshFacetDOM() {
  if (state.radioRoute.kind !== 'facets') return;
  const current = document.getElementById('facet-list');
  const temp = document.createElement('div');
  temp.innerHTML = radioCenterHTML(app);
  const next = temp.querySelector('#facet-list');
  if (!current && next && state.view.radioOpen && state.radioRoute.kind === 'facets') {
    renderCenter({ preserveScroll: false });
    return;
  }
  if (current && next) {
    const scrollTop = current.scrollTop;
    current.replaceWith(next);
    next.scrollTop = scrollTop;
  }
  const count = document.querySelector('[data-facet-count]');
  if (count) {
    const facet = state.radioRoute.facet;
    const source = facet === 'countries' ? state.facets.countries.filter((item) => item.code) : state.facets.genres;
    const query = fold(state.searches.facets);
    const visible = query ? source.filter((item) => fold(item.name).includes(query)) : source;
    count.textContent = state.facets.loading ? 'Loading…' : `${visible.length} ${visible.length === 1 ? 'entry' : 'entries'}`;
  }
}

async function loadMoreStations(station) {
  if (!station?.countryCode) return;
  const id = station.id;
  const existing = state.radioMore.get(id);
  if (existing && (existing.loading || existing.loaded)) return;
  state.radioMore.set(id, { loading: true, stations: [] });
  try {
    const values = await api.radio.search({
      countryCode: station.countryCode,
      page: 0,
      pageSize: 8,
      sort: 'popularity',
    });
    const stations = !values?.__error && Array.isArray(values)
      ? values.filter((item) => item.id !== id) : [];
    state.radioMore.set(id, { loading: false, loaded: true, stations });
  } catch {
    state.radioMore.set(id, { loading: false, loaded: true, stations: [] });
  }
  if (state.view.radioOpen && state.radioRoute.kind === 'station' && state.radioRoute.station.id === id) {
    renderCenter({ preserveScroll: true });
  }
}

// ---------------------------------------------------------------------------
// radio navigation and playback

function openRadio(route = { kind: 'home' }) {
  route = validateRadioRoute(route);
  if (state.view.radioOpen && route !== state.radioRoute) {
    if (route.kind === 'home') {
      state.radioHistory = [];
    } else if (state.radioRoute) {
      state.radioHistory.push(state.radioRoute);
      if (state.radioHistory.length > 40) state.radioHistory.shift();
    }
  } else if (route.kind === 'home') {
    state.radioHistory = [];
  }
  state.radioRoute = route;
  state.view.radioOpen = true;
  state.globalSearchActive = false;
  state.globalSearchText = '';
  state.radioInspector = null;
  saveRadioRoute();
  if (route.kind === 'list') {
    const list = app.radioListState(route.spec);
    app.ensureRadioList(route.spec, list);
  }
  if (route.kind === 'facets') ensureFacets();
  if (route.kind === 'home') ensureFacets();
  if (!state.lite) {
    renderAll();
  } else {
    renderLite();
  }
}

function validateRadioRoute(route) {
  if (!route || !route.kind) return { kind: 'home' };
  if (route.kind === 'station' && (!route.station?.id || !route.station?.url)) return { kind: 'home' };
  if (route.kind === 'list' && !route.spec) return { kind: 'home' };
  if (route.kind === 'facets' && !['countries', 'genres'].includes(route.facet)) return { kind: 'home' };
  return route;
}

function radioBack() {
  if (state.radioHistory.length) {
    state.radioRoute = state.radioHistory.pop();
  } else {
    state.radioRoute = { kind: 'home' };
  }
  state.radioInspector = null;
  saveRadioRoute();
  renderAll();
  if (state.radioRoute.kind === 'list') {
    const list = app.radioListState(state.radioRoute.spec);
    app.ensureRadioList(state.radioRoute.spec, list);
  }
  if (state.radioRoute.kind === 'facets' || state.radioRoute.kind === 'home') ensureFacets();
}

function radioHome() {
  openRadio({ kind: 'home' });
}

function openRadioSpec(kind) {
  if (kind === 'favorites' || kind === 'recent' || kind === 'custom' || kind === 'popular') {
    openRadio({ kind: 'list', spec: { kind } });
    return;
  }
  const spec = { kind };
  openRadio({ kind: 'list', spec });
}

function openRadioCountry(code, name) {
  if (!code) return;
  openRadio({ kind: 'list', spec: { kind: 'country', code, name: name || code } });
}

function openRadioGenre(tag) {
  if (!tag) return;
  openRadio({ kind: 'list', spec: { kind: 'genre', tag } });
}

function openStationFromList(station, { forcePage = false } = {}) {
  if (!station) return;
  if (!forcePage && state.settings['Fader.premium.showQueuePanel'] && !state.lite) {
    state.radioInspector = station;
    if (!state.view.radioOpen) state.view.radioOpen = true;
    renderQueuePanel({ preserveScroll: true });
    renderSidebar();
    updateInspectorSelection();
    return;
  }
  state.radioInspector = null;
  openRadio({ kind: 'station', station });
}

async function playRadioStation(station, options = {}) {
  if (!station) return;
  if (radio.station?.id === station.id && radio.isPlaying) {
    await radio.togglePlayPause();
    state.radioInspector = null;
    openRadio({ kind: 'station', station });
    renderAll();
    return;
  }
  let list = null;
  let index = 0;
  let title = station.name;
  let origin = 'other';
  if (state.view.radioOpen && state.radioRoute.kind === 'list') {
    const spec = state.radioRoute.spec;
    const stations = visibleStations(app, spec);
    const found = stations.findIndex((item) => item.id === station.id);
    if (found >= 0) {
      list = stations;
      index = found;
      title = specTitle(spec);
      origin = specOrigin(spec);
    }
  }
  if (!list && options.list?.length) {
    list = options.list;
    index = Math.max(0, list.findIndex((item) => item.id === station.id));
    title = options.title || station.name;
    origin = options.origin || 'other';
  }
  state.view.mode = 'radio';
  patchSettings({ 'Fader.playerMode': 'radio', 'Fader.lastSource': 'radio' });
  if (list && list.length > 1) {
    await radio.playList(list, index, title, origin);
  } else {
    await radio.play(station, { origin, title });
  }
  state.radioInspector = null;
  // Play always brings the station into the center pane, including when the
  // action starts from the Up Next panel.
  openRadio({ kind: 'station', station });
}

async function playRadioPage() {
  if (state.radioRoute.kind !== 'station') return;
  const station = state.radioRoute.station;
  if (radio.station?.id === station.id) await radio.togglePlayPause();
  else await playRadioStation(station);
  renderAll();
}

async function playRadioInspector() {
  if (!state.radioInspector) return;
  const station = state.radioInspector;
  if (radio.station?.id === station.id) await radio.togglePlayPause();
  else await playRadioStation(station, { list: radio.favorites, title: 'Favorites', origin: 'favorites' });
  renderAll();
}

async function playRadioUpNext(station) {
  if (!station) return;
  if (radio.station?.id === station.id) {
    await radio.togglePlayPause();
  } else if (radio.activeList?.stations?.some((item) => item.id === station.id)) {
    const list = radio.activeList;
    await radio.playList(list.stations, list.stations.findIndex((item) => item.id === station.id), list.title, list.origin);
  } else {
    await radio.play(station, { origin: 'favorites' });
  }
  state.radioInspector = null;
  openRadio({ kind: 'station', station });
  renderAll();
}

async function toggleFavoriteStation(station) {
  if (!station) return;
  await radio.toggleFavorite(station);
  renderAll();
}

function radioStationMenu(anchor, station) {
  if (!station) return;
  const items = [
    { label: 'Play Station', iconName: 'play', action: () => playRadioStation(station) },
    { label: 'Copy Stream URL', iconName: 'external', action: async () => {
      await api.copyText(station.url);
      toast('Stream URL copied.');
    } },
  ];
  if (/^https:\/\//i.test(station.homepage || '')) {
    items.push({ label: 'Open Homepage', iconName: 'arrowUpRight', action: () => api.radio.openHomepage(station.homepage) });
  }
  if (station.manual) {
    items.push({ separator: true });
    items.push({ label: 'Edit Station…', iconName: 'pencil', action: () => openStationEditor(station) });
    items.push({ label: 'Delete Station', iconName: 'trash', danger: true, action: () => deleteCustomStation(station) });
  }
  showPopover(anchor, items);
}

async function showRadioFavorite(station) {
  await toggleFavoriteStation(station);
}

function radioSortMenu(anchor) {
  if (state.radioRoute.kind !== 'list') return;
  const list = app.radioListState(state.radioRoute.spec);
  const items = ['popularity', 'name', 'bitrate'].map((sort) => ({
    label: sort === 'popularity' ? 'Popularity' : (sort === 'name' ? 'Name' : 'Bitrate'),
    iconName: list.sort === sort ? 'check' : null,
    action: () => setRadioSort(sort),
  }));
  showPopover(anchor, items);
}

// ---------------------------------------------------------------------------
// station editor

async function saveStationEditor() {
  const modal = state.modal;
  if (!modal || modal.type !== 'station-editor') return;
  const values = modal.values;
  const name = values.name.trim();
  if (!name) return toast('Enter a station name.');
  if (!/^https:\/\/[^\s]+$/i.test(values.url.trim())) return toast('Enter a valid HTTPS stream URL.');
  if (values.logo.trim() && !/^https:\/\/[^\s]+$/i.test(values.logo.trim())) return toast('Logos must use HTTPS.');
  const payload = {
    name,
    url: values.url.trim(),
    faviconURL: values.logo.trim() || null,
    country: values.country,
    genre: values.genre,
    description: values.notes,
  };
  const result = modal.station
    ? await radio.updateCustom(modal.station.id, payload)
    : await radio.addCustom(payload);
  if (!result?.ok) {
    modal.error = result?.error || result?.message || 'The station could not be saved.';
    renderModal(app);
    return;
  }
  if (result.station) {
    if (state.radioRoute.kind === 'station' && state.radioRoute.station.id === result.station.id) {
      state.radioRoute = { kind: 'station', station: result.station };
      saveRadioRoute();
    }
    if (state.radioInspector?.id === result.station.id) state.radioInspector = result.station;
  }
  closeModal();
  toast(modal.station ? 'Station updated.' : 'Station added.');
  renderAll();
}

async function testStationStream() {
  const modal = state.modal;
  if (!modal || modal.type !== 'station-editor') return;
  modal.testing = true;
  modal.testResult = null;
  renderModal(app);
  const result = await api.radio.testStream(modal.values.url);
  modal.testing = false;
  modal.testOK = Boolean(result?.ok);
  modal.testResult = result?.detail || (result?.ok ? 'Stream reachable' : 'Station could not be reached');
  renderModal(app);
}

// ---------------------------------------------------------------------------
// queue transfer / lite

function showLite() {
  if (state.lite) return;
  state.lite = true;
  api.setWindowMode('lite').catch(() => {});
  renderLite();
}

function showFull() {
  if (!state.lite) return;
  if (player.isFinderPlayback && player.currentTrack) {
    beginQueueTransfer([], { includeCurrent: true });
    return;
  }
  state.lite = false;
  api.setWindowMode('full').catch(() => {});
  renderFullShell();
  renderAll();
}

function beginQueueTransfer(tracks, { includeCurrent = true } = {}) {
  const current = includeCurrent ? player.currentTrack : null;
  const all = [];
  const seen = new Set();
  if (current) {
    all.push(current);
    seen.add(current.path);
  }
  for (const track of tracks) {
    if (!seen.has(track.path)) {
      seen.add(track.path);
      all.push(track);
    }
  }
  if (!all.length) {
    showFullDirect();
    return;
  }
  if (!player.queue.length) {
    applyQueueTransfer(all, 'append', current);
    return;
  }
  state.pendingTransfer = { tracks: all, currentPath: current?.path || null };
  state.lite = false;
  api.setWindowMode('full').catch(() => {});
  renderFullShell();
  renderAll();
  openModal({
    type: 'queue-transfer',
    count: all.length,
    detail: `Current Queue contains ${player.queue.length} tracks.`,
  });
}

function showFullDirect() {
  state.lite = false;
  api.setWindowMode('full').catch(() => {});
  renderFullShell();
  renderAll();
}

function applyQueueTransfer(tracks, choice, current = null) {
  const currentTrack = current || (state.pendingTransfer?.currentPath
    ? tracks.find((track) => track.path === state.pendingTransfer.currentPath)
    : null);
  if (choice === 'replace') {
    player.replaceQueueFromLite(tracks);
  } else if (choice === 'append') {
    player.append(tracks);
  }
  if (currentTrack && player.isFinderPlayback) {
    player.attachLitePlaybackToQueue(currentTrack.path);
  }
  state.pendingTransfer = null;
  closeModal();
  showFullDirect();
  toast(choice === 'replace'
    ? `Current Queue replaced: ${player.queue.length} tracks.`
    : `Added ${tracks.length} track${tracks.length === 1 ? '' : 's'} to Current Queue.`);
  renderAll();
}

function musicOrRadioPlayPause() {
  if (state.view.mode === 'radio') radio.togglePlayPause();
  else player.togglePlay();
}

// ---------------------------------------------------------------------------
// event handling

function closestAction(target) {
  return target.closest?.('[data-action]') || null;
}

function onDocumentClick(event) {
  const actionEl = closestAction(event.target);
  if (!actionEl) {
    const row = event.target.closest?.('.track-row[data-row-kind]');
    if (row) selectTrackRow(row, event);
    return;
  }
  if (actionEl.dataset.action === 'modal-backdrop') {
    if (event.target === actionEl) closeModal();
    return;
  }
  const action = actionEl.dataset.action;
  if (event.target.closest('a[href]')) event.preventDefault();
  handleAction(action, actionEl, event);
}

async function handleAction(action, element, event) {
  const path = element.dataset.path;
  const index = Number(element.dataset.index);
  const id = element.dataset.id;
  switch (action) {
    case 'modal-backdrop': closeModal(); return;
    case 'close-modal': closeModal(); return;
    case 'set-theme': {
      const theme = element.dataset.theme || 'system';
      patchSettings({ 'Fader.appearance.mode': theme });
      applyTheme();
      renderAll();
      if (state.modal?.type === 'appearance') renderModal(app);
      return;
    }
    case 'reset-appearance': {
      const settings = await api.resetAppearance();
      if (settings && !settings.__error) state.settings = settings;
      applyTheme();
      renderAll();
      if (state.modal?.type === 'appearance') renderModal(app);
      return;
    }
    case 'save-playlist-name': {
      const name = state.modal?.values?.name ?? document.querySelector('[data-modal-field="name"]')?.value ?? '';
      await state.modal?.onSave?.(name);
      return;
    }
    case 'test-stream': await testStationStream(); return;
    case 'save-station': await saveStationEditor(); return;
    case 'transfer-append':
      if (state.pendingTransfer) applyQueueTransfer(state.pendingTransfer.tracks, 'append');
      return;
    case 'transfer-replace':
      if (state.pendingTransfer) applyQueueTransfer(state.pendingTransfer.tracks, 'replace');
      return;
    case 'transfer-cancel':
      state.pendingTransfer = null;
      closeModal();
      showFullDirect();
      return;
    case 'confirm-modal':
      await state.modal?.onConfirm?.();
      return;
    case 'confirm-reduction':
      await state.modal?.onConfirm?.();
      return;

    case 'toggle-sidebar': toggleSidebar(); return;
    case 'toggle-queue': toggleQueuePanel(); return;
    case 'toggle-folders': {
      patchSettings({ 'Fader.sidebar.foldersCollapsed': !state.settings['Fader.sidebar.foldersCollapsed'] });
      renderSidebar();
      return;
    }
    case 'toggle-radio': {
      patchSettings({ 'Fader.sidebar.radioCollapsed': !state.settings['Fader.sidebar.radioCollapsed'] });
      renderSidebar();
      return;
    }
    case 'toggle-playlists': {
      patchSettings({ 'Fader.sidebar.playlistsCollapsed': !state.settings['Fader.sidebar.playlistsCollapsed'] });
      renderSidebar();
      return;
    }
    case 'folder-select': await selectFolder(path); return;
    case 'folder-menu': openFolderMenu(element, path); return;
    case 'playlist-select': selectPlaylist(id); return;
    case 'playlist-rename': renamePlaylist(id); return;
    case 'playlist-remove': confirmRemovePlaylist(id); return;
    case 'playlist-new': createPlaylist(); return;
    case 'add-folder': chooseFolderForLibrary(); return;
    case 'queue-select': selectQueue(); return;

    case 'mode': setMode(element.dataset.mode); return;
    case 'play-pause': player.togglePlay(); return;
    case 'previous': player.previous(); return;
    case 'next': player.next(true); return;
    case 'shuffle': player.toggleShuffle(); return;
    case 'repeat': player.cycleRepeat(); return;
    case 'mute':
      player.toggleMute();
      if (state.lite) renderLite(); else renderBottomBar();
      return;
    case 'go-playing': goToPlaying(); return;
    case 'panel-help': state.panelHelp = !state.panelHelp; renderQueuePanel({ preserveScroll: true }); return;
    case 'panel-mode': state.queuePanelMode = Number(element.dataset.mode); renderQueuePanel({ preserveScroll: true }); return;
    case 'panel-play': {
      const mode = Number(element.dataset.mode);
      const idx = Number(element.dataset.index);
      if (mode === 1) {
        if (player.currentTrack?.path === player.queue[idx]?.path) player.togglePlay();
        else playQueueTrack(idx);
      } else if (player.isFinderPlayback || player.isFolderPlayback) {
        if (player.currentIndex === idx) player.togglePlay();
        else { player.playIndex(idx); renderAll(); }
      } else {
        playQueueTrack(idx);
      }
      return;
    }

    case 'queue-add-playlist': queueAddSelectedToPlaylist(element); return;
    case 'queue-remove-selected': confirmRemoveQueueSelected(); return;
    case 'queue-clear': confirmClearQueue(); return;
    case 'track-add-queue': addTrackToQueue(element.dataset.kind, index, path); return;
    case 'track-remove-queue': {
      const track = player.queue[index];
      if (track) {
        player.removeIndexes([index]);
        state.selection.queue.delete(track.id);
        renderAll();
      }
      return;
    }
    case 'track-select': {
      const row = element.closest?.('.track-row[data-row-kind]');
      if (row) {
        selectTrackRow(row, {
          ctrlKey: true,
          metaKey: false,
          shiftKey: Boolean(event?.shiftKey),
        });
      }
      return;
    }
    case 'track-play': playTrackButton(element); return;
    case 'track-menu': {
      const kind = element.dataset.kind;
      trackActionMenu(kind, index, path, element);
      return;
    }
    case 'track-go-menu': goToSongPopover(computeSearchIndex().get(path), element); return;
    case 'search-play': playSearchTrack(path); return;

    case 'folder-play': playFolderAll(state.route.path); return;
    case 'folder-add-menu': folderAddMenu(element); return;
    case 'folder-queue-menu': folderQueueMenu(element); return;
    case 'folder-refresh': smartRefreshFolder(path, element); return;
    case 'folder-rescan': fullRescanFolder(path); return;
    case 'folder-remove': {
      const folder = state.library.folders.find((item) => item.path === path);
      if (folder) confirmRemoveFolder(folder);
      return;
    }

    case 'playlist-play': playPlaylist(state.route.id); return;
    case 'playlist-add-queue': addQueueToPlaylist(state.route.id); return;
    case 'playlist-refresh': refreshPlaylist(state.route.id); return;
    case 'playlist-remove-selected': removePlaylistSelected(state.route.id); return;

    case 'clear-global-search': clearGlobalSearch(); return;
    case 'clear-queue-search': state.searches.queue = ''; renderCenter({ preserveScroll: true }); return;
    case 'clear-folder-search': state.searches.folder = ''; renderCenter({ preserveScroll: true }); return;
    case 'clear-playlist-search': state.searches.playlist = ''; renderCenter({ preserveScroll: true }); return;
    case 'clear-panel-search': {
      state.searches.panel = '';
      const input = document.querySelector('[data-input="panel-search"]');
      if (input) input.value = '';
      refreshPanelList();
      syncSearchClear(input, 'clear-panel-search');
      return;
    }
    case 'clear-radio-home-search': state.searches.radioHome = ''; renderCenter({ preserveScroll: true }); return;
    case 'clear-facet-search': {
      state.searches.facets = '';
      const input = document.querySelector('[data-input="facet-search"]');
      if (input) input.value = '';
      refreshFacetDOM();
      syncSearchClear(input, 'clear-facet-search');
      return;
    }
    case 'clear-radio-search': {
      if (state.radioRoute.kind === 'list') {
        const list = app.radioListState(state.radioRoute.spec);
        list.searchText = '';
        const input = document.querySelector('[data-input="radio-list-search"]');
        if (input) input.value = '';
        if (list.searchTimer) { clearTimeout(list.searchTimer); list.searchTimer = null; }
        if (specIsLocal(state.radioRoute.spec)) {
          refreshRadioListBody(app);
        } else {
          list.appliedSearch = '';
          list.stations = [];
          list.page = 0;
          loadRadioList(state.radioRoute.spec, list, true);
        }
        syncSearchClear(input, 'clear-radio-search');
      }
      return;
    }
    case 'clear-upnext-search': {
      state.searches.upnext = '';
      const input = document.querySelector('[data-input="upnext-search"]');
      if (input) input.value = '';
      refreshUpNextList();
      syncSearchClear(input, 'clear-upnext-search');
      return;
    }

    case 'radio-open': {
      if (state.view.mode !== 'radio') setMode('radio', { navigate: false });
      if (!state.view.radioOpen) openRadio(state.radioRoute || { kind: 'home' });
      else renderAll();
      return;
    }
    case 'radio-home': state.view.radioOpen = true; radioHome(); return;
    case 'radio-back': radioBack(); return;
    case 'radio-list': openRadioSpec(element.dataset.spec || 'favorites'); return;
    case 'radio-facets': openRadio({ kind: 'facets', facet: element.dataset.facet || 'countries' }); return;
    case 'radio-country': openRadioCountry(element.dataset.code, element.dataset.name); return;
    case 'radio-genre': openRadioGenre(element.dataset.tag); return;
    case 'reload-facets': ensureFacets(true); return;
    case 'radio-retry':
      if (state.radioRoute.kind === 'list') {
        const list = app.radioListState(state.radioRoute.spec);
        loadRadioList(state.radioRoute.spec, list, true);
      } else if (radio.station) {
        radio.play(radio.station, { origin: radio.activeList?.origin || 'other' });
      }
      return;
    case 'radio-load-more': {
      if (state.radioRoute.kind === 'list') {
        const spec = state.radioRoute.spec;
        const list = app.radioListState(spec);
        if (list.hasMore && !list.loadingMore) loadRadioList(spec, list, false);
      }
      return;
    }
    case 'radio-sort-menu': radioSortMenu(element); return;
    case 'radio-station-open': {
      const station = findStation(element.dataset.stationId);
      if (!station) return;
      if (element.closest('#queue-panel')) openStationFromList(station, { forcePage: true });
      else openStationFromList(station);
      return;
    }
    case 'radio-play-station': {
      const station = findStation(element.dataset.stationId);
      if (station) {
        await playRadioStation(station);
      }
      return;
    }
    case 'radio-play-page': await playRadioPage(); return;
    case 'radio-play-inspector': await playRadioInspector(); return;
    case 'radio-play-pause':
      await radio.togglePlayPause();
      renderAll();
      return;
    case 'radio-stop': radio.stop(); renderAll(); return;
    case 'radio-next': await radio.next(); renderAll(); return;
    case 'radio-previous': await radio.previous(); renderAll(); return;
    case 'radio-favorite': {
      const station = findStation(element.dataset.stationId);
      if (station) await toggleFavoriteStation(station);
      return;
    }
    case 'radio-favorite-page': {
      if (state.radioRoute.kind === 'station') await toggleFavoriteStation(state.radioRoute.station);
      return;
    }
    case 'radio-favorite-inspector':
      if (state.radioInspector) await toggleFavoriteStation(state.radioInspector);
      return;
    case 'radio-station-menu':
      if (state.radioRoute.kind === 'station') radioStationMenu(element, state.radioRoute.station);
      return;
    case 'radio-inspector-close':
      state.radioInspector = null;
      renderQueuePanel({ preserveScroll: true });
      updateInspectorSelection();
      return;
    case 'radio-full-page': {
      const station = state.radioInspector;
      state.radioInspector = null;
      if (station) openStationFromList(station, { forcePage: true });
      return;
    }
    case 'radio-show-music': {
      radio.stop();
      setMode('music');
      selectQueue();
      return;
    }
    case 'radio-clear-recent':
      openModal({
        type: 'confirm',
        title: 'Clear Recently Played?',
        message: 'This removes every station from Recently Played. Favorites and custom stations are kept.',
        confirmLabel: 'Clear Recent',
        danger: true,
        onConfirm: async () => {
          closeModal();
          await radio.clearRecent();
          renderAll();
          refreshSearchCounts();
        },
      });
      return;
    case 'radio-clear-favorites':
      openModal({
        type: 'confirm',
        title: 'Clear Favorites?',
        message: 'This removes every favorite station. Recently played and custom stations are kept.',
        confirmLabel: 'Clear Favorites',
        danger: true,
        onConfirm: async () => {
          closeModal();
          await radio.clearFavorites();
          renderAll();
          refreshSearchCounts();
        },
      });
      return;
    case 'radio-mute': {
      radio.setVolume(radio.volume > 0 ? 0 : 0.9);
      renderAll();
      return;
    }
    case 'radio-upnext-help':
      toast('The station list that Next/Previous follow. Music queue is paused while radio plays.');
      return;
    case 'open-homepage':
      await api.radio.openHomepage(element.dataset.url);
      return;
    case 'add-station': openStationEditor(null); return;

    case 'lite-add': {
      const paths = await api.library.chooseAudio();
      if (!paths?.length) return;
      const tracks = await api.library.importPaths(paths);
      beginQueueTransfer(tracks || [], { includeCurrent: true });
      return;
    }
    case 'show-full': showFull(); return;
    case 'show-lite': showLite(); return;
    default:
      // Unknown action: ignore safely.
  }
}

function playTrackButton(element) {
  const kind = element.dataset.kind;
  const index = Number(element.dataset.index);
  if (kind === 'queue') {
    const track = player.queue[index];
    if (track && player.currentTrack?.path === track.path) player.togglePlay();
    else playQueueTrack(index);
  } else if (kind === 'folder') {
    const track = state.library.folderTracks[index];
    if (track && player.isFolderPlayback && player.currentTrack?.path === track.path) player.togglePlay();
    else playFolderTrack(state.route.path, index);
  } else if (kind === 'playlist') {
    const playlist = state.library.playlists.find((item) => item.id === state.route.id);
    if (!playlist) return;
    const entry = buildPlaylistEntriesFromLocal(playlist).find((item) => item.originalIndex === index);
    if (entry && player.isFolderPlayback && player.currentTrack?.path === entry.track.path) player.togglePlay();
    else playPlaylist(playlist.id, index);
  }
}

function addTrackToQueue(kind, index, path) {
  let track = null;
  if (kind === 'queue') track = player.queue[index];
  else if (kind === 'folder') track = state.library.folderTracks[index];
  else if (kind === 'playlist') {
    const playlist = state.library.playlists.find((item) => item.id === state.route.id);
    track = playlist ? buildPlaylistEntriesFromLocal(playlist).find((item) => item.originalIndex === index)?.track : null;
  } else if (kind === 'search') track = computeSearchIndex().get(path);
  if (!track) return;
  player.append([track]);
  toast('Added to Current Queue.');
  renderAll();
}

function selectTrackRow(row, event) {
  const kind = row.getAttribute('data-row-kind');
  const modifier = event.ctrlKey || event.metaKey;
  const shift = event.shiftKey;
  if (kind === 'queue') {
    const track = player.queue[Number(row.dataset.index)];
    if (!track) return;
    selectFromList(state.selection.queue, player.queue.map((item) => item.id), track.id, modifier, shift, state.anchors, 'queue');
  } else if (kind === 'folder') {
    const track = state.library.folderTracks[Number(row.dataset.index)];
    if (!track) return;
    selectFromList(state.selection.folder, state.library.folderTracks.map((item) => item.path), track.path, modifier, shift, state.anchors, 'folder');
  } else if (kind === 'playlist') {
    if (state.route.kind !== 'playlist') return;
    const playlist = state.library.playlists.find((item) => item.id === state.route.id);
    if (!playlist) return;
    const entries = buildPlaylistEntriesFromLocal(playlist);
    const original = Number(row.dataset.index);
    const ids = entries.map((entry) => String(entry.originalIndex));
    selectFromList(state.selection.playlist, ids, String(original), modifier, shift, state.anchors, 'playlist', true);
  } else if (kind === 'search') {
    const path = row.getAttribute('data-path');
    const shown = state.searchResult?.shown?.map((track) => track.path) || [];
    selectFromList(state.selection.global, shown, path, modifier, shift, state.anchors, 'global');
  }
  applySelectionClasses();
}

function selectFromList(set, order, value, modifier, shift, anchors, key, numeric = false) {
  const typedValue = numeric ? Number(value) : value;
  if (shift && anchors[key] != null) {
    const start = order.indexOf(String(anchors[key]));
    const end = order.indexOf(String(value));
    if (start >= 0 && end >= 0) {
      const range = order.slice(Math.min(start, end), Math.max(start, end) + 1).map((item) => numeric ? Number(item) : item);
      if (modifier) for (const item of range) set.add(item);
      else { set.clear(); for (const item of range) set.add(item); }
      return;
    }
  }
  if (modifier) {
    if (set.has(typedValue)) set.delete(typedValue);
    else set.add(typedValue);
  } else if (set.size === 1 && set.has(typedValue)) {
    set.clear();
  } else {
    set.clear();
    set.add(typedValue);
  }
  anchors[key] = numeric ? Number(value) : value;
}

function applySelectionClasses() {
  for (const row of document.querySelectorAll('.track-row[data-row-kind]')) {
    const kind = row.getAttribute('data-row-kind');
    let selected = false;
    if (kind === 'queue') {
      const track = player.queue[Number(row.dataset.index)];
      selected = Boolean(track && state.selection.queue.has(track.id));
    } else if (kind === 'folder') {
      selected = state.selection.folder.has(row.getAttribute('data-path'));
    } else if (kind === 'playlist') {
      selected = state.selection.playlist.has(Number(row.dataset.index));
    } else if (kind === 'search') {
      selected = state.selection.global.has(row.getAttribute('data-path'));
    }
    row.classList.toggle('selected', selected);
    const selector = row.querySelector('.row-select');
    if (selector) {
      selector.classList.toggle('selected', selected);
      selector.setAttribute('aria-pressed', selected ? 'true' : 'false');
    }
  }
  const queueCount = state.selection.queue.size;
  const playlistCount = state.selection.playlist.size;
  const queueAdd = document.querySelector('[data-action="queue-add-playlist"]');
  const queueRemove = document.querySelector('[data-action="queue-remove-selected"]');
  const playlistRemove = document.querySelector('[data-action="playlist-remove-selected"]');
  if (queueAdd) queueAdd.disabled = queueCount === 0;
  if (queueRemove) queueRemove.disabled = queueCount === 0;
  if (playlistRemove) playlistRemove.disabled = playlistCount === 0;
}

function onDocumentDoubleClick(event) {
  if (closestAction(event.target)) return;
  const row = event.target.closest?.('.track-row[data-row-kind]');
  if (row) {
    const kind = row.getAttribute('data-row-kind');
    const index = Number(row.dataset.index);
    const path = row.getAttribute('data-path');
    if (kind === 'queue') playQueueTrack(index);
    else if (kind === 'folder') playFolderTrack(state.route.path, index);
    else if (kind === 'playlist') playPlaylist(state.route.id, index);
    else if (kind === 'search') playSearchTrack(path);
    state.selection.queue.clear();
    state.selection.folder.clear();
    state.selection.playlist.clear();
    state.selection.global.clear();
    renderAll();
    return;
  }
  const panelRow = event.target.closest?.('.panel-row[data-index]');
  if (panelRow) {
    const mode = Number(panelRow.dataset.mode);
    const index = Number(panelRow.dataset.index);
    if (mode === 1) playQueueTrack(index);
    else if (player.isFinderPlayback || player.isFolderPlayback) { player.playIndex(index); renderAll(); }
    else playQueueTrack(index);
  }
}

const CLEAR_ACTIONS = {
  'global-search': 'clear-global-search',
  'queue-search': 'clear-queue-search',
  'folder-search': 'clear-folder-search',
  'playlist-search': 'clear-playlist-search',
  'panel-search': 'clear-panel-search',
  'radio-home-search': 'clear-radio-home-search',
  'radio-list-search': 'clear-radio-search',
  'facet-search': 'clear-facet-search',
  'upnext-search': 'clear-upnext-search',
};

function syncSearchClear(input, action) {
  if (!input) return;
  const box = input.closest('.search-box, .radio-search-field, .toolbar-search');
  if (!box) return;
  let button = box.querySelector(`[data-action="${action}"]`);
  if (input.value) {
    if (!button) {
      button = document.createElement('button');
      button.className = 'clear';
      button.dataset.action = action;
      button.title = 'Clear search';
      button.innerHTML = icon('xmarkCircle', 14);
      box.appendChild(button);
    }
  } else if (button) {
    button.remove();
  }
}

function onDocumentInput(event) {
  const input = event.target.closest?.('[data-input]');
  if (!input) return;
  const kind = input.dataset.input;
  const clearAction = CLEAR_ACTIONS[kind];
  if (clearAction) syncSearchClear(input, clearAction);
  const value = input.value;
  if (kind === 'global-search') {
    state.globalSearchText = value;
    state.globalSearchActive = Boolean(value.trim());
    if (state.globalSearchActive) {
      state.view.radioOpen = false;
      state.radioInspector = null;
      renderCenter({ preserveScroll: false });
      state.searchBusy = true;
      refreshSearchCounts();
      searchDebounce();
    } else {
      state.searchResult = null;
      state.searchBusy = false;
      renderCenter({ preserveScroll: false });
      refreshSearchCounts();
    }
    return;
  }
  if (kind === 'queue-search') { state.searches.queue = value; refreshMusicList(); return; }
  if (kind === 'folder-search') { state.searches.folder = value; refreshMusicList(); return; }
  if (kind === 'playlist-search') { state.searches.playlist = value; refreshMusicList(); return; }
  if (kind === 'panel-search') { state.searches.panel = value; refreshPanelList(); return; }
  if (kind === 'upnext-search') { state.searches.upnext = value; refreshUpNextList(); return; }
  if (kind === 'radio-home-search') { state.searches.radioHome = value; return; }
  if (kind === 'radio-list-search') { radioListSearchInput(value); return; }
  if (kind === 'facet-search') { state.searches.facets = value; refreshFacetDOM(); return; }
  if (kind === 'player-volume') {
    player.setVolume(Number(value));
    syncPlayerVolumeUI(Number(value));
    return;
  }
  if (kind === 'radio-volume') {
    radio.setVolume(Number(value));
    syncRadioVolumeUI(Number(value));
    return;
  }
  if (kind === 'crossfade') {
    player.setCrossfade(Number(value));
    const label = input.closest('.audio-controls')?.querySelectorAll('.value')[0];
    if (label) label.textContent = `${player.crossfade.toFixed(1)} s`;
    return;
  }
}

function onDocumentChange(event) {
  // Range inputs are handled on input; no-op keeps select/checkbox future-proof.
}

function onDocumentKeyDown(event) {
  if (event.key === 'Escape') {
    if (state.modal) { closeModal(); event.preventDefault(); return; }
    if (app.popover) { closePopover(); event.preventDefault(); return; }
  }
  if (event.key === 'Enter') {
    const input = event.target.closest?.('[data-input]');
    if (input?.dataset.submit === 'radio-home-search') {
      const text = input.value.trim();
      if (text) openRadio({ kind: 'list', spec: { kind: 'search', text } });
      event.preventDefault();
      return;
    }
    if (input?.dataset.input === 'radio-list-search') {
      const spec = state.radioRoute.kind === 'list' ? state.radioRoute.spec : null;
      if (spec && !specIsLocal(spec)) {
        const list = app.radioListState(spec);
        if (list.searchTimer) { clearTimeout(list.searchTimer); list.searchTimer = null; }
        list.appliedSearch = input.value.trim();
        list.stations = [];
        list.page = 0;
        loadRadioList(spec, list, true);
      }
      event.preventDefault();
      return;
    }
  }
  if ((event.ctrlKey || event.metaKey) && event.key.toLowerCase() === 'f' && !state.lite) {
    document.getElementById('global-search')?.focus();
    event.preventDefault();
  }
}

function onDocumentContextMenu(event) {
  const row = event.target.closest?.('.track-row[data-row-kind]');
  if (row) {
    event.preventDefault();
    const kind = row.getAttribute('data-row-kind');
    const index = Number(row.dataset.index);
    const path = row.getAttribute('data-path');
    if (kind === 'search') {
      const track = computeSearchIndex().get(path);
      goToSongPopover(track, row);
    } else if (kind === 'queue' && player.queue[index]) {
      choosePlaylistForTrack(player.queue[index], row, true);
    } else if (kind === 'folder' && state.library.folderTracks[index]) {
      choosePlaylistForTrack(state.library.folderTracks[index], row, true);
    } else if (kind === 'playlist') {
      const playlist = state.library.playlists.find((item) => item.id === state.route.id);
      const entry = playlist ? buildPlaylistEntriesFromLocal(playlist).find((item) => item.originalIndex === index) : null;
      if (entry) choosePlaylistForTrack(entry.track, row, true);
    }
    return;
  }
  const radioRow = event.target.closest?.('.radio-row');
  if (radioRow) {
    event.preventDefault();
    const station = findStation(radioRow.dataset.stationId);
    if (station) radioStationMenu(radioRow, station);
    return;
  }
  const folderRow = event.target.closest?.('.sidebar-folder-row');
  if (folderRow) {
    event.preventDefault();
    openFolderMenu(folderRow, folderRow.dataset.path);
    return;
  }
  const playlistRow = event.target.closest?.('.sidebar-playlist-row');
  if (playlistRow) {
    event.preventDefault();
    showPopover(playlistRow, [
      { label: 'Open Playlist', iconName: 'musicNoteList', action: () => selectPlaylist(playlistRow.dataset.id) },
      { label: 'Rename Playlist', iconName: 'pencil', action: () => renamePlaylist(playlistRow.dataset.id) },
      { separator: true },
      { label: 'Remove Playlist', iconName: 'trash', danger: true, action: () => confirmRemovePlaylist(playlistRow.dataset.id) },
    ]);
  }
}

// ---------------------------------------------------------------------------
// search and list refresh

function clearGlobalSearch() {
  state.globalSearchText = '';
  state.globalSearchActive = false;
  state.searchResult = null;
  state.searchBusy = false;
  const input = document.getElementById('global-search');
  if (input) input.value = '';
  renderAll();
  input?.focus();
}

function refreshMusicList() {
  const list = document.getElementById('page-list');
  if (!list) return;
  if (state.globalSearchActive) { renderCenter({ preserveScroll: false }); return; }
  const rows = centerListHTML(app);
  if (rows === null) return;
  if (rows) {
    list.innerHTML = rows;
  } else {
    const empty = emptyStateHTML({
      iconName: 'search',
      title: 'No matching songs',
      message: 'Try a different title, artist, or album.',
    });
    list.innerHTML = empty;
  }
  const count = document.querySelector('[data-page-count]');
  if (count) count.textContent = pageCountText(app);
  applySelectionClasses();
}

function refreshPanelList() {
  const list = document.getElementById('panel-list');
  if (!list) return;
  list.innerHTML = panelListHTML(app);
  const count = document.querySelector('[data-panel-count]');
  if (count) {
    const playerRef = player;
    const tracks = state.queuePanelMode === 0
      ? (playerRef.isFinderPlayback ? playerRef.finderTracks : (playerRef.isFolderPlayback ? playerRef.folderTracks : playerRef.queue))
      : playerRef.queue;
    count.textContent = `${filterByQuery(tracks, state.searches.panel).length} / ${tracks.length}`;
  }
  const fromLabel = document.querySelector('.panel-from-label');
  if (fromLabel) fromLabel.textContent = `From: ${state.queuePanelMode === 0 ? sourceName(app) : 'Current Queue'}`;
}

function refreshUpNextList() {
  const panel = document.getElementById('queue-panel');
  if (!panel) return;
  const temp = document.createElement('div');
  temp.innerHTML = radioUpNextHTML(app);
  const nextList = temp.querySelector('#upnext-list');
  const current = document.getElementById('upnext-list');
  if (current && nextList) {
    current.replaceWith(nextList);
  } else {
    const listContainer = panel.querySelector('.panel-list');
    if (listContainer) {
      if (nextList) listContainer.replaceWith(nextList);
      else listContainer.innerHTML = '';
    }
  }
  const count = panel.querySelector('.panel-search-row .count-label');
  if (count) {
    const source = radio.activeList?.stations?.length ? radio.activeList.stations : radio.favorites;
    const q = fold(state.searches.upnext);
    const filtered = q ? source.filter((station) => fold(`${station.name} ${station.countryName} ${station.tags.join(' ')}`).includes(q)) : source;
    count.textContent = `${filtered.length} station${filtered.length === 1 ? '' : 's'}`;
  }
}

function syncPlayerVolumeUI(value) {
  const percent = Math.round(Math.max(0, Math.min(1, value)) * 100);
  for (const input of document.querySelectorAll('[data-input="player-volume"]')) {
    input.value = String(value);
    input.style.setProperty('--range-value', `${percent}%`);
    const slider = input.closest('.tick-slider');
    if (slider) {
      const fill = slider.querySelector('.fill');
      if (fill) fill.style.width = `calc((100% - 8px) * ${Number(value).toFixed(4)})`;
      const ticks = slider.querySelectorAll('.ticks i');
      ticks.forEach((tick, index) => {
        tick.classList.toggle('on', index / Math.max(1, ticks.length - 1) <= Number(value) + 0.001);
      });
    }
    const parent = input.closest('.audio-controls, .lite-volume');
    const values = parent ? [...parent.querySelectorAll('.value')] : [];
    const valueEl = values[values.length - 1];
    if (valueEl) valueEl.textContent = `${percent}%`;
  }
  const volumeButton = document.querySelector('[data-action="mute"]');
  if (volumeButton) {
    volumeButton.classList.toggle('muted', value === 0);
    const iconNode = volumeButton.querySelector('svg');
    if (iconNode) iconNode.outerHTML = icon(value === 0 ? 'speakerSlash' : 'speaker3', 20);
  }
}

function syncRadioVolumeUI(value) {
  const percent = Math.round(Math.max(0, Math.min(1, value)) * 100);
  for (const input of document.querySelectorAll('[data-input="radio-volume"]')) {
    input.value = String(value);
    input.style.setProperty('--range-value', `${percent}%`);
  }
  for (const node of document.querySelectorAll('.radio-volume .value, .station-volume .value')) {
    node.textContent = `${percent}%`;
  }
}

// ---------------------------------------------------------------------------
// menu helpers

async function folderAddMenu(anchor) {
  if (!state.library.playlists.length) {
    toast('Create a playlist first.');
    return;
  }
  const selected = state.library.folderTracks.filter((track) => state.selection.folder.has(track.path));
  const tracks = state.selection.folder.size ? selected : state.library.folderTracks;
  const items = state.library.playlists.map((playlist) => ({
    label: `${playlist.name} — ${state.selection.folder.size ? `${tracks.length} selected` : `${tracks.length} songs`}`,
    iconName: 'textBadgePlus',
    action: () => addTracksToPlaylist(playlist.id, tracks),
  }));
  showPopover(anchor, items);
}

function folderQueueMenu(anchor) {
  const selected = state.library.folderTracks.filter((track) => state.selection.folder.has(track.path));
  showPopover(anchor, [
    { label: `All songs (${state.library.folderTracks.length})`, iconName: 'musicNoteList', action: () => {
      player.append(state.library.folderTracks);
      toast(`Added ${state.library.folderTracks.length} songs to Current Queue.`);
      renderAll();
    } },
    { label: `Selected songs (${selected.length})`, iconName: 'musicNoteList', disabled: !selected.length, action: () => {
      player.append(selected);
      toast(`Added ${selected.length} songs to Current Queue.`);
      renderAll();
    } },
  ]);
}

function queueAddSelectedToPlaylist(anchor) {
  const tracks = player.queue.filter((track) => state.selection.queue.has(track.id));
  if (!tracks.length) return;
  if (!state.library.playlists.length) {
    toast('Create a playlist first.');
    return;
  }
  const items = state.library.playlists.map((playlist) => ({
    label: playlist.name,
    iconName: 'textBadgePlus',
    action: () => addTracksToPlaylist(playlist.id, tracks),
  }));
  showPopover(anchor, items);
}

function confirmRemoveQueueSelected() {
  if (!state.selection.queue.size) return;
  openModal({
    type: 'confirm',
    title: 'Remove selected songs from Current Queue?',
    message: 'Original audio files will not be deleted.',
    confirmLabel: 'Remove Selected',
    danger: true,
    onConfirm: () => {
      closeModal();
      const indexes = player.queue
        .map((track, index) => (state.selection.queue.has(track.id) ? index : -1))
        .filter((index) => index >= 0);
      player.removeIndexes(indexes);
      state.selection.queue.clear();
      renderAll();
    },
  });
}

function confirmClearQueue() {
  if (!player.queue.length) return;
  openModal({
    type: 'confirm',
    title: 'Clear all songs from Current Queue?',
    message: 'This only removes queue entries; original files and playlists are kept. Queue playback will stop.',
    confirmLabel: 'Clear Queue',
    danger: true,
    onConfirm: () => {
      closeModal();
      player.removeIndexes(player.queue.map((_, index) => index));
      state.selection.queue.clear();
      renderAll();
    },
  });
}

function goToSongPopover(track, anchor) {
  if (!track) return;
  const path = track.path;
  const folderMatches = state.library.folders
    .filter((folder) => path === folder.path || path.startsWith(`${folder.path}/`) || path.startsWith(`${folder.path}\\`))
    .sort((a, b) => b.path.length - a.path.length);
  const playlistMatches = state.library.playlists.filter((playlist) => playlist.trackPaths.includes(path));
  const items = [];
  for (const folder of folderMatches) {
    items.push({ label: `Folder: ${folder.name}`, iconName: 'folder', action: async () => {
      state.pendingScrollPath = path;
      await selectFolder(folder.path);
      state.selection.folder.add(path);
      applySelectionClasses();
    } });
  }
  for (const playlist of playlistMatches) {
    items.push({ label: `Playlist: ${playlist.name}`, iconName: 'musicNoteList', action: () => {
      selectPlaylist(playlist.id);
      const originalIndex = playlist.trackPaths.indexOf(path);
      if (originalIndex >= 0) {
        state.selection.playlist.clear();
        state.selection.playlist.add(originalIndex);
      }
      state.pendingScrollPath = path;
      renderCenter({ preserveScroll: true });
    } });
  }
  if (!items.length) items.push({ label: 'Not in saved Music Folders or Playlists', disabled: true });
  if (items.filter((item) => !item.disabled).length) {
    items.push({ separator: true });
    items.push({ label: 'Add to Current Queue', iconName: 'plusCircle', action: () => {
      player.append([track]);
      toast('Added to Current Queue.');
      renderAll();
    } });
  }
  showPopover(anchor, items);
}

// ---------------------------------------------------------------------------
// drag and drop

function onDragStart(event) {
  const folderRow = event.target.closest?.('.sidebar-folder-row');
  if (folderRow) {
    app.drag = { kind: 'folder-row', paths: [folderRow.dataset.path] };
    event.dataTransfer.setData('text/plain', encodeTrackPaths([folderRow.dataset.path]));
    event.dataTransfer.effectAllowed = 'copy';
    return;
  }
  const row = event.target.closest?.('.track-row[data-row-kind], .panel-row[data-row-kind]');
  if (!row) return;
  const kind = row.getAttribute('data-row-kind');
  let paths = [];
  let queueReorder = null;
  let playlistReorder = null;
  if (kind === 'queue') {
    const track = player.queue[Number(row.dataset.index)];
    if (!track) return;
    paths = state.selection.queue.has(track.id)
      ? player.queue.filter((item) => state.selection.queue.has(item.id)).map((item) => item.path)
      : [track.path];
    queueReorder = { id: track.id, path: track.path };
  } else if (kind === 'folder') {
    paths = state.selection.folder.has(row.dataset.path)
      ? state.library.folderTracks.filter((track) => state.selection.folder.has(track.path)).map((track) => track.path)
      : [row.dataset.path];
  } else if (kind === 'playlist') {
    if (state.route.kind === 'playlist') {
      const playlist = state.library.playlists.find((item) => item.id === state.route.id);
      const entry = playlist ? buildPlaylistEntriesFromLocal(playlist).find((item) => item.originalIndex === Number(row.dataset.index)) : null;
      if (!entry) return;
      paths = state.selection.playlist.has(entry.originalIndex)
        ? buildPlaylistEntriesFromLocal(playlist).filter((item) => state.selection.playlist.has(item.originalIndex)).map((item) => item.track.path)
        : [entry.track.path];
      playlistReorder = { playlistId: playlist.id, index: entry.originalIndex, sourcePath: entry.track.path };
    }
  } else if (kind === 'search') {
    paths = state.selection.global.has(row.dataset.path)
      ? (state.searchResult?.shown || []).filter((track) => state.selection.global.has(track.path)).map((track) => track.path)
      : [row.dataset.path];
  } else if (kind === 'panel') {
    const mode = Number(row.dataset.mode);
    const tracks = mode === 1 ? player.queue : (player.isFinderPlayback ? player.finderTracks : (player.isFolderPlayback ? player.folderTracks : player.queue));
    const track = tracks[Number(row.dataset.index)];
    if (!track) return;
    paths = [track.path];
  }
  if (!paths.length) return;
  app.drag = { kind, paths, queueReorder, playlistReorder };
  event.dataTransfer.setData('text/plain', encodeTrackPaths(paths));
  event.dataTransfer.setData('application/x-fader-tracks', JSON.stringify(paths));
  event.dataTransfer.effectAllowed = kind === 'queue' || kind === 'playlist' ? 'copyMove' : 'copy';
  row.classList.add('dragging');
}

function onDragOver(event) {
  if (!app.drag && !event.dataTransfer?.types?.includes('Files')) return;
  event.preventDefault();
  event.dataTransfer.dropEffect = 'copy';
  const target = dropTarget(event.target);
  document.querySelectorAll('.dragover').forEach((node) => {
    if (node !== target) node.classList.remove('dragover');
  });
  target?.classList.add('dragover');
}

function onDragLeave(event) {
  if (event.target === document.documentElement || event.target === document.body) {
    document.querySelectorAll('.dragover').forEach((node) => node.classList.remove('dragover'));
  }
}

function dropTarget(element) {
  const explicit = element.closest?.('[data-drop]');
  if (explicit) return explicit;
  const playlistRow = element.closest?.('.sidebar-playlist-row');
  if (playlistRow) return playlistRow;
  if (element.closest?.('#center')) return document.getElementById('center');
  if (element.closest?.('#queue-panel')) return document.getElementById('queue-panel');
  if (element.closest?.('#bottom-host')) return document.getElementById('queue-panel');
  return document.getElementById('app');
}

function externalPaths(event) {
  const files = [...(event.dataTransfer?.files || [])];
  return files.map((file) => api.getPathForFile(file)).filter(Boolean);
}

async function onDrop(event) {
  if (!app.drag && !event.dataTransfer?.types?.includes('Files')) return;
  event.preventDefault();
  document.querySelectorAll('.dragover').forEach((node) => node.classList.remove('dragover'));
  const targetEl = event.target;
  const target = dropTarget(targetEl);
  const internalPaths = app.drag?.paths || decodeDroppedPaths(event.dataTransfer);
  const external = externalPaths(event);
  const paths = [...new Set([...external, ...internalPaths])];
  const playlistRow = targetEl.closest?.('.sidebar-playlist-row');
  const playlistId = playlistRow?.dataset.id
    || targetEl.closest?.('[data-playlist-id]')?.dataset.playlistId
    || (target?.dataset?.playlistId);
  const inFolderZone = Boolean(targetEl.closest?.('[data-drop="folder-zone"]'));
  const droppingFolders = external.length > 0 && external.every((item) => !isAudioPath(item));

  if (inFolderZone && droppingFolders) {
    await addFoldersToLibrary(external, { selectLast: true });
    app.drag = null;
    return;
  }

  // Reorder queue / playlist.
  const row = targetEl.closest?.('.track-row[data-row-kind], .panel-row[data-row-kind]');
  if (app.drag?.queueReorder && (target?.id === 'queue-panel' || target?.id === 'center' || row)) {
    if (state.route.kind === 'queue' || target?.id === 'queue-panel' || row?.getAttribute('data-row-kind') === 'queue') {
      const rowIndex = row?.getAttribute('data-row-kind') === 'queue' ? Number(row.dataset.index) : player.queue.length;
      if (player.reorderQueue(app.drag.queueReorder.id, rowIndex)) {
        app.drag = null;
        renderAll();
        return;
      }
    }
  }
  if (app.drag?.playlistReorder && playlistId === app.drag.playlistReorder.playlistId && row?.getAttribute('data-row-kind') === 'playlist') {
    const destinationPath = row.getAttribute('data-path');
    const result = await api.playlists.reorder(playlistId, app.drag.playlistReorder.sourcePath, destinationPath, false);
    if (result?.ok) {
      state.library.playlists = result.playlists || await api.playlists.all();
      state.selection.playlist.clear();
      renderAll();
      app.drag = null;
      return;
    }
  }

  const resolvedTargetPlaylistId = playlistId || (state.route.kind === 'playlist' && !state.view.radioOpen ? state.route.id : null);
  const targetQueue = !resolvedTargetPlaylistId && (
    target?.id === 'queue-panel'
    || targetEl.closest?.('#queue-panel')
    || (state.route.kind === 'queue' && !state.view.radioOpen)
    || targetEl.closest?.('[data-drop="queue"]')
  );

  if (state.lite) {
    const tracks = await resolveTracks(paths);
    beginQueueTransfer(tracks, { includeCurrent: true });
    app.drag = null;
    return;
  }

  if (resolvedTargetPlaylistId) {
    const tracks = await resolveTracks(paths);
    if (!tracks.length) {
      toast('No supported audio files found in drop.');
    } else {
      await addPathsToPlaylist(resolvedTargetPlaylistId, tracks.map((track) => track.path));
    }
  } else if (targetQueue) {
    const tracks = await resolveTracks(paths);
    const rowIndex = row?.getAttribute('data-row-kind') === 'queue' ? Number(row.dataset.index) : null;
    if (rowIndex != null && rowIndex >= 0) {
      player.insertExternalQueueTracks(tracks, rowIndex);
    } else {
      player.append(tracks);
    }
    toast(`Added ${tracks.length} track${tracks.length === 1 ? '' : 's'} to Current Queue.`);
    renderAll();
  } else {
    // Dropping anywhere else mirrors the macOS window drop: imported audio
    // goes to Current Queue, folders are scanned for audio.
    const tracks = await resolveTracks(paths);
    if (tracks.length) {
      player.append(tracks);
      toast(`Added ${tracks.length} track${tracks.length === 1 ? '' : 's'} to Current Queue.`);
      renderAll();
    } else {
      toast('No supported audio files found in drop.');
    }
  }
  app.drag = null;
}

function decodeDroppedPaths(dataTransfer) {
  try {
    const json = dataTransfer.getData('application/x-fader-tracks');
    if (json) {
      const parsed = JSON.parse(json);
      if (Array.isArray(parsed)) return parsed.filter((item) => typeof item === 'string');
    }
    const text = dataTransfer.getData('text/plain');
    if (text?.startsWith('fader-tracks:')) {
      const binary = atob(text.slice('fader-tracks:'.length));
      const bytes = Uint8Array.from(binary, (char) => char.charCodeAt(0));
      const parsed = JSON.parse(new TextDecoder().decode(bytes));
      if (Array.isArray(parsed)) return parsed.filter((item) => typeof item === 'string');
    }
  } catch {
    // ignore malformed payloads
  }
  return [];
}

async function resolveTracks(paths) {
  if (!paths.length) return [];
  const map = computeSearchIndex();
  const known = [];
  const unknown = [];
  for (const path of paths) {
    if (map.has(path)) known.push(map.get(path));
    else unknown.push(path);
  }
  if (unknown.length) {
    const loaded = await api.library.importPaths(unknown);
    if (Array.isArray(loaded)) {
      for (const track of loaded) {
        if (!track?.path) continue;
        state.library.trackInfo.set(track.path, track);
        known.push(track);
      }
    }
  }
  const seen = new Set();
  return known.filter((track) => {
    if (seen.has(track.path)) return false;
    seen.add(track.path);
    return true;
  });
}

// ---------------------------------------------------------------------------
// controls

function bindSeekControls() {
  for (const seek of document.querySelectorAll('[data-seek]')) {
    if (seek.dataset.bound) continue;
    seek.dataset.bound = '1';
    const commit = (clientX) => {
      const track = player.currentTrack;
      if (!track) return;
      const rect = seek.getBoundingClientRect();
      const ratio = clamp((clientX - rect.left) / rect.width, 0, 1);
      const target = ratio * (track.duration || 0);
      player.seek(target);
      updateProgressDOM();
    };
    const preview = (clientX) => {
      const track = player.currentTrack;
      const rect = seek.getBoundingClientRect();
      const ratio = clamp((clientX - rect.left) / rect.width, 0, 1);
      const fill = seek.querySelector('[data-seek-fill]');
      const marker = seek.querySelector('[data-seek-marker]');
      if (fill) fill.style.width = `${(ratio * 100).toFixed(2)}%`;
      if (marker) marker.style.left = `clamp(0px, calc(${(ratio * 100).toFixed(2)}% - 9px), calc(100% - 18px))`;
      const parent = seek.closest('.transport-progress');
      const elapsed = parent?.querySelector('[data-elapsed]');
      if (elapsed && track?.duration) elapsed.textContent = formatTime(ratio * track.duration);
    };
    seek.addEventListener('pointerdown', (event) => {
      if (!player.currentTrack) return;
      event.preventDefault();
      try { seek.setPointerCapture?.(event.pointerId); } catch { /* synthetic pointer */ }
      preview(event.clientX);
      const onMove = (moveEvent) => preview(moveEvent.clientX);
      const onUp = (upEvent) => {
        window.removeEventListener('pointermove', onMove);
        window.removeEventListener('pointerup', onUp);
        commit(upEvent.clientX);
      };
      window.addEventListener('pointermove', onMove);
      window.addEventListener('pointerup', onUp, { once: true });
    });
  }
}

function bindVolumeVisuals() {
  // Tick fills are updated by syncPlayerVolumeUI on input; nothing to attach.
}

function bindDropTargets() {
  // Drop behavior is handled by the document-level drag events. Visual
  // targets are marked with [data-drop] in the views.
}

// ---------------------------------------------------------------------------
// misc

function requireNoop() {}

window.addEventListener('DOMContentLoaded', () => {
  app.boot().catch((error) => {
    console.error('Fader boot failed:', error?.stack || error?.message || String(error));
    const splash = document.getElementById('boot');
    if (splash) {
      splash.innerHTML = `<div class="boot-title">Fader could not start</div><div class="boot-subtitle">${esc(error.message)}</div><pre style="max-width:80vw;white-space:pre-wrap;font-size:10px;color:var(--secondary)">${esc(error.stack || '')}</pre>`;
    }
  });
});

window.__fader = app;
window.__faderState = state;
window.addEventListener('error', (event) => {
  console.error('Fader renderer error:', event.message, event.filename, event.lineno, event.error?.stack || '');
});
window.addEventListener('unhandledrejection', (event) => {
  console.error('Fader unhandled rejection:', event.reason?.stack || event.reason);
});

function renderAll(options = {}) {
  app.renderAll(options);
}
