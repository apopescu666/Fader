'use strict';

const {
  RADIO_BROWSER_HOSTS, RADIO_CACHE_TTL, RADIO_MIN_INTERVAL, USER_AGENT,
} = require('./constants');
const { requestBuffer, probeStream, HttpError, mapError } = require('./http');
const {
  stationsFromData, facetsFromData, sortStations, promotedSecureURL,
} = require('../shared/radio-core');

function sleep(ms) {
  return new Promise((resolve) => setTimeout(resolve, ms));
}

class RadioBrowserClient {
  constructor({
    hosts = RADIO_BROWSER_HOSTS,
    request = requestBuffer,
    probe = probeStream,
    log = () => {},
  } = {}) {
    this.hosts = hosts;
    this.request = request;
    this.probe = probe;
    this.log = log;
    this.cache = new Map();
    this.lastRequestAt = 0;
    this.minimumInterval = RADIO_MIN_INTERVAL;
    this.cacheTTL = RADIO_CACHE_TTL;
    this.chain = Promise.resolve();
  }

  async throttle() {
    const run = this.chain.then(async () => {
      const now = Date.now();
      const wait = Math.max(0, this.lastRequestAt + this.minimumInterval - now);
      if (wait > 0) await sleep(wait);
      this.lastRequestAt = Date.now();
    });
    this.chain = run.catch(() => {});
    return run;
  }

  buildUrl(host, pathName, items = []) {
    const url = new URL(pathName, host);
    for (const [key, value] of items) {
      if (value !== undefined && value !== null && value !== '') {
        url.searchParams.set(key, String(value));
      }
    }
    return url.toString();
  }

  async load(pathName, items, parse, { allowHttp = false } = {}) {
    const key = this.buildUrl(this.hosts[0], pathName, items);
    const cached = this.cache.get(key);
    if (cached && cached.expiry > Date.now()) {
      parse(cached.data);
      return cached.data;
    }
    await this.throttle();
    let lastError = null;
    for (let index = 0; index < this.hosts.length; index += 1) {
      const url = this.buildUrl(this.hosts[index], pathName, items);
      try {
        const result = await this.request(url, {
          timeout: 20_000,
          maxBytes: 12 * 1024 * 1024,
          headers: { Accept: 'application/json' },
          allowHttp,
        });
        if (result.status >= 200 && result.status < 300) {
          if (result.finalUrl !== url && String(result.finalUrl).startsWith('http:')) {
            throw new HttpError('insecure', 'The radio directory redirected to an insecure address.');
          }
          parse(result.data);
          this.cache.set(key, { expiry: Date.now() + this.cacheTTL, data: result.data });
          if (this.cache.size > 64) {
            const oldest = [...this.cache.entries()].sort((a, b) => a[1].expiry - b[1].expiry)[0];
            if (oldest) this.cache.delete(oldest[0]);
          }
          return result.data;
        }
        if (result.status === 429 || result.status >= 500) {
          lastError = new HttpError('server', 'The radio server is not responding right now.',
            `HTTP ${result.status}`);
          continue;
        }
        throw new HttpError('client', 'The radio directory rejected the request.', `HTTP ${result.status}`);
      } catch (error) {
        lastError = error instanceof HttpError ? error : mapError(error);
        if (lastError.kind === 'insecure') break;
        this.log(`radio directory host failed: ${this.hosts[index]} ${lastError.message}`);
      }
    }
    throw lastError || new HttpError('unavailable', 'The radio directory is unreachable.');
  }

  searchItems(query, requireHTTPS) {
    const items = [
      ['hidebroken', 'true'],
      ['order', query.sort === 'name' ? 'name' : (query.sort === 'bitrate' ? 'bitrate' : 'clickcount')],
      ['reverse', query.sort === 'name' ? 'false' : 'true'],
      ['offset', String(Math.max(0, query.page || 0) * Math.min(200, Math.max(1, query.pageSize || 50)))],
      ['limit', String(Math.min(200, Math.max(1, query.pageSize || 50)))],
    ];
    if (requireHTTPS) items.push(['is_https', 'true']);
    const text = String(query.text || '').trim();
    if (text) items.push(['name', text]);
    if (query.countryCode) items.push(['countrycode', query.countryCode]);
    if (query.tag) items.push(['tag', query.tag]);
    if (query.language) items.push(['language', query.language]);
    return items;
  }

