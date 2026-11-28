'use strict';

const fs = require('node:fs');
const fsp = require('node:fs/promises');
const path = require('node:path');
const { ensureDir, sha256 } = require('./util');
const { requestBuffer } = require('./http');
const { isBitmap } = require('./artwork');
const { secureURL, isDowngrade, hostOf } = require('../shared/radio-core');
const { USER_AGENT } = require('./constants');

const MAX_HTML = 1_024_000;
const MAX_IMAGE = 1_500_000;

function normalizeName(value) {
  let text = String(value || '').toLowerCase();
  const open = text.indexOf('(');
  if (open >= 0) text = text.slice(0, open);
  return text.replace(/[^a-z0-9]/g, '');
}

function sameStation(first, second) {
  if (first.countryCode && second.countryCode
    && first.countryCode.toLowerCase() !== second.countryCode.toLowerCase()) return false;
  return normalizeName(first.name) === normalizeName(second.name);
}

function originOf(raw) {
  const secure = secureURL(raw);
  if (!secure) return null;
  try {
    const url = new URL(secure);
    return secureURL(`https://${url.host}/`);
  } catch {
    return null;
  }
}

function homepageFor(station) {
  let raw = String(station.homepage || '').trim();
  if (raw) {
    if (raw.toLowerCase().startsWith('http://')) raw = `https://${raw.slice(7)}`;
    const secure = secureURL(raw);
    if (secure) return secure;
  }
  return originOf(station.url);
}

function homepagesFor(station) {
  const result = [];
  const primary = homepageFor(station);
  if (primary) result.push(primary);
  const faviconRoot = originOf(station.faviconURL);
  if (faviconRoot && !result.includes(faviconRoot)) result.push(faviconRoot);
  return result;
}

function lautFmSlug(station) {
  for (const raw of [station.url, station.homepage || '']) {
    const trimmed = String(raw || '').trim();
    if (!trimmed) continue;
    let parsed;
    try { parsed = new URL(trimmed); } catch { continue; }
    const host = parsed.hostname.toLowerCase();
    const isLaut = host === 'laut.fm' || host === 'www.laut.fm'
      || host === 'stream.laut.fm' || host.endsWith('.stream.laut.fm');
    if (!isLaut) continue;
    const pathValue = parsed.pathname.replace(/^\/+|\/+$/g, '');
    const first = pathValue.split('/').filter(Boolean)[0];
    if (first) return first;
    if (host.endsWith('.stream.laut.fm')) {
      const slug = host.slice(0, -'.stream.laut.fm'.length);
      if (slug) return slug;
    }
  }
  return null;
}

function isUnsupportedURL(url) {
  const pathPart = String(url).split('?')[0].toLowerCase();
  return pathPart.endsWith('.ico') || pathPart.endsWith('.svg');
}

function escapeRegExp(value) {
  return String(value).replace(/[.*+?^${}()|[\]\\]/g, '\\$&');
}

function attributesIn(tag) {
  const attributes = {};
  const regex = /([a-zA-Z_:][-a-zA-Z0-9_:.]*)\s*=\s*(?:"([^"]*)"|'([^']*)')/g;
  let match;
  while ((match = regex.exec(tag)) !== null) {
    attributes[match[1].toLowerCase()] = match[2] ?? match[3] ?? '';
  }
  return attributes;
}

function absoluteURL(value, base) {
  const trimmed = String(value || '').trim();
  if (!trimmed) return null;
  try {
    const resolved = new URL(trimmed, base);
    if (resolved.protocol !== 'https:' || !resolved.hostname) return null;
    const text = resolved.toString();
    if (isUnsupportedURL(text)) return null;
    return text;
  } catch {
    return null;
  }
}

