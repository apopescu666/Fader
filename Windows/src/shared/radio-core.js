'use strict';

/**
 * Pure radio model shared by the main process, renderer and tests.
 * This is a direct port of the macOS RadioStation / RadioURLPolicy /
 * IcyTitleParser / RadioMetadataInterpreter rules.
 */

const URL_MAX_LENGTH = 2048;

function secureURL(raw) {
  if (typeof raw !== 'string') return null;
  const trimmed = raw.trim();
  if (!trimmed || trimmed.length > URL_MAX_LENGTH || /\s/.test(trimmed)) return null;
  let components;
  try {
    components = new URL(trimmed);
  } catch {
    return null;
  }
  if (components.protocol !== 'https:') return null;
  if (!components.hostname) return null;
  if (components.username || components.password) return null;
  if (components.port) {
    const port = Number(components.port);
    if (!Number.isInteger(port) || port < 1 || port > 65535) return null;
  }
  return trimmed;
}

function isSecureURL(raw) {
  return secureURL(raw) !== null;
}

function isDowngrade(original, resolved) {
  try {
    return new URL(original).protocol === 'https:' && new URL(resolved).protocol === 'http:';
  } catch {
    return false;
  }
}

function hostOf(raw) {
  try {
    const host = new URL(String(raw).trim()).hostname.toLowerCase();
    return host || null;
  } catch {
    return null;
  }
}

function shortHash(text) {
  // Stable, dependency-free 128-bit hash for manual station identities.
  // (Directory stations use their Radio Browser UUID.)
  const value = String(text);
  let h1 = 0x811c9dc5;
  let h2 = 0x01000193;
  let h3 = 0x9e3779b9;
  let h4 = 0x85ebca6b;
  for (let i = 0; i < value.length; i += 1) {
    const code = value.charCodeAt(i);
    h1 = Math.imul(h1 ^ code, 0x01000193) >>> 0;
    h2 = Math.imul(h2 + code, 0x85ebca6b) >>> 0;
    h3 = Math.imul(h3 ^ (code << (i % 13)), 0xc2b2ae35) >>> 0;
    h4 = Math.imul(h4 + (code * (i + 1)), 0x27d4eb2f) >>> 0;
  }
  return [h1, h2, h3, h4].map((n) => n.toString(16).padStart(8, '0')).join('');
}

function text(json, key) {
  const raw = json[key];
  if (raw === null || raw === undefined) return '';
  if (typeof raw === 'string') {
    const trimmed = raw.trim();
    return trimmed.toLowerCase() === 'null' ? '' : trimmed;
  }
  if (typeof raw === 'number') return String(raw);
  return '';
}

function integer(json, key, fallback = 0) {
  const raw = json[key];
  if (typeof raw === 'number' && Number.isFinite(raw)) return Math.trunc(raw);
  if (typeof raw === 'string') {
    const value = parseInt(raw, 10);
    return Number.isFinite(value) ? value : fallback;
  }
  return fallback;
}

function splitList(raw, limit = 12) {
  const seen = new Set();
  const result = [];
  for (const piece of String(raw ?? '').split(',')) {
    const value = piece.trim();
    if (!value) continue;
    const key = value.toLowerCase();
    if (seen.has(key)) continue;
    seen.add(key);
    result.push(value);
    if (result.length >= limit) break;
  }
  return result;
}

function splitTags(raw) {
  return splitList(raw, 12);
}

