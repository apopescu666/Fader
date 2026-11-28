'use strict';

const fs = require('node:fs');
const fsp = require('node:fs/promises');
const path = require('node:path');
const crypto = require('node:crypto');
const { EventEmitter } = require('node:events');
const { AUDIO_EXTENSIONS } = require('./constants');
const {
  atomicWriteJson, debounce, ensureDir, isAudioFile, isPlaylistFile,
  readJson, sha256, splitName,
} = require('./util');
const { parseAiff } = require('./aiff');

const collator = new Intl.Collator('en', { sensitivity: 'base', numeric: true });

function sortTracks(tracks) {
  return tracks.sort((a, b) => {
    const left = `${a.artist} ${a.title}`;
    const right = `${b.artist} ${b.title}`;
    return collator.compare(left, right) || collator.compare(a.path, b.path);
  });
}

function normalizeTrack(raw) {
  if (!raw || typeof raw.path !== 'string') return null;
  return {
    id: raw.id || crypto.randomUUID(),
    path: path.resolve(raw.path),
    title: String(raw.title || path.basename(raw.path, path.extname(raw.path))),
    artist: String(raw.artist || 'Unknown'),
    album: String(raw.album || ''),
    duration: Number.isFinite(raw.duration) ? raw.duration : 0,
    format: String(raw.format || path.extname(raw.path).slice(1).toUpperCase()),
    artwork: typeof raw.artwork === 'string' && /^[a-f0-9]{64}$/.test(raw.artwork)
      ? raw.artwork : null,
    fileSize: Number.isFinite(raw.fileSize) ? raw.fileSize : 0,
    mtimeMs: Number.isFinite(raw.mtimeMs) ? raw.mtimeMs : 0,
  };
}

function validTrackArray(value) {
  return Array.isArray(value) && value.every((item) => item && typeof item.path === 'string');
}

function normalizePlaylistRelative(raw) {
  let value = String(raw || '').trim();
  if (!value) return '';
  // Common M3U percent escapes. Preserve already-decoded Windows paths.
  value = value
    .replaceAll('%20', ' ')
    .replaceAll('%3A', ':')
    .replaceAll('%2F', '/')
    .replaceAll('%3F', '?')
    .replaceAll('%23', '#');
  return value;
}

function isAbsoluteLike(value) {
  return value.startsWith('/')
    || /^[a-zA-Z]:[\\/]/.test(value)
    || value.startsWith('\\\\')
    || value.toLowerCase().startsWith('file://');
}

class LibraryService extends EventEmitter {
  constructor({ paths, artworkStore, settings, log = () => {} }) {
    super();
    this.paths = paths;
    this.artworkStore = artworkStore;
    this.settings = settings;
    this.log = log;
    this.folderCache = new Map(); // canonical folder path -> tracks
    this.folderLoading = new Map();
    this.scanning = new Set();
    this.pathInfo = new Map(); // path -> track (playlist-only metadata)
    this.playlistStore = null;
    this.indexTimer = null;
    this.metadataModule = null;
    this.cacheWriteQueue = Promise.resolve();
    this.indexExtraWarmStarted = false;
    this.playlistProbeMisses = new Set();
  }

  setPlaylistStore(store) {
    this.playlistStore = store;
  }

  getFolders() {
    const saved = this.settings.get('Fader.savedMusicFolders', []);
    if (!Array.isArray(saved)) return [];
    return [...new Set(saved.filter((item) => typeof item === 'string' && item.trim())
      .map((item) => path.resolve(item)))];
  }

  addFolders(folders) {
    const existing = new Set(this.getFolders());
    let added = 0;
    for (const folder of folders) {
      const resolved = path.resolve(folder);
      if (!existing.has(resolved)) {
        existing.add(resolved);
        added += 1;
      }
    }
    this.settings.set('Fader.savedMusicFolders', [...existing]);
    return added;
  }

