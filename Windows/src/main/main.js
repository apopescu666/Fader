'use strict';

const path = require('node:path');
const fs = require('node:fs');
const {
  app, BrowserWindow, clipboard, dialog, ipcMain, Menu, nativeTheme,
  screen, shell, systemPreferences,
} = require('electron');
const { createPaths, logLine, resolveDataDir } = require('./paths');
const { SettingsStore } = require('./settings');
const { ArtworkStore } = require('./artwork');
const { LibraryService } = require('./library');
const { PlaylistStore } = require('./playlists');
const { SessionStore } = require('./session');
const { MediaServer } = require('./media-server');
const { RadioService } = require('./radio-service');
const {
  APP_BUILD, APP_NAME, APP_VERSION, AUDIO_EXTENSIONS, PLAYLIST_EXTENSIONS,
} = require('./constants');

// Fader is a media app: playback must continue when the window is hidden or
// unfocused, and launch/restore autoplay is expected (the app is not a website).
app.commandLine.appendSwitch('autoplay-policy', 'no-user-gesture-required');
app.commandLine.appendSwitch('disable-features', 'MediaSessionService');
if (process.platform === 'win32') app.setAppUserModelId('com.fader.player');

const isWindows = process.platform === 'win32';
const dataDir = resolveDataDir({
  appDataPath: app.getPath('appData'),
  isWindows,
  argv: process.argv,
});
app.setPath('userData', dataDir);
const paths = createPaths(dataDir);
const log = (message) => logLine(paths, message);
const getArgPaths = (argv) => {
  const result = [];
  const appRoot = (() => {
    try { return path.resolve(app.getAppPath()); } catch { return null; }
  })();
  const args = argv.slice(process.defaultApp ? 2 : 1);
  for (const raw of args) {
    if (!raw || raw.startsWith('-') || raw === '.') continue;
    const resolved = path.resolve(raw);
    if (appRoot && resolved === appRoot) continue;
    try {
      const stat = fs.statSync(resolved);
      const ext = path.extname(resolved).slice(1).toLowerCase();
      if (stat.isDirectory() || AUDIO_EXTENSIONS.has(ext) || PLAYLIST_EXTENSIONS.has(ext)) {
        result.push(resolved);
      }
    } catch {
      // Not a filesystem argument.
    }
  }
  return [...new Set(result)];
};

let pendingOpenPaths = [...getArgPaths(process.argv)];
let launchedWithFiles = pendingOpenPaths.length > 0;
const singleInstance = app.requestSingleInstanceLock();
if (!singleInstance) {
  app.quit();
  return;
}

let mainWindow = null;
let settings = null;
let artworkStore = null;
let library = null;
let playlists = null;
let sessions = null;
let mediaServer = null;
let radio = null;
let windowMode = 'full';
let saveBoundsTimer = null;
let rendererReady = false;
let startMode = 'full';

function fitBounds(bounds) {
  if (!bounds || !Number.isFinite(bounds.width) || !Number.isFinite(bounds.height)
    || bounds.width < 200 || bounds.height < 100) return null;
  const displays = screen.getAllDisplays();
  let best = null;
  let bestArea = 0;
  for (const display of displays) {
    const area = display.workArea;
    const overlapWidth = Math.max(0, Math.min(bounds.x + bounds.width, area.x + area.width) - Math.max(bounds.x, area.x));
    const overlapHeight = Math.max(0, Math.min(bounds.y + bounds.height, area.y + area.height) - Math.max(bounds.y, area.y));
    const overlap = overlapWidth * overlapHeight;
    if (overlap > bestArea) {
      best = display;
      bestArea = overlap;
    }
  }
  const display = best || screen.getPrimaryDisplay();
  const area = display.workArea;
  const width = Math.min(bounds.width, area.width);
  const height = Math.min(bounds.height, area.height);
  const x = Number.isFinite(bounds.x)
    ? Math.min(Math.max(bounds.x, area.x), area.x + area.width - width)
    : Math.round(area.x + (area.width - width) / 2);
  const y = Number.isFinite(bounds.y)
    ? Math.min(Math.max(bounds.y, area.y), area.y + area.height - height)
    : Math.round(area.y + (area.height - height) / 2);
  return { x, y, width, height };
}

function requestedWindowSize() {
  const arg = process.argv.find((item) => item.startsWith('--window-size='));
  if (!arg) return null;
  const match = /^(\d+)x(\d+)$/.exec(arg.slice('--window-size='.length));
  if (!match) return null;
  return { width: Number(match[1]), height: Number(match[2]) };
}

