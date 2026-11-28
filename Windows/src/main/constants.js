'use strict';

const path = require('node:path');

const APP_VERSION = '2.0.78';
const APP_BUILD = 78;
const APP_NAME = 'Fader';
const USER_AGENT = `Fader/${APP_VERSION} (Windows)`;

/** Playable extensions, mirroring Library.audioExtensions in the macOS source. */
const AUDIO_EXTENSIONS = new Set([
  'mp3', 'm4a', 'aac', 'flac', 'wav', 'aiff', 'aif',
  'ogg', 'oga', 'wma', 'opus', 'mp4',
]);

const PLAYLIST_EXTENSIONS = new Set(['m3u', 'm3u8', 'pls', 'xspf', 'json']);

const MIME_TYPES = {
  '.mp3': 'audio/mpeg',
  '.m4a': 'audio/mp4',
  '.aac': 'audio/aac',
  '.mp4': 'audio/mp4',
  '.flac': 'audio/flac',
  '.wav': 'audio/wav',
  '.aif': 'audio/aiff',
  '.aiff': 'audio/aiff',
  '.ogg': 'audio/ogg',
  '.oga': 'audio/ogg',
  '.opus': 'audio/ogg',
  '.wma': 'audio/x-ms-wma',
  '.m3u': 'audio/x-mpegurl',
  '.m3u8': 'application/vnd.apple.mpegurl',
  '.jpg': 'image/jpeg',
  '.jpeg': 'image/jpeg',
  '.png': 'image/png',
  '.gif': 'image/gif',
  '.webp': 'image/webp',
  '.bmp': 'image/bmp',
  '.html': 'text/html; charset=utf-8',
  '.css': 'text/css; charset=utf-8',
  '.js': 'text/javascript; charset=utf-8',
  '.mjs': 'text/javascript; charset=utf-8',
  '.json': 'application/json; charset=utf-8',
  '.svg': 'image/svg+xml',
  '.woff2': 'font/woff2',
  '.woff': 'font/woff',
  '.map': 'application/json',
};

const RADIO_BROWSER_HOSTS = [
  'https://all.api.radio-browser.info',
  'https://de1.api.radio-browser.info',
  'https://de2.api.radio-browser.info',
];

const RADIO_CACHE_TTL = 10 * 60 * 1000;
const RADIO_MIN_INTERVAL = 250;

function mimeFor(filePath) {
  return MIME_TYPES[path.extname(filePath).toLowerCase()] || 'application/octet-stream';
}

module.exports = {
  APP_NAME,
  APP_VERSION,
  APP_BUILD,
  USER_AGENT,
  AUDIO_EXTENSIONS,
  PLAYLIST_EXTENSIONS,
  MIME_TYPES,
  RADIO_BROWSER_HOSTS,
  RADIO_CACHE_TTL,
  RADIO_MIN_INTERVAL,
  mimeFor,
};