  removeFolder(folder) {
    const resolved = path.resolve(folder);
    const folders = this.getFolders().filter((item) => item !== resolved);
    this.settings.set('Fader.savedMusicFolders', folders);
    this.folderCache.delete(resolved);
    this.folderLoading.delete(resolved);
    try { fs.unlinkSync(this.cacheFile(resolved)); } catch { /* ignore */ }
    this.scheduleIndexRefresh();
    this.emit('folders', this.getFolders());
  }

  cacheFile(folder) {
    return path.join(this.paths.folderCache, `${sha256(path.resolve(folder))}.json`);
  }

  async loadMetadata() {
    if (!this.metadataModule) {
      this.metadataModule = import('music-metadata').catch((error) => {
        this.log(`music-metadata unavailable: ${error.message}`);
        return null;
      });
    }
    return this.metadataModule;
  }

  async parseTrack(filePath, { withArtwork = true } = {}) {
    const resolved = path.resolve(filePath);
    const ext = path.extname(resolved).slice(1).toLowerCase();
    const base = path.basename(resolved, path.extname(resolved));
    const fallback = splitName(base);
    const track = {
      id: crypto.randomUUID(),
      path: resolved,
      title: fallback.title,
      artist: fallback.artist,
      album: '',
      duration: 0,
      format: ext ? ext.toUpperCase() : '',
      artwork: null,
      fileSize: 0,
      mtimeMs: 0,
    };
    try {
      const stat = await fsp.stat(resolved);
      track.fileSize = stat.size;
      track.mtimeMs = Math.trunc(stat.mtimeMs);
    } catch {
      return track;
    }

    try {
      const mm = await this.loadMetadata();
      if (mm) {
        const parsed = await mm.parseFile(resolved, {
          duration: true,
          skipCovers: !withArtwork,
          includeChapters: false,
          skipPostHeaders: false,
        });
        const common = parsed.common || {};
        const format = parsed.format || {};
        if (common.title && String(common.title).trim()) track.title = String(common.title).trim();
        const artist = common.artist
          || (Array.isArray(common.artists) ? common.artists.filter(Boolean).join(', ') : '')
          || common.albumartist;
        if (artist && String(artist).trim()) track.artist = String(artist).trim();
        if (common.album && String(common.album).trim()) track.album = String(common.album).trim();
        if (Number.isFinite(format.duration) && format.duration > 0) track.duration = format.duration;
        // Fader displays the file extension (MP3, FLAC, M4A), not the container.
        track.format = ext ? ext.toUpperCase() : '';
        if (withArtwork && Array.isArray(common.picture) && common.picture.length) {
          const picture = common.picture[0];
          if (picture?.data?.length) {
            const saved = this.artworkStore.put(Buffer.from(picture.data));
            if (saved) track.artwork = saved.hash;
          }
        }
      }
    } catch (error) {
      this.log(`metadata fallback for ${resolved}: ${error.message}`);
    }

    if (!(track.duration > 0) && (ext === 'aiff' || ext === 'aif')) {
      try {
        const buffer = await fsp.readFile(resolved);
        const { comm } = parseAiff(buffer);
        track.duration = comm.rate > 0 ? comm.frames / comm.rate : 0;
      } catch {
        // duration remains unknown
      }
    }
    if (!(track.duration > 0) && ext === 'wav') {
      try {
        const handle = await fsp.open(resolved, 'r');
        const header = Buffer.alloc(44);
        await handle.read(header, 0, 44, 0);
        await handle.close();
        if (header.toString('ascii', 0, 4) === 'RIFF') {
          const byteRate = header.readUInt32LE(28);
          const dataSize = header.readUInt32LE(40);
          if (byteRate > 0) track.duration = dataSize / byteRate;
        }
      } catch {
        // ignore
      }
    }
    return track;
  }