function fullBounds() {
  const requested = requestedWindowSize();
  if (requested) return { ...requested };
  const saved = settings.get('Fader.layout.mainWindow.frame.v1');
  const fitted = fitBounds(saved);
  if (fitted) return fitted;
  return { width: 1200, height: 760 };
}

function liteBounds() {
  const saved = fitBounds(settings.get('Fader.window.lite.frame'));
  if (saved) return { ...saved, width: Math.max(900, saved.width), height: Math.max(180, saved.height) };
  return { width: 1100, height: 190 };
}

function applyWindowMode(mode) {
  if (!mainWindow) return;
  windowMode = mode === 'lite' ? 'lite' : 'full';
  if (windowMode === 'lite') {
    mainWindow.setTitle('Fader Lite');
    mainWindow.setMinimumSize(900, 180);
    mainWindow.setMaximumSize(1800, 260);
    mainWindow.setBounds(fitBounds(liteBounds()) || { width: 1100, height: 190 });
  } else {
    mainWindow.setTitle('Fader');
    mainWindow.setMinimumSize(900, 480);
    mainWindow.setMaximumSize(100000, 100000);
    mainWindow.setBounds(fitBounds(fullBounds()) || { width: 1200, height: 760 });
  }
  mainWindow.webContents.send('window:mode', windowMode);
}

function rememberBounds() {
  if (!mainWindow || mainWindow.isDestroyed() || mainWindow.isMinimized()
    || mainWindow.isFullScreen()) return;
  const bounds = mainWindow.getBounds();
  if (windowMode === 'lite') {
    settings.set('Fader.window.lite.frame', bounds);
  } else {
    settings.set('Fader.layout.mainWindow.frame.v1', bounds);
  }
}

function scheduleBoundsSave() {
  if (saveBoundsTimer) clearTimeout(saveBoundsTimer);
  saveBoundsTimer = setTimeout(rememberBounds, 250);
}

function accentColor() {
  try {
    if (process.platform === 'darwin') {
      const value = systemPreferences.getAccentColor();
      if (value && value.length >= 6) return `#${value.slice(0, 6)}`;
    }
    if (process.platform === 'win32') {
      const value = systemPreferences.getAccentColor();
      if (value && value.length >= 6) return `#${value.slice(0, 6)}`;
    }
  } catch {
    // fall through
  }
  return '#4B8DF8';
}

function applyTheme() {
  const mode = settings.get('Fader.appearance.mode', 'system');
  nativeTheme.themeSource = mode === 'light' ? 'light' : (mode === 'dark' ? 'dark' : 'system');
}

function sendOpenPaths(pathsToOpen) {
  if (!pathsToOpen.length) return;
  if (rendererReady && mainWindow && !mainWindow.isDestroyed()) {
    mainWindow.webContents.send('app:open-paths', pathsToOpen);
  } else {
    pendingOpenPaths.push(...pathsToOpen);
    pendingOpenPaths = [...new Set(pendingOpenPaths)];
  }
}

