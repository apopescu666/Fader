'use strict';

const { contextBridge, ipcRenderer, webUtils } = require('electron');

const invoke = (channel, ...args) => ipcRenderer.invoke(channel, ...args);

function subscribe(channel, callback) {
  const listener = (_event, payload) => callback(payload);
  ipcRenderer.on(channel, listener);
  return () => ipcRenderer.removeListener(channel, listener);
}

contextBridge.exposeInMainWorld('fader', {
  startup: () => invoke('app:startup'),
  info: () => invoke('app:info'),
  setWindowMode: (mode) => invoke('app:set-mode', mode),
  openExternal: (url) => invoke('app:open-external', url),
  revealPath: (filePath) => invoke('app:reveal', filePath),
  copyText: (text) => invoke('app:copy', text),

  getSettings: () => invoke('settings:get'),
  patchSettings: (entries) => invoke('settings:patch', entries),
  flushSettings: () => invoke('settings:flush'),
  resetAppearance: () => invoke('settings:reset-appearance'),

  library: {
    folders: () => invoke('library:folders'),
    chooseFolders: () => invoke('library:choose-folders'),
    chooseAudio: () => invoke('library:choose-audio'),
    choosePlaylists: () => invoke('library:choose-playlists'),
    addFolders: (folders) => invoke('library:add-folders', folders),
    removeFolder: (folder) => invoke('library:remove-folder', folder),
    openFolder: (folder, forceScan = false) => invoke('library:open-folder', folder, forceScan),
    smartRefresh: (folder) => invoke('library:smart-refresh', folder),
    fullRescan: (folder, options) => invoke('library:full-rescan', folder, options || {}),
    fullRescanConfirm: (folder, previousCount) => invoke('library:full-rescan-confirm', folder, previousCount),
    importPaths: (paths) => invoke('library:import-paths', paths),
    trackInfo: (paths) => invoke('library:track-info', paths),
    index: () => invoke('library:index'),
    parsePlaylists: (files) => invoke('library:parse-playlists', files),
    checkMissing: (playlistId) => invoke('library:check-missing', playlistId),
  },

  playlists: {
    all: () => invoke('playlists:all'),
    create: (name) => invoke('playlists:create', name),
    rename: (id, name) => invoke('playlists:rename', id, name),
    remove: (id) => invoke('playlists:remove', id),
    addPaths: (id, paths, slot = null) => invoke('playlists:add-paths', id, paths, slot),
    removeIndex: (id, index) => invoke('playlists:remove-index', id, index),
    removeIndexes: (id, indexes) => invoke('playlists:remove-indexes', id, indexes),
    reorder: (id, sourcePath, destinationPath, after) =>
      invoke('playlists:reorder', id, sourcePath, destinationPath, after),
    removeMissing: (id, missing) => invoke('playlists:remove-missing', id, missing),
    setPaths: (id, paths) => invoke('playlists:set-paths', id, paths),
  },

  session: {
    load: () => invoke('session:load'),
    save: (snapshot) => invoke('session:save', snapshot),
    flush: () => invoke('session:flush'),
    clear: () => invoke('session:clear'),
  },

  radio: {
    state: () => invoke('radio:state'),
    toggleFavorite: (station) => invoke('radio:toggle-favorite', station),
    addCustom: (payload) => invoke('radio:add-custom', payload),
    updateCustom: (id, payload) => invoke('radio:update-custom', id, payload),
    removeCustom: (id) => invoke('radio:remove-custom', id),
    recordRecent: (station) => invoke('radio:record-recent', station),
    removeRecent: (ids) => invoke('radio:remove-recent', ids),
    clearRecent: () => invoke('radio:clear-recent'),
    clearFavorites: () => invoke('radio:clear-favorites'),
    saveSession: (list) => invoke('radio:save-session', list),
    clearSession: () => invoke('radio:clear-session'),
    setVolume: (value) => invoke('radio:set-volume', value),
    prepare: (url) => invoke('radio:prepare', url),
    stopStream: (token) => invoke('radio:stop-stream', token),
    testStream: (url) => invoke('radio:test-stream', url),
    logo: (station) => invoke('radio:logo', station),
    search: (query) => invoke('radio:search', query),
    popular: (limit) => invoke('radio:popular', limit),
    countries: (limit) => invoke('radio:countries', limit),
    genres: (limit) => invoke('radio:genres', limit),
    openHomepage: (url) => invoke('radio:open-homepage', url),
  },

  getPathForFile: (file) => {
    try { return webUtils.getPathForFile(file); } catch { return null; }
  },

  onCommand: (callback) => subscribe('app:command', callback),
  onOpenPaths: (callback) => subscribe('app:open-paths', callback),
  onLibraryProgress: (callback) => subscribe('library:progress', callback),
  onLibraryIndex: (callback) => subscribe('library:index', callback),
  onLibraryFolders: (callback) => subscribe('library:folders', callback),
  onRadioChanged: (callback) => subscribe('radio:changed', callback),
  onRadioMetadata: (callback) => subscribe('radio:metadata', callback),
  onRadioEnded: (callback) => subscribe('radio:ended', callback),
  onSystemTheme: (callback) => subscribe('app:system-theme', callback),
  onWindowMode: (callback) => subscribe('window:mode', callback),
});