  async search(query = {}) {
    const safe = {
      text: query.text || '',
      countryCode: query.countryCode || '',
      tag: query.tag || '',
      language: query.language || '',
      page: Math.max(0, Number(query.page) || 0),
      pageSize: Math.min(200, Math.max(1, Number(query.pageSize) || 50)),
      sort: query.sort || 'popularity',
    };
    const data = await this.load('/json/stations/search', this.searchItems(safe, true), (raw) => {
      const parsed = stationsFromData(raw, true);
      if (!parsed) throw new HttpError('parse', 'The radio directory response could not be read.');
      return parsed;
    });
    const stations = stationsFromData(data, true) || [];
    if (stations.length === 0 && safe.page === 0 && safe.text.trim().length >= 2) {
      return this.searchSecureHTTPPromotions(safe);
    }
    return stations;
  }

  async searchSecureHTTPPromotions(query) {
    const data = await this.load('/json/stations/search', this.searchItems(query, false), (raw) => {
      const parsed = stationsFromData(raw, false);
      if (!parsed) throw new HttpError('parse', 'The radio directory response could not be read.');
      return parsed;
    });
    const all = stationsFromData(data, false) || [];
    const seen = new Set();
    const candidates = [];
    for (const station of all) {
      if (station.isPlayable) continue;
      const secure = promotedSecureURL(station.url);
      if (!secure || seen.has(station.id)) continue;
      seen.add(station.id);
      candidates.push({ ...station, url: secure });
      if (candidates.length >= 12) break;
    }
    if (!candidates.length) return [];
    const results = new Array(candidates.length).fill(false);
    let next = 0;
    const worker = async () => {
      while (true) {
        const index = next;
        next += 1;
        if (index >= candidates.length) return;
        const probe = await this.probe(candidates[index].url, { timeout: 3000 });
        results[index] = Boolean(probe.ok);
      }
    };
    await Promise.all([worker(), worker(), worker()]);
    return candidates.filter((_, index) => results[index]);
  }

  async artworkAlternates(name, countryCode, limit = 20) {
    const items = this.searchItems({
      text: name,
      countryCode,
      page: 0,
      pageSize: limit,
      sort: 'popularity',
    }, false);
    const data = await this.load('/json/stations/search', items, (raw) => {
      const parsed = stationsFromData(raw, false);
      if (!parsed) throw new HttpError('parse', 'The radio directory response could not be read.');
      return parsed;
    });
    return stationsFromData(data, false) || [];
  }

  async popular(limit = 60) {
    const safe = Math.min(200, Math.max(1, limit));
    const data = await this.load(`/json/stations/topclick/${safe}`, [], (raw) => {
      const parsed = stationsFromData(raw, true);
      if (!parsed) throw new HttpError('parse', 'The radio directory response could not be read.');
      return parsed;
    });
    return stationsFromData(data, true) || [];
  }

  async countries(limit = 250) {
    const items = [['hidebroken', 'true'], ['limit', String(Math.min(500, Math.max(1, limit)))]];
    const data = await this.load('/json/countries', items, (raw) => {
      const parsed = facetsFromData(raw);
      if (!parsed) throw new HttpError('parse', 'The radio directory response could not be read.');
      return parsed;
    });
    return facetsFromData(data) || [];
  }

  async genres(limit = 250) {
    const items = [
      ['hidebroken', 'true'],
      ['order', 'stationcount'],
      ['reverse', 'true'],
      ['limit', String(Math.min(500, Math.max(1, limit)))],
    ];
    const data = await this.load('/json/tags', items, (raw) => {
      const parsed = facetsFromData(raw);
      if (!parsed) throw new HttpError('parse', 'The radio directory response could not be read.');
      return parsed;
    });
    return facetsFromData(data) || [];
  }

  sortLocal(stations, sort) {
    return sortStations(stations, sort);
  }
}

module.exports = { RadioBrowserClient };