  async mapLimit(items, limit, worker, onProgress) {
    let next = 0;
    let completed = 0;
    const results = new Array(items.length);
    const run = async () => {
      while (true) {
        const index = next;
        next += 1;
        if (index >= items.length) return;
        results[index] = await worker(items[index], index);
        completed += 1;
        if (onProgress) onProgress(completed, items.length);
      }
    };
    const workers = Array.from({ length: Math.min(limit, items.length) }, run);
    await Promise.all(workers);
    return results;
  }

  async enumerateAudio(folder, { strict = true } = {}) {
    const resolved = path.resolve(folder);
    const found = [];
    const seen = new Set();
    const visit = async (directory) => {
      let entries;
      try {
        entries = await fsp.readdir(directory, { withFileTypes: true });
      } catch (error) {
        if (strict) throw error;
        this.log(`skipped directory ${directory}: ${error.message}`);
        return;
      }
      for (const entry of entries) {
        if (entry.name.startsWith('.')) continue;
        const full = path.join(directory, entry.name);
        if (entry.isDirectory()) {
          await visit(full);
        } else if (entry.isFile() && AUDIO_EXTENSIONS.has(path.extname(entry.name).slice(1).toLowerCase())) {
          const canonical = path.resolve(full);
          if (!seen.has(canonical)) {
            seen.add(canonical);
            found.push(canonical);
          }
        }
      }
    };
    await visit(resolved);
    return found;
  }

  async scanFolder(folder, { withArtwork = true, onProgress = null, strict = true } = {}) {
    const resolved = path.resolve(folder);
    const files = await this.enumerateAudio(resolved, { strict });
    const started = Date.now();
    let lastReport = 0;
    const tracks = await this.mapLimit(files, 2, async (file) => this.parseTrack(file, { withArtwork }), (completed, total) => {
      const now = Date.now();
      if (completed === total || now - lastReport > 150) {
        lastReport = now;
        onProgress?.({ folder: resolved, completed, total, phase: 'metadata' });
        this.emit('progress', { folder: resolved, completed, total, phase: 'metadata' });
      }
    });
    sortTracks(tracks);
    this.log(`scan ${resolved}: ${tracks.length} tracks in ${Date.now() - started}ms`);
    return tracks;
  }

  readCache(folder) {
    const file = this.cacheFile(folder);
    const record = readJson(file, null);
    if (!record || record.folderPath !== path.resolve(folder) || !validTrackArray(record.tracks)) {
      return null;
    }
    return record.tracks.map(normalizeTrack).filter(Boolean);
  }

  writeCache(folder, tracks) {
    const record = {
      version: 2,
      folderPath: path.resolve(folder),
      tracks: tracks.map((track) => ({
        path: track.path,
        title: track.title,
        artist: track.artist,
        album: track.album,
        duration: track.duration,
        format: track.format,
        artwork: track.artwork,
        fileSize: track.fileSize,
        mtimeMs: track.mtimeMs,
      })),
    };
    this.cacheWriteQueue = this.cacheWriteQueue.then(() => new Promise((resolve) => {
      try {
        atomicWriteJson(this.cacheFile(folder), record);
      } catch (error) {
        this.log(`cache write failed for ${folder}: ${error.message}`);
      }
      resolve();
    }));
    return this.cacheWriteQueue;
  }

  /**
   * Returns cached tracks immediately when available, otherwise scans and
   * persists the cache. Deduplicates concurrent loads of the same folder.
   */
  async openFolder(folder, { forceScan = false } = {}) {
    const resolved = path.resolve(folder);
    if (!forceScan && this.folderCache.has(resolved)) {
      return this.folderCache.get(resolved);
    }
    if (!forceScan) {
      const cached = this.readCache(resolved);
      if (cached) {
        this.folderCache.set(resolved, cached);
        this.scheduleIndexRefresh();
        return cached;
      }
    }
    if (this.folderLoading.has(resolved)) return this.folderLoading.get(resolved);
    const promise = (async () => {
      this.scanning.add(resolved);
      try {
        const tracks = await this.scanFolder(resolved);
        this.folderCache.set(resolved, tracks);
        await this.writeCache(resolved, tracks);
        this.scheduleIndexRefresh();
        return tracks;
      } finally {
        this.scanning.delete(resolved);
        this.folderLoading.delete(resolved);
      }
    })();
    this.folderLoading.set(resolved, promise);
    return promise;
  }