function stationFromAPI(json) {
  if (!json || typeof json !== 'object') return null;
  const candidates = [text(json, 'url_resolved'), text(json, 'url')].filter(Boolean);
  const url = candidates.find((value) => isSecureURL(value)) || candidates[0];
  if (!url) return null;
  const name = text(json, 'name');
  const resolvedName = name || hostOf(url) || '';
  if (!resolvedName) return null;
  const uuid = text(json, 'stationuuid');
  return decorateStation({
    id: uuid || `dir:${shortHash(url)}`,
    name: resolvedName,
    url,
    faviconURL: secureURL(text(json, 'favicon')),
    homepage: secureURL(text(json, 'homepage')),
    tags: splitList(text(json, 'tags'), 12),
    countryCode: text(json, 'countrycode').toUpperCase(),
    countryName: text(json, 'country'),
    languages: splitList(text(json, 'language'), 12),
    codec: text(json, 'codec'),
    bitrateKbps: integer(json, 'bitrate'),
    hls: integer(json, 'hls') === 1,
    lastCheckOk: integer(json, 'lastcheckok', 1) === 1,
    clickCount: integer(json, 'clickcount'),
    votes: integer(json, 'votes'),
    manual: false,
    description: '',
  });
}

function manualStation({ name, url, faviconURL = null, countryName = '', tags = [], description = '' }) {
  const secure = secureURL(url);
  if (!secure) return null;
  const trimmedName = String(name ?? '').trim();
  const label = trimmedName || hostOf(secure) || '';
  if (!label) return null;
  const country = String(countryName ?? '').trim();
  const cleanedTags = [];
  const seen = new Set();
  for (const raw of tags) {
    const tag = String(raw ?? '').trim();
    if (!tag) continue;
    const key = tag.toLowerCase();
    if (seen.has(key)) continue;
    seen.add(key);
    cleanedTags.push(tag);
    if (cleanedTags.length >= 12) break;
  }
  return decorateStation({
    id: `manual:${shortHash(secure)}`,
    name: label,
    url: secure,
    faviconURL: secureURL(faviconURL),
    homepage: null,
    tags: cleanedTags,
    countryCode: '',
    countryName: country || 'Custom station',
    languages: [],
    codec: '',
    bitrateKbps: 0,
    hls: /\.m3u8(?:$|\?)/i.test(secure),
    lastCheckOk: true,
    clickCount: 0,
    votes: 0,
    manual: true,
    description: String(description ?? '').trim(),
  });
}

function isPlayable(station) {
  return Boolean(station) && isSecureURL(station.url) && String(station.name || '').trim().length > 0;
}

/** Adds the derived display fields used by the SwiftUI station model. */
function decorateStation(station) {
  if (!station || typeof station !== 'object') return station;
  station.isPlayable = isPlayable(station);
  station.isHLSStream = isHLSStream(station);
  station.genreLabel = genreLabel(station);
  station.qualityLabel = qualityLabel(station);
  station.subtitle = subtitle(station);
  station.hostLabel = hostOf(station.url) || 'Radio';
  return station;
}

function isHLSStream(station) {
  return Boolean(station) && (station.hls === true || /\.m3u8(?:$|\?)/i.test(station.url || ''));
}

function genreLabel(station) {
  return (station.tags || []).slice(0, 2).join(', ');
}

function qualityLabel(station) {
  const parts = [];
  if (station.codec) parts.push(station.codec);
  if (station.bitrateKbps > 0) parts.push(`${station.bitrateKbps} kbps`);
  if (station.hls) parts.push('HLS');
  return parts.join(' · ');
}

function subtitle(station) {
  return [station.countryName, genreLabel(station)]
    .map((value) => String(value || '').trim())
    .filter(Boolean)
    .join(' · ');
}

function stationsFromData(data, requirePlayable = true) {
  let raw;
  try {
    raw = JSON.parse(Buffer.isBuffer(data) ? data.toString('utf8') : String(data));
  } catch {
    return null;
  }
  if (!Array.isArray(raw)) return null;
  const seen = new Set();
  const result = [];
  for (const object of raw) {
    const station = decorateStation(stationFromAPI(object));
    if (!station) continue;
    if (requirePlayable && !station.isPlayable) continue;
    if (seen.has(station.id)) continue;
    seen.add(station.id);
    result.push(station);
  }
  return result;
}

