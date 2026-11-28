'use strict';

const crypto = require('node:crypto');
const fs = require('node:fs');
const path = require('node:path');
const { atomicWriteJson, debounce, readJson, sha256 } = require('./util');

function validPlaylist(value) {
  return value && typeof value === 'object'
    && typeof value.id === 'string'
    && typeof value.name === 'string'
    && Array.isArray(value.trackPaths)
    && value.trackPaths.every((item) => typeof item === 'string');
}

/**
 * Saved playlists with the same safety model as the macOS app:
 * Playlists.json plus a previous valid copy. Invalid data is never silently
 * replaced by an empty list.
 */
class PlaylistStore {
  constructor(file, previousFile) {
    this.file = file;
    this.previousFile = previousFile;
    this.playlists = this.load();
    this.persist = debounce(() => this.flush(), 100);
  }

  load() {
    const sources = [
      ['Playlists.json', readJson(this.file, null)],
      ['Playlists.previous.json', readJson(this.previousFile, null)],
    ];
    for (const [source, value] of sources) {
      if (Array.isArray(value) && value.every(validPlaylist)) {
        const normalized = value.map((item) => ({
          id: item.id,
          name: item.name,
          trackPaths: [...new Set(item.trackPaths)],
        }));
        if (source !== 'Playlists.json' && normalized.length) {
          try { atomicWriteJson(this.file, normalized); } catch { /* ignore */ }
        }
        return normalized;
      }
    }
    return [];
  }

  all() {
    return this.playlists.map((item) => ({ ...item, trackPaths: [...item.trackPaths] }));
  }

  find(id) {
    return this.playlists.find((item) => item.id === id) || null;
  }

  flush() {
    try {
      if (fs.existsSync(this.file)) {
        const current = readJson(this.file, null);
        if (Array.isArray(current) && current.every(validPlaylist)) {
          atomicWriteJson(this.previousFile, current);
        }
      }
      atomicWriteJson(this.file, this.playlists);
    } catch {
      // Keep the current session usable even if persistence fails.
    }
  }

  save() {
    this.persist();
    return this.all();
  }

  create(name) {
    const trimmed = String(name || '').trim();
    if (!trimmed) return { ok: false, error: 'Choose a playlist name.' };
    const playlist = { id: crypto.randomUUID(), name: trimmed, trackPaths: [] };
    this.playlists.push(playlist);
    this.save();
    return { ok: true, playlist, playlists: this.all() };
  }

  rename(id, name) {
    const trimmed = String(name || '').trim();
    const playlist = this.find(id);
    if (!playlist) return { ok: false, error: 'The playlist no longer exists.' };
    if (!trimmed) return { ok: false, error: 'Choose a playlist name.' };
    playlist.name = trimmed;
    this.save();
    return { ok: true, playlists: this.all() };
  }

  remove(id) {
    const index = this.playlists.findIndex((item) => item.id === id);
    if (index < 0) return { ok: false, error: 'The playlist no longer exists.' };
    this.playlists.splice(index, 1);
    this.save();
    return { ok: true, playlists: this.all() };
  }

  addPaths(id, paths, insertionSlot = null) {
    const playlist = this.find(id);
    if (!playlist) return { ok: false, error: 'The playlist no longer exists.' };
    const existing = new Set(playlist.trackPaths.map((item) => path.resolve(item)));
    let slot = Number.isInteger(insertionSlot)
      ? Math.min(Math.max(0, insertionSlot), playlist.trackPaths.length)
      : playlist.trackPaths.length;
    let added = 0;
    for (const raw of paths) {
      if (typeof raw !== 'string') continue;
      const resolved = path.resolve(raw);
      if (existing.has(resolved)) continue;
      existing.add(resolved);
      playlist.trackPaths.splice(slot, 0, resolved);
      slot += 1;
      added += 1;
    }
    if (added) this.save();
    return { ok: true, added, playlists: this.all() };
  }

  setPaths(id, paths) {
    const playlist = this.find(id);
    if (!playlist) return { ok: false, error: 'The playlist no longer exists.' };
    playlist.trackPaths = [...new Set(paths.map((item) => path.resolve(item)))];
    this.save();
    return { ok: true, playlists: this.all() };
  }

  removeIndexes(id, indexes) {
    const playlist = this.find(id);
    if (!playlist) return { ok: false, error: 'The playlist no longer exists.' };
    const sorted = [...new Set(indexes)]
      .filter((index) => Number.isInteger(index) && index >= 0 && index < playlist.trackPaths.length)
      .sort((a, b) => b - a);
    for (const index of sorted) playlist.trackPaths.splice(index, 1);
    if (sorted.length) this.save();
    return { ok: true, removed: sorted.length, playlists: this.all() };
  }

  removeIndex(id, index) {
    return this.removeIndexes(id, [index]);
  }

  reorder(id, sourcePath, destinationPath, after = false) {
    const playlist = this.find(id);
    if (!playlist) return { ok: false, error: 'The playlist no longer exists.' };
    const original = [...playlist.trackPaths];
    const sourceIndex = original.indexOf(sourcePath);
    const destinationIndex = original.indexOf(destinationPath);
    if (sourceIndex < 0 || destinationIndex < 0) return { ok: false };
    let slot = destinationIndex + (after ? 1 : 0);
    const moved = original.splice(sourceIndex, 1)[0];
    const insertion = slot - (sourceIndex < slot ? 1 : 0);
    original.splice(insertion, 0, moved);
    if (original.join('\u0000') === playlist.trackPaths.join('\u0000')) {
      return { ok: true, changed: false, playlists: this.all() };
    }
    playlist.trackPaths = original;
    this.save();
    return { ok: true, changed: true, playlists: this.all() };
  }

  /** Removes missing files after an explicit user confirmation. */
  removeMissing(id, missing) {
    const playlist = this.find(id);
    if (!playlist) return { ok: false, error: 'The playlist no longer exists.' };
    const remove = new Set(missing.map((item) => path.resolve(item)));
    const before = playlist.trackPaths.length;
    playlist.trackPaths = playlist.trackPaths.filter((item) => !remove.has(path.resolve(item)));
    const removed = before - playlist.trackPaths.length;
    if (removed) this.save();
    return { ok: true, removed, playlists: this.all() };
  }

  keyFor(pathValue) {
    return sha256(pathValue);
  }
}

module.exports = { PlaylistStore, validPlaylist };
