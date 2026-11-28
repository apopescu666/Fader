'use strict';

const { atomicWriteJson, debounce, readJson } = require('./util');

/**
 * Flat preferences mirroring the Fader defaults keys used by the macOS app.
 * Persistence is coalesced; `flush()` is called on quit and on window close.
 */
const DEFAULTS = {
  'Fader.appearance.mode': 'system',
  'Fader.appearance.useSystemAccent': true,
  'Fader.appearance.accentHex': '#4B8DF8',
  'Fader.showSidebar': true,
  'Fader.premium.showQueuePanel': true,
  'Fader.playerMode': 'music',
  'Fader.lastSource': 'music',
  'Fader.lastPlaybackPosition': 0,
  'Fader.savedVolume': 1,
  'Fader.savedCrossfade': 3,
  'Fader.radio.volume': 0.9,
  'Fader.radio.liveMetadata': true,
  'Fader.sidebar.foldersCollapsed': false,
  'Fader.sidebar.radioCollapsed': false,
  'Fader.sidebar.playlistsCollapsed': false,
  'Fader.savedMusicFolders': [],
  'Fader.lastSelectedFolder': '',
  'Fader.music.lastKind': '',
  'Fader.music.lastFolder': '',
  'Fader.music.lastPlaylist': '',
  'Fader.radio.lastRoute': '',
  'Fader.radio.lastStation': null,
  'Fader.layout.mainWindow.frame.v1': null,
  'Fader.split.sidebar.fraction': null,
  'Fader.split.queue.responsive.fraction': null,
  'Fader.window.lite.frame': null,
  'Fader.lite.prefersLite': false,
};

class SettingsStore {
  constructor(file) {
    this.file = file;
    const saved = readJson(file, {}) || {};
    this.values = { ...DEFAULTS, ...(saved && typeof saved === 'object' ? saved : {}) };
    this.persist = debounce(() => this.flush(), 120);
  }

  all() {
    return { ...this.values };
  }

  get(key, fallback = null) {
    return Object.prototype.hasOwnProperty.call(this.values, key)
      ? this.values[key]
      : fallback;
  }

  set(key, value) {
    if (this.values[key] === value) return;
    this.values[key] = value;
    this.persist();
  }

  patch(entries) {
    if (!entries || typeof entries !== 'object') return;
    let changed = false;
    for (const [key, value] of Object.entries(entries)) {
      if (this.values[key] !== value) {
        this.values[key] = value;
        changed = true;
      }
    }
    if (changed) this.persist();
  }

  remove(key) {
    if (key in this.values) {
      delete this.values[key];
      this.persist();
    }
  }

  flush() {
    try {
      atomicWriteJson(this.file, this.values);
    } catch {
      // A settings write failure must not stop the app.
    }
  }
}

module.exports = { SettingsStore, DEFAULTS };