function iconCandidates(html, baseURL) {
  const apple = [];
  const icons = [];
  const social = [];
  const linkRegex = /<link\b[^>]*>/gi;
  const metaRegex = /<meta\b[^>]*>/gi;
  let match;
  while ((match = linkRegex.exec(html)) !== null) {
    const attributes = attributesIn(match[0]);
    const rel = String(attributes.rel || '').toLowerCase();
    const href = String(attributes.href || '').trim();
    if (!href) continue;
    const absolute = absoluteURL(href, baseURL);
    if (!absolute) continue;
    if (rel.includes('apple-touch-icon')) apple.push(absolute);
    else if (rel.split(/[\s\t]+/).some((item) => item === 'icon' || item === 'shortcut')) icons.push(absolute);
  }
  while ((match = metaRegex.exec(html)) !== null) {
    const attributes = attributesIn(match[0]);
    const property = String(attributes.property || attributes.name || '').toLowerCase();
    const content = String(attributes.content || '').trim();
    if (property !== 'og:image' && property !== 'twitter:image') continue;
    if (!content) continue;
    const absolute = absoluteURL(content, baseURL);
    if (absolute) social.push(absolute);
  }
  const seen = new Set();
  const result = [];
  for (const candidate of [...apple, ...icons, ...social]) {
    const cleaned = candidate.split('?')[0];
    if (!cleaned || seen.has(cleaned) || isUnsupportedURL(cleaned)) continue;
    seen.add(cleaned);
    result.push(cleaned);
    if (result.length >= 12) break;
  }
  return result;
}

/**
 * The validated logo cascade from Fader Radio 2.1.7. Successful station covers
 * are persisted under a signature hash, so they are never re-fetched per visit.
 */
class RadioLogoResolver {
  constructor({ directory, browserClient, log = () => {} }) {
    this.directory = ensureDir(directory);
    this.browserClient = browserClient;
    this.log = log;
    this.resolved = new Map(); // signature -> hash|null
    this.inFlight = new Map();
    this.pending = 0;
    this.maxPending = 2;
    this.waiters = [];
    this.urlHashes = new Map();
  }

  stationSignature(station) {
    return sha256([
      station.id,
      station.faviconURL || '',
      station.homepage || '',
      station.url,
    ].join('|'));
  }

  stationCachePath(station) {
    return path.join(this.directory, this.stationSignature(station));
  }

  cached(station) {
    const hash = this.stationSignature(station);
    try {
      const stat = fs.statSync(path.join(this.directory, hash));
      if (stat.isFile() && stat.size > 0) return `/radio-art/${hash}`;
    } catch {
      // not cached
    }
    return null;
  }

  async acquire() {
    if (this.pending < this.maxPending) {
      this.pending += 1;
      return;
    }
    await new Promise((resolve) => this.waiters.push(resolve));
    this.pending += 1;
  }

  release() {
    this.pending = Math.max(0, this.pending - 1);
    const waiter = this.waiters.shift();
    if (waiter) waiter();
  }

  async logo(station) {
    const key = this.stationSignature(station);
    if (this.resolved.has(key)) return this.resolved.get(key);
    const existing = this.cached(station);
    if (existing) {
      this.resolved.set(key, existing);
      return existing;
    }
    if (this.inFlight.has(key)) return this.inFlight.get(key);
    const promise = (async () => {
      await this.acquire();
      try {
        const hash = await this.resolveDirect(station, key);
        let finalHash = hash;
        if (!finalHash && this.browserClient?.artworkAlternates) {
          try {
            const alternates = await this.browserClient.artworkAlternates(
              station.name, station.countryCode, 20);
            for (const other of alternates) {
              if (other.id === station.id || !sameStation(other, station)) continue;
              const otherHash = await this.resolveDirect(other, null);
              if (otherHash) {
                finalHash = await this.copyHash(otherHash, key);
                break;
              }
            }
          } catch (error) {
            this.log(`logo alternates failed for ${station.name}: ${error.message}`);
          }
        }
        const value = finalHash ? `/radio-art/${finalHash}` : null;
        this.resolved.set(key, value);
        return value;
      } finally {
        this.release();
        this.inFlight.delete(key);
      }
    })();
    this.inFlight.set(key, promise);
    return promise;
  }