  async smartRefresh(folder) {
    const resolved = path.resolve(folder);
    const cached = this.readCache(resolved);
    if (!cached || cached.length === 0) {
      const error = new Error('Smart Refresh requires an existing folder cache.');
      error.code = 'cacheUnavailable';
      throw error;
    }
    if (!cached.every((track) => track.fileSize > 0 && track.mtimeMs > 0)) {
      const error = new Error('Cached file attributes are incomplete.');
      error.code = 'incompleteCache';
      throw error;
    }
    const started = Date.now();
    const inventory = await this.inventory(resolved);
    const cachedByPath = new Map(cached.map((track) => [track.path, track]));
    const missing = cached.filter((track) => !inventory.has(track.path));
    if (missing.length) {
      const error = new Error(`Inventory is missing ${missing.length} cached audio files. Cache preserved.`);
      error.code = 'incompleteInventory';
      error.missing = missing.length;
      throw error;
    }
    let unchanged = 0;
    let updated = 0;
    let added = 0;
    const result = [];
    for (const [file, info] of inventory) {
      const previous = cachedByPath.get(file);
      if (previous) {
        const sameSize = previous.fileSize === info.size;
        const sameDate = Math.abs(previous.mtimeMs - Math.trunc(info.mtimeMs)) < 1;
        if (sameSize && sameDate) {
          result.push(previous);
          unchanged += 1;
        } else {
          result.push(await this.parseTrack(file));
          updated += 1;
        }
      } else {
        result.push(await this.parseTrack(file));
        added += 1;
      }
    }
    sortTracks(result);
    this.folderCache.set(resolved, result);
    await this.writeCache(resolved, result);
    this.scheduleIndexRefresh();
    return {
      tracks: result,
      unchanged,
      updated,
      added,
      elapsed: (Date.now() - started) / 1000,
    };
  }

  async inventory(folder) {
    const resolved = path.resolve(folder);
    let stat;
    try {
      stat = await fsp.stat(resolved);
    } catch {
      throw new Error('Music folder is unavailable.');
    }
    if (!stat.isDirectory()) throw new Error('Music folder is unavailable.');
    const files = await this.enumerateAudio(resolved, { strict: true });
    const map = new Map();
    for (const file of files) {
      const fileStat = await fsp.stat(file);
      if (!fileStat.isFile()) continue;
      map.set(path.resolve(file), {
        path: path.resolve(file),
        size: fileStat.size,
        mtimeMs: fileStat.mtimeMs,
      });
    }
    return map;
  }

  async fullRescan(folder, { confirmReduction = false, previousCount = null } = {}) {
    const resolved = path.resolve(folder);
    const before = await this.inventory(resolved);
    if (before.size === 0) {
      const error = new Error('Full Rescan stopped: empty inventory. Cache preserved.');
      error.code = 'emptyInventory';
      throw error;
    }
    const scanner = async (file) => this.parseTrack(file);
    const files = [...before.keys()];
    const tracks = await this.mapLimit(files, 2, scanner);
    const after = await this.inventory(resolved);
    const beforePaths = new Set(before.keys());
    const afterPaths = new Set(after.keys());
    const scannedPaths = new Set(tracks.map((track) => track.path));
    if (beforePaths.size !== afterPaths.size
      || [...beforePaths].some((item) => !afterPaths.has(item))
      || afterPaths.size !== scannedPaths.size
      || [...afterPaths].some((item) => !scannedPaths.has(item))) {
      const error = new Error('Full Rescan stopped: inconsistent inventory. Cache preserved.');
      error.code = 'inconsistent';
      throw error;
    }
    sortTracks(tracks);
    const previous = previousCount ?? this.folderCache.get(resolved)?.length ?? this.readCache(resolved)?.length ?? 0;
    if (!confirmReduction && previous > 0 && tracks.length < previous) {
      return {
        needsConfirmation: true,
        previousCount: previous,
        count: tracks.length,
        missing: previous - tracks.length,
      };
    }
    this.folderCache.set(resolved, tracks);
    await this.writeCache(resolved, tracks);
    this.scheduleIndexRefresh();
    return { tracks, count: tracks.length, previousCount: previous, needsConfirmation: false };
  }