function createMenu() {
  const send = (command) => {
    if (mainWindow && !mainWindow.isDestroyed()) mainWindow.webContents.send('app:command', command);
  };
  const template = [];
  if (process.platform === 'darwin') {
    template.push({
      label: APP_NAME,
      submenu: [
        { role: 'about' },
        { type: 'separator' },
        { label: 'Appearance…', accelerator: 'Cmd+,', click: () => send('settings') },
        { type: 'separator' },
        { role: 'hide' }, { role: 'hideOthers' }, { role: 'unhide' },
        { type: 'separator' }, { role: 'quit' },
      ],
    });
  }
  template.push({
    label: 'File',
    submenu: [
      { label: 'Open Audio Files…', accelerator: 'CmdOrCtrl+O', click: () => send('open-audio') },
      { label: 'Open Folder…', accelerator: 'CmdOrCtrl+Shift+O', click: () => send('open-folder') },
      { label: 'Open Playlist…', accelerator: 'CmdOrCtrl+Shift+P', click: () => send('open-playlist') },
      { type: 'separator' },
      ...(process.platform === 'darwin' ? [] : [
        { label: 'Appearance…', accelerator: 'Ctrl+,', click: () => send('settings') },
        { type: 'separator' },
      ]),
      { label: 'Go to Playing', accelerator: 'CmdOrCtrl+Shift+G', click: () => send('go-playing') },
      { type: 'separator' },
      { role: 'quit', label: 'Exit' },
    ],
  });
  template.push({
    label: 'Playback',
    submenu: [
      { label: 'Play / Pause', accelerator: 'CmdOrCtrl+K', click: () => send('play-pause') },
      { label: 'Stop', accelerator: 'CmdOrCtrl+.', click: () => send('stop') },
      { type: 'separator' },
      { label: 'Next', accelerator: 'CmdOrCtrl+Right', click: () => send('next') },
      { label: 'Previous', accelerator: 'CmdOrCtrl+Left', click: () => send('previous') },
    ],
  });
  template.push({
    label: 'View',
    submenu: [
      { label: 'Open Fader', accelerator: 'CmdOrCtrl+1', click: () => send('show-full') },
      { label: 'Fader Lite', accelerator: 'CmdOrCtrl+2', click: () => send('show-lite') },
      { type: 'separator' },
      { label: 'Toggle Sidebar', accelerator: 'CmdOrCtrl+Alt+S', click: () => send('toggle-sidebar') },
      { label: 'Toggle Queue Panel', accelerator: 'CmdOrCtrl+Alt+Q', click: () => send('toggle-queue') },
      { type: 'separator' },
      { label: 'Go to Playing', click: () => send('go-playing') },
      { label: 'Radio', accelerator: 'CmdOrCtrl+Shift+R', click: () => send('show-radio') },
      { label: 'Add Radio Station…', click: () => send('add-station') },
      { type: 'separator' },
      { role: 'togglefullscreen' },
      ...(process.argv.includes('--dev') ? [
        { type: 'separator' },
        { role: 'reload' },
        { role: 'toggleDevTools' },
        { role: 'resetZoom' }, { role: 'zoomIn' }, { role: 'zoomOut' },
      ] : []),
    ],
  });
  template.push({
    role: 'help',
    submenu: [
      {
        label: 'About Fader',
        click: () => {
          dialog.showMessageBox(mainWindow, {
            type: 'info',
            title: 'About Fader',
            message: `Fader ${APP_VERSION}`,
            detail: `Build ${APP_BUILD} · Windows\n\nLocal music library and live radio.\nMIT License · © 2026 Andrei Serban`,
            buttons: ['OK'],
          });
        },
      },
    ],
  });
  Menu.setApplicationMenu(Menu.buildFromTemplate(template));
}

