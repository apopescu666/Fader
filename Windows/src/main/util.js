'use strict';

const crypto = require('node:crypto');
const fs = require('node:fs');
const path = require('node:path');

function sha256(value) {
  return crypto.createHash('sha256').update(value).digest('hex');
}

function ensureDir(dir) {
  fs.mkdirSync(dir, { recursive: true });
  return dir;
}

function readJson(file, fallback = null) {
  try {
    const raw = fs.readFileSync(file, 'utf8');
    return JSON.parse(raw);
  } catch {
    return fallback;
  }
}

function atomicWrite(file, data) {
  ensureDir(path.dirname(file));
  const temp = `${file}.tmp-${process.pid}-${Date.now()}`;
  const buffer = Buffer.isBuffer(data) ? data : Buffer.from(String(data), 'utf8');
  const fd = fs.openSync(temp, 'w');
  try {
    fs.writeSync(fd, buffer, 0, buffer.length, 0);
    fs.fsyncSync(fd);
  } finally {
    fs.closeSync(fd);
  }
  fs.renameSync(temp, file);
}

function atomicWriteJson(file, value) {
  atomicWrite(file, JSON.stringify(value, null, 2));
}

function debounce(fn, delay) {
  let timer = null;
  let lastArgs = null;
  const wrapped = (...args) => {
    lastArgs = args;
    if (timer) clearTimeout(timer);
    timer = setTimeout(() => {
      timer = null;
      fn(...lastArgs);
    }, delay);
  };
  wrapped.flush = () => {
    if (timer) {
      clearTimeout(timer);
      timer = null;
      if (lastArgs) fn(...lastArgs);
    }
  };
  wrapped.cancel = () => {
    if (timer) clearTimeout(timer);
    timer = null;
  };
  return wrapped;
}

function clamp(value, min, max) {
  return Math.min(max, Math.max(min, value));
}

function isAudioFile(filePath) {
  const ext = path.extname(filePath).slice(1).toLowerCase();
  return require('./constants').AUDIO_EXTENSIONS.has(ext);
}

function isPlaylistFile(filePath) {
  const ext = path.extname(filePath).slice(1).toLowerCase();
  return require('./constants').PLAYLIST_EXTENSIONS.has(ext);
}

function normalizedPath(filePath) {
  return path.resolve(filePath);
}

function samePath(a, b) {
  return path.resolve(a) === path.resolve(b);
}

function splitName(base) {
  const index = base.indexOf(' - ');
  if (index > 0) {
    const artist = base.slice(0, index).trim();
    const title = base.slice(index + 3).trim();
    if (artist && title) return { title, artist };
  }
  return { title: base, artist: 'Unknown' };
}

function formatTime(seconds) {
  if (!Number.isFinite(seconds) || seconds <= 0) return '0:00';
  const value = Math.max(0, Math.floor(seconds));
  return `${Math.floor(value / 60)}:${String(value % 60).padStart(2, '0')}`;
}

function escapeHtml(value) {
  return String(value ?? '')
    .replaceAll('&', '&amp;')
    .replaceAll('<', '&lt;')
    .replaceAll('>', '&gt;')
    .replaceAll('"', '&quot;')
    .replaceAll("'", '&#39;');
}

function fold(value) {
  return String(value ?? '')
    .normalize('NFD')
    .replace(/[\u0300-\u036f]/g, '')
    .toLowerCase();
}

function sleep(ms) {
  return new Promise((resolve) => setTimeout(resolve, ms));
}

module.exports = {
  atomicWrite,
  atomicWriteJson,
  clamp,
  debounce,
  ensureDir,
  escapeHtml,
  fold,
  formatTime,
  isAudioFile,
  isPlaylistFile,
  normalizedPath,
  readJson,
  samePath,
  sha256,
  sleep,
  splitName,
};