  /** Resolve dropped paths: directories, playlists and audio files. */
  async importPaths(pathsToImport) {
    const collected = [];
    const seen = new Set();
    const push = (track) => {
      if (track && !seen.has(track.path)) {
        seen.add(track.path);
        collected.push(track);
      }
    };
    for (const raw of pathsToImport) {
      const resolved = path.resolve(raw);
      let stat;
      try {
        stat = await fsp.stat(resolved);
      } catch {
        continue;
      }
      if (stat.isDirectory()) {
        const files = await this.enumerateAudio(resolved, { strict: false });
        const tracks = await this.mapLimit(files, 2, (file) => this.parseTrack(file));
        tracks.forEach(push);
      } else if (isPlaylistFile(resolved)) {
        const tracks = await this.parsePlaylistFile(resolved);
        tracks.forEach(push);
      } else if (isAudioFile(resolved)) {
        push(await this.parseTrack(resolved));
      }
    }
    return collected;
  }

  async trackInfo(pathsToLoad) {
    const result = [];
    const index = this.buildIndexMap();
    for (const raw of pathsToLoad) {
      if (typeof raw !== 'string' || !raw.trim()) continue;
      const resolved = path.resolve(raw);
      const known = index.get(resolved) || this.pathInfo.get(resolved);
      if (known) {
        result.push(known);
        continue;
      }
      if (!isAudioFile(resolved)) continue;
      try {
        await fsp.access(resolved);
      } catch {
        continue;
      }
      const track = await this.parseTrack(resolved, { withArtwork: true });
      this.pathInfo.set(resolved, track);
      result.push(track);
    }
    return result;
  }

  // MARK: - Playlist files

  async parsePlaylistFile(file) {
    const ext = path.extname(file).slice(1).toLowerCase();
    const tracks = [];
    const pushPath = async (raw) => {
      const value = normalizePlaylistRelative(raw);
      if (!value) return;
      let target;
      try {
        target = value.toLowerCase().startsWith('file://')
          ? new URL(value).pathname
          : path.resolve(path.dirname(file), value);
        if (isAbsoluteLike(value) && !value.toLowerCase().startsWith('file://')) {
          target = path.resolve(value);
        }
      } catch {
        return;
      }
      if (!isAudioFile(target)) return;
      try {
        await fsp.access(target);
      } catch {
        // Keep saved playlist references even when the file is temporarily gone.
        const base = path.basename(target, path.extname(target));
        const split = splitName(base);
        tracks.push({
          id: crypto.randomUUID(),
          path: target,
          title: split.title,
          artist: split.artist,
          album: '',
          duration: 0,
          format: path.extname(target).slice(1).toUpperCase(),
          artwork: null,
          fileSize: 0,
          mtimeMs: 0,
        });
        return;
      }
      tracks.push(await this.parseTrack(target));
    };

    try {
      const text = await fsp.readFile(file, 'utf8');
      if (ext === 'm3u' || ext === 'm3u8') {
        for (const rawLine of text.split(/\r?\n/)) {
          const line = rawLine.trim();
          if (!line || line.startsWith('#')) continue;
          await pushPath(line);
        }
      } else if (ext === 'pls') {
        for (const rawLine of text.split(/\r?\n/)) {
          const line = rawLine.trim();
          if (!/^file\d*\s*=/i.test(line)) continue;
          const index = line.indexOf('=');
          if (index >= 0) await pushPath(line.slice(index + 1).trim());
        }
      } else if (ext === 'xspf') {
        for (const match of text.matchAll(/<location>([\s\S]*?)<\/location>/gi)) {
          const body = match[1].replaceAll('&amp;', '&').trim();
          if (!body) continue;
          if (body.includes('://')) {
            if (body.startsWith('file://')) await pushPath(body);
          } else {
            await pushPath(body);
          }
        }
      } else if (ext === 'json') {
        const parsed = JSON.parse(text);
        const list = Array.isArray(parsed) ? parsed : (Array.isArray(parsed.tracks) ? parsed.tracks : []);
        for (const item of list) {
          if (typeof item === 'string') await pushPath(item);
          else if (item && typeof item === 'object') {
            const value = item.path || item.file || item.location || item.url || item.trackPath;
            if (typeof value === 'string') await pushPath(value);
          }
        }
      }
    } catch (error) {
      this.log(`playlist import failed for ${file}: ${error.message}`);
    }
    const seen = new Set();
    return tracks.filter((track) => {
      if (seen.has(track.path)) return false;
      seen.add(track.path);
      return true;
    });
  }