function createWindow() {
  const startLite = startMode === 'lite';
  const requested = requestedWindowSize();
  const bounds = requested
    ? { width: requested.width, height: requested.height }
    : (fitBounds(startLite ? liteBounds() : fullBounds()) || { width: 1200, height: 760 });
  mainWindow = new BrowserWindow({
    ...bounds,
    minWidth: startLite ? 900 : 900,
    minHeight: startLite ? 180 : 480,
    maxHeight: startLite ? 260 : undefined,
    show: false,
    title: startLite ? 'Fader Lite' : 'Fader',
    backgroundColor: nativeTheme.shouldUseDarkColors ? '#1C1C1E' : '#ECECEC',
    webPreferences: {
      preload: path.join(__dirname, '..', 'preload.js'),
      contextIsolation: true,
      nodeIntegration: false,
      sandbox: true,
      backgroundThrottling: false,
      spellcheck: false,
    },
  });
  windowMode = startLite ? 'lite' : 'full';

  mainWindow.once('ready-to-show', () => {
    mainWindow.show();
    mainWindow.focus();
  });
  mainWindow.webContents.on('console-message', (...args) => {
    const detail = args[0] && typeof args[0] === 'object' && 'message' in args[0]
      ? args[0] : { level: args[1], message: args[2], lineNumber: args[3], sourceId: args[4] };
    log(`renderer console [${detail.level}]: ${detail.message} (${detail.sourceId || ''}:${detail.lineNumber || 0})`);
  });
  mainWindow.webContents.on('did-fail-load', (_event, code, description, url) => {
    log(`renderer load failed ${code} ${description} ${url}`);
  });
  mainWindow.webContents.on('render-process-gone', (_event, details) => {
    log(`renderer gone: ${JSON.stringify(details)}`);
  });
  mainWindow.on('resize', scheduleBoundsSave);
  mainWindow.on('move', scheduleBoundsSave);
  mainWindow.on('maximize', scheduleBoundsSave);
  mainWindow.on('unmaximize', scheduleBoundsSave);
  mainWindow.on('close', () => {
    rememberBounds();
    settings.flush();
  });
  mainWindow.on('closed', () => {
    mainWindow = null;
  });
  mainWindow.webContents.setWindowOpenHandler(({ url }) => {
    if (/^https:\/\//i.test(url)) shell.openExternal(url);
    return { action: 'deny' };
  });
  mainWindow.webContents.on('will-navigate', (event, url) => {
    const allowed = mediaServer && url.startsWith(mediaServer.baseUrl());
    if (!allowed) {
      event.preventDefault();
      if (/^https:\/\//i.test(url)) shell.openExternal(url);
    }
  });
  mainWindow.loadURL(mediaServer.appUrl());
}

// ---------------------------------------------------------------------------
// IPC

function handle(channel, fn) {
  ipcMain.handle(channel, async (event, ...args) => {
    try {
      return await fn(...args);
    } catch (error) {
      log(`IPC ${channel} failed: ${error.stack || error.message}`);
      return { __error: true, message: error.message || String(error), kind: error.kind || 'error' };
    }
  });
}

function registerIpc() {
  handle('app:startup', () => {
    rendererReady = true;
    const open = [...new Set(pendingOpenPaths)];
    pendingOpenPaths = [];
    return {
      version: APP_VERSION,
      build: APP_BUILD,
      name: APP_NAME,
      platform: process.platform,
      arch: process.arch,
      dataDir,
      mediaBase: mediaServer.baseUrl(),
      mode: windowMode,
      startMode,
      openPaths: open,
      launchedWithFiles,
      accent: accentColor(),
      systemDark: nativeTheme.shouldUseDarkColors,
    };
  });
  handle('app:info', () => ({
    version: APP_VERSION,
    build: APP_BUILD,
    platform: process.platform,
    mediaBase: mediaServer.baseUrl(),
    dataDir,
    accent: accentColor(),
    systemDark: nativeTheme.shouldUseDarkColors,
  }));
  handle('app:set-mode', (mode) => {
    rememberBounds();
    applyWindowMode(mode);
    return { mode: windowMode };
  });
  handle('app:open-external', async (url) => {
    if (typeof url === 'string' && /^https:\/\//i.test(url)) await shell.openExternal(url);
    return true;
  });
  handle('app:reveal', (filePath) => {
    if (typeof filePath === 'string' && filePath) shell.showItemInFolder(filePath);
    return true;
  });
  handle('app:copy', (text) => {
    clipboard.writeText(String(text || ''));
    return true;
  });
  handle('app:open-settings-native', () => {
    if (mainWindow) mainWindow.webContents.send('app:command', 'settings');
    return true;
  });

  handle('settings:get', () => settings.all());
  handle('settings:patch', (entries) => {
    settings.patch(entries || {});
    if (entries && ('Fader.appearance.mode' in entries)) applyTheme();
    return settings.all();
  });
  handle('settings:flush', () => {
    settings.flush();
    return true;
  });
  handle('settings:reset-appearance', () => {
    settings.patch({
      'Fader.appearance.mode': 'system',
      'Fader.appearance.useSystemAccent': true,
      'Fader.appearance.accentHex': '#4B8DF8',
    });
    applyTheme();
    return settings.all();
  });

  handle('library:folders', () => library.getFolders());
  handle('library:choose-folders', async () => {
    const result = await dialog.showOpenDialog(mainWindow, {
      title: 'Choose your music folders',
      properties: ['openDirectory', 'multiSelections', 'createDirectory'],
    });
    return result.canceled ? [] : result.filePaths;
  });
  handle('library:choose-audio', async () => {
    const result = await dialog.showOpenDialog(mainWindow, {
      title: 'Choose one or more audio files',
      properties: ['openFile', 'multiSelections'],
      filters: [
        { name: 'Audio', extensions: [...AUDIO_EXTENSIONS] },
        { name: 'All files', extensions: ['*'] },
      ],
    });
    return result.canceled ? [] : result.filePaths;
  });
  handle('library:choose-playlists', async () => {
    const result = await dialog.showOpenDialog(mainWindow, {
      title: 'Import playlist',
      properties: ['openFile', 'multiSelections'],
      filters: [{ name: 'Playlists', extensions: [...PLAYLIST_EXTENSIONS] }],
    });
    return result.canceled ? [] : result.filePaths;
  });
  handle('library:add-folders', async (folders) => {
    const valid = (folders || []).filter((folder) => {
      try { return fs.statSync(folder).isDirectory(); } catch { return false; }
    });
    const added = library.addFolders(valid);
    if (added) library.emit('folders', library.getFolders());
    return { added, folders: library.getFolders() };
  });
  handle('library:remove-folder', (folder) => {
    library.removeFolder(folder);
    return library.getFolders();
  });
  handle('library:open-folder', async (folder, forceScan = false) => {
    const tracks = await library.openFolder(folder, { forceScan });
    return { tracks };
  });
  handle('library:smart-refresh', async (folder) => {
    const result = await library.smartRefresh(folder);
    return {
      tracks: result.tracks,
      unchanged: result.unchanged,
      updated: result.updated,
      added: result.added,
      elapsed: result.elapsed,
    };
  });
  handle('library:full-rescan', async (folder, options = {}) => {
    const result = await library.fullRescan(folder, {
      confirmReduction: Boolean(options.confirmReduction),
      previousCount: options.previousCount,
    });
    return result;
  });
  handle('library:import-paths', async (pathsToImport) => {
    const tracks = await library.importPaths(Array.isArray(pathsToImport) ? pathsToImport : []);
    return tracks;
  });
  handle('library:track-info', async (pathsToLoad) => library.trackInfo(Array.isArray(pathsToLoad) ? pathsToLoad : []));
  handle('library:index', () => library.getIndex());
  handle('library:parse-playlists', async (files) => {
    const parsed = [];
    for (const file of files || []) {
      const tracks = await library.parsePlaylistFile(file);
      parsed.push({ path: file, name: path.basename(file, path.extname(file)), tracks });
    }
    return parsed;
  });
  handle('library:check-missing', async (playlistId) => {
    const playlist = playlists.find(playlistId);
    if (!playlist) return { ok: false, error: 'The playlist no longer exists.' };
    const original = [...playlist.trackPaths];
    const directoryContents = new Map();
    const inaccessible = new Set();
    let unchecked = 0;
    const missing = [];
    for (const item of original) {
      const directory = path.dirname(item);
      if (!directoryContents.has(directory) && !inaccessible.has(directory)) {
        try {
          const names = await fs.promises.readdir(directory);
          if (!names.length) inaccessible.add(directory);
          else directoryContents.set(directory, new Set(names));
        } catch {
          inaccessible.add(directory);
        }
      }
      const names = directoryContents.get(directory);
      if (names) {
        if (!names.has(path.basename(item))) missing.push(item);
      } else {
        unchecked += 1;
      }
    }
    return { ok: true, original, missing, unchecked };
  });
  handle('library:full-rescan-confirm', async (folder, previousCount) => {
    const result = await library.fullRescan(folder, { confirmReduction: true, previousCount });
    return result;
  });

  handle('playlists:all', () => playlists.all());
  handle('playlists:create', (name) => playlists.create(name));
  handle('playlists:rename', (id, name) => playlists.rename(id, name));
  handle('playlists:remove', (id) => playlists.remove(id));
  handle('playlists:add-paths', (id, pathsToAdd, slot = null) => playlists.addPaths(id, pathsToAdd, slot));
  handle('playlists:remove-index', (id, index) => playlists.removeIndex(id, index));
  handle('playlists:remove-indexes', (id, indexes) => playlists.removeIndexes(id, indexes));
  handle('playlists:reorder', (id, sourcePath, destinationPath, after) =>
    playlists.reorder(id, sourcePath, destinationPath, after));
  handle('playlists:remove-missing', (id, missing) => {
    const result = playlists.removeMissing(id, missing);
    return result;
  });
  handle('playlists:set-paths', (id, pathsToSet) => playlists.setPaths(id, pathsToSet));

  handle('session:load', () => sessions.load());
  handle('session:save', (snapshot) => {
    sessions.save(snapshot || {});
    return true;
  });
  handle('session:flush', () => {
    sessions.flush();
    return true;
  });
  handle('session:clear', () => {
    sessions.clear?.();
    return true;
  });

  handle('radio:state', () => radio.state());
  handle('radio:toggle-favorite', (station) => radio.toggleFavorite(station));
  handle('radio:add-custom', (payload) => radio.addCustom(payload));
  handle('radio:update-custom', (id, payload) => radio.updateCustom(id, payload));
  handle('radio:remove-custom', (id) => radio.removeCustom(id));
  handle('radio:record-recent', (station) => radio.recordRecent(station));
  handle('radio:remove-recent', (ids) => radio.removeRecent(ids));
  handle('radio:clear-recent', () => radio.clearRecent());
  handle('radio:clear-favorites', () => radio.clearFavorites());
  handle('radio:save-session', (list) => {
    radio.saveSession(list);
    return true;
  });
  handle('radio:clear-session', () => {
    radio.clearSession();
    return true;
  });
  handle('radio:set-volume', (value) => {
    radio.setVolume(value);
    return true;
  });
  handle('radio:prepare', (url) => radio.prepare(url));
  handle('radio:stop-stream', (token) => {
    radio.stopStream(token);
    return true;
  });
  handle('radio:test-stream', (url) => radio.testStream(url));
  handle('radio:logo', (station) => radio.logo(station));
  handle('radio:search', (query) => radio.search(query));
  handle('radio:popular', (limit) => radio.popular(limit));
  handle('radio:countries', (limit) => radio.countries(limit));
  handle('radio:genres', (limit) => radio.genres(limit));
  handle('radio:open-homepage', async (url) => {
    const secure = require('../shared/radio-core').secureURL(url);
    if (secure) await shell.openExternal(secure);
    return true;
  });
}

// ---------------------------------------------------------------------------
// Lifecycle

app.on('second-instance', (event, argv) => {
  const files = getArgPaths(argv);
  if (files.length) {
    launchedWithFiles = true;
    sendOpenPaths(files);
  }
  if (mainWindow) {
    if (mainWindow.isMinimized()) mainWindow.restore();
    mainWindow.show();
    mainWindow.focus();
  }
});

app.on('open-file', (event, filePath) => {
  event.preventDefault();
  sendOpenPaths([path.resolve(filePath)]);
});

app.whenReady().then(async () => {
  settings = new SettingsStore(paths.settings);
  applyTheme();
  artworkStore = new ArtworkStore(paths.artwork);
  playlists = new PlaylistStore(paths.playlists, paths.playlistsPrevious);
  sessions = new SessionStore(paths.session);
  library = new LibraryService({ paths, artworkStore, settings, log });
  library.setPlaylistStore(playlists);
  mediaServer = new MediaServer({ paths, artworkStore, log });
  await mediaServer.start();
  radio = new RadioService({
    paths, settings, mediaServer, log,
    notify: (channel, payload) => {
      if (mainWindow && !mainWindow.isDestroyed()) mainWindow.webContents.send(channel, payload);
    },
  });

  // Launch routing mirrors the macOS presentation controller: a single audio
  // file, with no full window open, starts in Lite; multiple files start the
  // full window in temporary Finder playback; no files restore the session.
  const audioOnly = pendingOpenPaths.length > 0 && pendingOpenPaths.every((item) => {
    const ext = path.extname(item).slice(1).toLowerCase();
    return AUDIO_EXTENSIONS.has(ext);
  });
  if (audioOnly && pendingOpenPaths.length === 1) startMode = 'lite';
  else startMode = 'full';

  library.on('progress', (payload) => {
    if (mainWindow && !mainWindow.isDestroyed()) mainWindow.webContents.send('library:progress', payload);
  });
  library.on('index', (tracks) => {
    if (mainWindow && !mainWindow.isDestroyed()) mainWindow.webContents.send('library:index', tracks);
  });
  library.on('folders', (folders) => {
    if (mainWindow && !mainWindow.isDestroyed()) mainWindow.webContents.send('library:folders', folders);
    if (radio) radio.changed();
  });

  registerIpc();
  createMenu();
  createWindow();
  rendererReady = false;

  // Warm caches and the global search index without blocking the first paint.
  setTimeout(() => {
    library.warmAllFolders().catch((error) => log(`warm folders failed: ${error.message}`));
  }, 350);

  nativeTheme.on('updated', () => {
    if (mainWindow && !mainWindow.isDestroyed()) {
      mainWindow.webContents.send('app:system-theme', {
        dark: nativeTheme.shouldUseDarkColors,
        accent: accentColor(),
      });
    }
  });

  app.on('activate', () => {
    if (mainWindow) mainWindow.show();
    else createWindow();
  });
});

app.on('window-all-closed', () => {
  settings?.flush();
  sessions?.flush();
  playlists?.flush();
  radio?.stopAll();
  if (process.platform !== 'darwin') app.quit();
});

app.on('before-quit', () => {
  settings?.flush();
  sessions?.flush();
  playlists?.flush();
  radio?.stopAll();
  mediaServer?.stop().catch(() => {});
});
