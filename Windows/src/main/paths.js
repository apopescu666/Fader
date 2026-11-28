'use strict';

const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const { ensureDir } = require('./util');

/**
 * Fader keeps its data in the platform Application Support equivalent:
 *   Windows: %APPDATA%\FaderPlayer
 *   development on macOS/Linux: FaderWindows (never the production FaderPlayer)
 * An explicit --data-dir / FADER_DATA_DIR wins (used by tests and previews).
 */
function resolveDataDir({ appDataPath, isWindows, argv = process.argv, env = process.env }) {
  const flagged = argv.find((arg) => arg.startsWith('--data-dir='));
  const requested = env.FADER_DATA_DIR || (flagged ? flagged.slice('--data-dir='.length) : '');
  if (requested) return path.resolve(requested);
  const folder = isWindows ? 'FaderPlayer' : 'FaderWindows';
  return path.join(appDataPath || path.join(os.homedir(), '.fader'), folder);
}

function createPaths(dataDir) {
  const paths = {
    dataDir,
    settings: path.join(dataDir, 'Settings.json'),
    session: path.join(dataDir, 'PlaybackSession.json'),
    playlists: path.join(dataDir, 'Playlists.json'),
    playlistsPrevious: path.join(dataDir, 'Playlists.previous.json'),
    folderCache: path.join(dataDir, 'FolderCache'),
    artwork: path.join(dataDir, 'Artwork'),
    transcoded: path.join(dataDir, 'Transcoded'),
    radio: path.join(dataDir, 'Radio'),
    radioFavorites: path.join(dataDir, 'Radio', 'Favorites.json'),
    radioCustom: path.join(dataDir, 'Radio', 'CustomStations.json'),
    radioRecent: path.join(dataDir, 'Radio', 'RecentlyPlayed.json'),
    radioSession: path.join(dataDir, 'Radio', 'Session.json'),
    radioArtwork: path.join(dataDir, 'Radio', 'Artwork'),
    logs: path.join(dataDir, 'Logs'),
  };
  for (const dir of [
    paths.dataDir, paths.folderCache, paths.artwork, paths.transcoded,
    paths.radio, paths.radioArtwork, paths.logs,
  ]) ensureDir(dir);
  return paths;
}

function logLine(paths, message) {
  const line = `${new Date().toISOString()} ${message}\n`;
  try {
    fs.appendFileSync(path.join(paths.logs, 'fader.log'), line);
  } catch {
    // Logging must never break playback or library work.
  }
}

module.exports = { resolveDataDir, createPaths, logLine };
