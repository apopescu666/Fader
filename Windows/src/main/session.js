'use strict';

const crypto = require('node:crypto');
const { atomicWriteJson, debounce, readJson } = require('./util');

function cleanTrack(track) {
  if (!track || typeof track.path !== 'string') return null;
  return {
    id: typeof track.id === 'string' && track.id ? track.id : crypto.randomUUID(),
    path: track.path,
    title: String(track.title || ''),
    artist: String(track.artist || ''),
    album: String(track.album || ''),
    duration: Number.isFinite(track.duration) ? track.duration : 0,
    format: String(track.format || ''),
    artwork: typeof track.artwork === 'string' ? track.artwork : null,
    fileSize: Number.isFinite(track.fileSize) ? track.fileSize : 0,
    mtimeMs: Number.isFinite(track.mtimeMs) ? track.mtimeMs : 0,
  };
}

/** PlaybackSession.json: queue, folder source, position, shuffle/repeat. */
class SessionStore {
  constructor(file) {
    this.file = file;
    this.pending = null;
    this.write = debounce(() => this.flush(), 150);
  }

  load() {
    const raw = readJson(this.file, null);
    if (!raw || typeof raw !== 'object') return null;
    const queue = Array.isArray(raw.queue) ? raw.queue.map(cleanTrack).filter(Boolean) : [];
    const folderTracks = Array.isArray(raw.folderTracks)
      ? raw.folderTracks.map(cleanTrack).filter(Boolean) : [];
    if (!queue.length && !folderTracks.length) return null;
    return {
      queue,
      folderTracks,
      isFolderPlayback: Boolean(raw.isFolderPlayback),
      currentIndex: Number.isInteger(raw.currentIndex) ? raw.currentIndex : -1,
      shuffle: Boolean(raw.shuffle),
      repeatMode: ['off', 'all', 'one'].includes(raw.repeatMode) ? raw.repeatMode : 'off',
    };
  }

  save(snapshot) {
    this.pending = {
      queue: (snapshot.queue || []).map(cleanTrack).filter(Boolean),
      folderTracks: (snapshot.folderTracks || []).map(cleanTrack).filter(Boolean),
      isFolderPlayback: Boolean(snapshot.isFolderPlayback),
      currentIndex: Number.isInteger(snapshot.currentIndex) ? snapshot.currentIndex : -1,
      shuffle: Boolean(snapshot.shuffle),
      repeatMode: ['off', 'all', 'one'].includes(snapshot.repeatMode) ? snapshot.repeatMode : 'off',
    };
    this.write();
  }

  clear() {
    this.pending = null;
    this.write.cancel();
    try {
      require('node:fs').rmSync(this.file, { force: true });
    } catch {
      // ignore
    }
  }

  flush() {
    if (!this.pending) return;
    try {
      atomicWriteJson(this.file, this.pending);
    } catch {
      // Session persistence must never stop playback.
    }
  }
}

module.exports = { SessionStore };