  async copyHash(sourceHash, targetKey) {
    if (!/^[a-f0-9]{64}$/.test(sourceHash) || !/^[a-f0-9]{64}$/.test(targetKey)) return null;
    try {
      await fsp.copyFile(path.join(this.directory, sourceHash), path.join(this.directory, targetKey));
      return targetKey;
    } catch {
      return sourceHash;
    }
  }

  async saveImage(station, key, data, contentType) {
    if (!data?.length || data.length > MAX_IMAGE) return null;
    if (contentType && !String(contentType).toLowerCase().startsWith('image/')) return null;
    if (!isBitmap(data)) return null;
    const target = key || this.stationSignature(station);
    try {
      await fsp.writeFile(path.join(this.directory, target), data);
      return target;
    } catch {
      return null;
    }
  }

  async fetchImage(url) {
    if (!secureURL(url) || isUnsupportedURL(url)) return null;
    const cachedHash = this.urlHashes.get(url);
    if (cachedHash) return cachedHash;
    try {
      const result = await requestBuffer(url, {
        timeout: 2500,
        maxBytes: MAX_IMAGE,
        headers: { Accept: 'image/*' },
      });
      if (result.status < 200 || result.status >= 300) return null;
      if (isDowngrade(url, result.finalUrl)) return null;
      const type = String(result.headers['content-type'] || '').toLowerCase();
      if (type && !type.startsWith('image/')) return null;
      if (!isBitmap(result.data)) return null;
      const hash = sha256(result.data);
      try { await fsp.writeFile(path.join(this.directory, hash), result.data); } catch { /* ignore */ }
      this.urlHashes.set(url, hash);
      return hash;
    } catch {
      return null;
    }
  }

  async resolveDirect(station, keyOverride = null) {
    // 1. Directory favicon, validated as a real bitmap.
    const favicon = secureURL(station.faviconURL);
    if (favicon && !isUnsupportedURL(favicon)) {
      const hash = await this.fetchImage(favicon);
      if (hash) {
        const final = keyOverride ? await this.copyHash(hash, keyOverride) : hash;
        return final;
      }
    }

    // 2. laut.fm official station API.
    const slug = lautFmSlug(station);
    if (slug) {
      try {
        const result = await requestBuffer(
          `https://api.laut.fm/station/${encodeURIComponent(slug)}`,
          { timeout: 2500, maxBytes: 256_000, headers: { Accept: 'application/json' } },
        );
        if (result.status >= 200 && result.status < 300) {
          const json = JSON.parse(result.data.toString('utf8'));
          const images = json?.images || {};
          const candidate = images.station_640x640 || images.station;
          if (candidate) {
            const hash = await this.fetchImage(candidate);
            if (hash) {
              const final = keyOverride ? await this.copyHash(hash, keyOverride) : hash;
              return final;
            }
          }
        }
      } catch {
        // Continue with the homepage cascade.
      }
    }

    // 3. Homepage(s) and every published icon candidate.
    for (const page of homepagesFor(station)) {
      try {
        const result = await requestBuffer(page, {
          timeout: 2500,
          maxBytes: MAX_HTML,
          headers: { Accept: 'text/html,application/xhtml+xml' },
        });
        if (result.status < 200 || result.status >= 300) continue;
        if (isDowngrade(page, result.finalUrl)) continue;
        const type = String(result.headers['content-type'] || '').toLowerCase();
        if (type && !type.startsWith('text/html') && !type.startsWith('application/xhtml')) continue;
        const html = result.data.toString('utf8');
        for (const candidate of iconCandidates(html, result.finalUrl)) {
          const hash = await this.fetchImage(candidate);
          if (hash) {
            const final = keyOverride ? await this.copyHash(hash, keyOverride) : hash;
            return final;
          }
        }
      } catch {
        // Try the next homepage.
      }
    }
    return null;
  }

  async testImage(url) {
    return (await this.fetchImage(url)) !== null;
  }
}

module.exports = {
  RadioLogoResolver,
  iconCandidates,
  homepageFor,
  homepagesFor,
  lautFmSlug,
  sameStation,
  normalizeName,
  isUnsupportedURL,
  originOf,
};