function facetsFromData(data) {
  let raw;
  try {
    raw = JSON.parse(Buffer.isBuffer(data) ? data.toString('utf8') : String(data));
  } catch {
    return null;
  }
  if (!Array.isArray(raw)) return null;
  const merged = new Map();
  for (const object of raw) {
    const name = String(object.name ?? '').trim();
    if (!name) continue;
    const countRaw = object.stationcount;
    const count = Number.parseInt(String(countRaw ?? '0'), 10) || 0;
    const code = String(object.iso_3166_1 ?? object.iso_639 ?? '').trim().toUpperCase();
    const id = code ? `${code}|${name.toLowerCase()}` : name.toLowerCase();
    const existing = merged.get(id);
    if (existing) {
      existing.count += count;
    } else {
      merged.set(id, { name, count, code, id });
    }
  }
  return [...merged.values()].sort((a, b) =>
    a.name.localeCompare(b.name, 'en', { sensitivity: 'base' }));
}

const SORTS = {
  popularity: { title: 'Popularity', order: 'clickcount', reverse: true },
  name: { title: 'Name', order: 'name', reverse: false },
  bitrate: { title: 'Bitrate', order: 'bitrate', reverse: true },
};

function sortStations(stations, sort) {
  if (sort === 'name') {
    return [...stations].sort((a, b) =>
      a.name.localeCompare(b.name, 'en', { sensitivity: 'base' }));
  }
  if (sort === 'bitrate') {
    return [...stations].sort((a, b) => b.bitrateKbps - a.bitrateKbps);
  }
  return [...stations];
}

function promotedSecureURL(raw) {
  const trimmed = String(raw ?? '').trim();
  if (!trimmed.toLowerCase().startsWith('http://')) return null;
  return secureURL(`https://${trimmed.slice('http://'.length)}`);
}

function parseIcyTitle(raw) {
  if (typeof raw !== 'string') return null;
  let value = raw.replace(/[\u0000-\u001f\u007f]/g, ' ').trim();
  if (!value || value.toLowerCase() === 'null') return null;
  if (value.length > 200) value = value.slice(0, 200);
  for (const separator of [' - ', ' – ', ' — ']) {
    const index = value.indexOf(separator);
    if (index > 0) {
      const artist = value.slice(0, index).trim();
      const title = value.slice(index + separator.length).trim();
      if (artist && title) return { artist, title, raw: value };
    }
  }
  return { artist: null, title: value, raw: value };
}

function interpretMetadata(items) {
  const fields = { artist: null, title: null, streamTitle: null };
  for (const item of items || []) {
    const value = String(item.value || '').trim();
    if (!value) continue;
    const key = String(item.commonKey || item.key || '').toLowerCase();
    const rawKey = String(item.key || '').toLowerCase();
    const info = String(item.extraInfo || '').toLowerCase();
    if (info.includes('streamtitle') || key.includes('streamtitle') || key.includes('icy')) {
      fields.streamTitle = value;
    } else if (rawKey === 'tit2' || key === 'title' || key.includes('title')) {
      fields.title = value;
    } else if (rawKey === 'tpe1' || key === 'artist' || key.includes('artist')) {
      fields.artist = value;
    }
  }
  return fields;
}

const ORIGIN_TITLES = {
  favorites: 'Favorites',
  recent: 'Recently Played',
  popular: 'Popular Stations',
  country: 'Stations',
  genre: 'Stations',
  language: 'Stations',
  search: 'Stations',
  custom: 'My Stations',
  other: 'Radio',
};

module.exports = {
  URL_MAX_LENGTH,
  secureURL,
  isSecureURL,
  isDowngrade,
  hostOf,
  shortHash,
  splitList,
  splitTags,
  stationFromAPI,
  manualStation,
  isPlayable,
  isHLSStream,
  genreLabel,
  qualityLabel,
  subtitle,
  stationsFromData,
  facetsFromData,
  SORTS,
  sortStations,
  promotedSecureURL,
  parseIcyTitle,
  interpretMetadata,
  ORIGIN_TITLES,
  decorateStation,
};