  // MARK: - Global search index

  buildIndexMap() {
    const map = new Map();
    for (const tracks of this.folderCache.values()) {
      for (const track of tracks) {
        if (!map.has(track.path)) map.set(track.path, track);
      }
    }
    for (const [key, track] of this.pathInfo) {
      if (!map.has(key)) map.set(key, track);
    }
    return map;
  }

  getIndex() {
    const tracks = [...this.buildIndexMap().values()];
    sortTracks(tracks);
    return tracks;
  }

  scheduleIndexRefresh() {
    if (this.indexTimer) return;
    this.indexTimer = setTimeout(() => {
      this.indexTimer = null;
      this.emit('index', this.getIndex());
      this.warmPlaylistOnlyMetadata();
    }, 80);
  }

  /** Parse metadata only for playlist entries that are not in any folder. */
  async warmPlaylistOnlyMetadata() {
    if (!this.playlistStore || this.indexExtraWarmStarted) return;
    this.indexExtraWarmStarted = true;
    try {
      const paths = new Set(this.playlistStore.all().flatMap((playlist) => playlist.trackPaths));
      const known = this.buildIndexMap();
      const missing = [...paths].filter((item) => {
        const resolved = path.resolve(item);
        return !known.has(resolved) && !this.playlistProbeMisses.has(resolved) && isAudioFile(resolved);
      });
      if (!missing.length) return;
      const chunks = [];
      for (let i = 0; i < missing.length; i += 4) chunks.push(missing.slice(i, i + 4));
      for (const chunk of chunks) {
        const loaded = [];
        for (const item of chunk) {
          try {
            await fsp.access(item);
            const track = await this.parseTrack(item);
            this.pathInfo.set(path.resolve(item), track);
            loaded.push(track);
          } catch {
            this.playlistProbeMisses.add(path.resolve(item));
          }
        }
        if (loaded.length) this.emit('index', this.getIndex());
      }
    } finally {
      this.indexExtraWarmStarted = false;
    }
  }

  async warmAllFolders() {
    const folders = this.getFolders();
    for (const folder of folders) {
      if (this.folderCache.has(folder)) continue;
      const cached = this.readCache(folder);
      if (cached) {
        this.folderCache.set(folder, cached);
        this.scheduleIndexRefresh();
      } else {
        try {
          await this.openFolder(folder);
        } catch (error) {
          this.log(`background folder load failed for ${folder}: ${error.message}`);
        }
      }
    }
    this.scheduleIndexRefresh();
  }
}

module.exports = { LibraryService, sortTracks, normalizeTrack };
