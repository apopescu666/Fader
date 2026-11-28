'use strict';

const fs = require('node:fs');
const path = require('node:path');
const { atomicWriteJson, readJson, sha256 } = require('./util');
const { manualStation, secureURL, splitTags, decorateStation } = require('../shared/radio-core');

/**
 * Radio persistence, isolated in <data>/Radio. Favorites, custom stations,
 * recently played and the last active list are plain JSON with atomic writes.
 */
class RadioStore {
  constructor({ paths, log = () => {} }) {
    this.paths = paths;
    this.log = log;
    this.favorites = [];
    this.custom = [];
    this.recent = [];
    this.session = null;
    this.maximumRecent = 50;
    this.load();
  }

  load() {
    this.favorites = this.readList(this.paths.radioFavorites);
    this.custom = this.readList(this.paths.radioCustom);
    this.recent = this.readList(this.paths.radioRecent);
    const session = readJson(this.paths.radioSession, null);
    this.session = session && Array.isArray(session.stations) && session.stations.length
      ? this.clampList(session) : null;
  }

  readList(file) {
    const value = readJson(file, null);
    if (!Array.isArray(value)) return [];
    return value.filter((station) => station && typeof station.id === 'string'
      && typeof station.name === 'string' && typeof station.url === 'string')
      .map((station) => decorateStation(station));
  }

  clampList(list) {
    const stations = Array.isArray(list.stations) ? list.stations : [];
    if (!stations.length) return null;
    return {
      title: String(list.title || 'Radio'),
      origin: String(list.origin || 'other'),
      stations: stations.map((station) => decorateStation(station)),
      index: Math.min(Math.max(0, Number(list.index) || 0), stations.length - 1),
    };
  }

  write(value, file) {
    try {
      atomicWriteJson(file, value);
    } catch (error) {
      this.log(`radio save failed ${path.basename(file)}: ${error.message}`);
    }
  }

  all() {
    return {
      favorites: [...this.favorites],
      custom: [...this.custom],
      recent: [...this.recent],
      session: this.session ? { ...this.session, stations: [...this.session.stations] } : null,
    };
  }

  isFavorite(id) {
    return this.favorites.some((station) => station.id === id);
  }

  toggleFavorite(station) {
    const index = this.favorites.findIndex((item) => item.id === station.id);
    if (index >= 0) {
      this.favorites.splice(index, 1);
      this.write(this.favorites, this.paths.radioFavorites);
      return false;
    }
    this.favorites.push(station);
    this.write(this.favorites, this.paths.radioFavorites);
    return true;
  }

  removeFavorite(id) {
    const next = this.favorites.filter((station) => station.id !== id);
    if (next.length === this.favorites.length) return;
    this.favorites = next;
    this.write(this.favorites, this.paths.radioFavorites);
  }

  replaceFavorite(station) {
    const index = this.favorites.findIndex((item) => item.id === station.id);
    if (index < 0) return;
    this.favorites[index] = station;
    this.write(this.favorites, this.paths.radioFavorites);
  }

  addCustom({ name, url, faviconURL = null, country = '', genre = '', description = '' }) {
    const trimmedName = String(name || '').trim();
    if (!trimmedName) return { ok: false, error: 'Enter a station name.' };
    const station = manualStation({
      name: trimmedName,
      url,
      faviconURL,
      countryName: country,
      tags: splitTags(genre),
      description,
    });
    if (!station) return { ok: false, error: 'Enter a valid HTTPS stream URL.' };
    if (this.custom.some((item) => item.url.toLowerCase() === station.url.toLowerCase())) {
      return { ok: false, error: 'A station with this stream URL already exists.' };
    }
    let unique = station;
    let suffix = 2;
    while (this.custom.some((item) => item.id === unique.id)) {
      unique = { ...station, id: `${station.id}#${suffix}` };
      suffix += 1;
    }
    this.custom.push(unique);
    this.write(this.custom, this.paths.radioCustom);
    return { ok: true, station: unique };
  }

  updateCustom(id, { name, url, faviconURL = null, country = '', genre = '', description = '' }) {
    const index = this.custom.findIndex((item) => item.id === id);
    if (index < 0) return { ok: false, error: 'The station is no longer in this list.' };
    const trimmedName = String(name || '').trim();
    if (!trimmedName) return { ok: false, error: 'Enter a station name.' };
    const edited = manualStation({
      name: trimmedName,
      url,
      faviconURL,
      countryName: country,
      tags: splitTags(genre),
      description,
    });
    if (!edited) return { ok: false, error: 'Enter a valid HTTPS stream URL.' };
    if (this.custom.some((item) => item.id !== id && item.url.toLowerCase() === edited.url.toLowerCase())) {
      return { ok: false, error: 'A station with this stream URL already exists.' };
    }
    const updated = { ...edited, id: this.custom[index].id };
    this.custom[index] = updated;
    this.write(this.custom, this.paths.radioCustom);
    this.replaceFavorite(updated);
    this.replaceRecent(updated);
    if (this.session) {
      const stationIndex = this.session.stations.findIndex((station) => station.id === id);
      if (stationIndex >= 0) this.session.stations[stationIndex] = updated;
    }
    return { ok: true, station: updated };
  }

  removeCustom(id) {
    const previous = this.custom.length;
    this.custom = this.custom.filter((station) => station.id !== id);
    if (this.custom.length === previous) return { ok: false };
    this.write(this.custom, this.paths.radioCustom);
    const sessionRemoved = this.removeFromSession(id);
    return { ok: true, sessionRemoved };
  }

  removeFromSession(id) {
    if (!this.session) return false;
    const stations = this.session.stations.filter((station) => station.id !== id);
    if (stations.length === this.session.stations.length) return false;
    if (!stations.length) {
      this.clearSession();
      return true;
    }
    this.session.stations = stations;
    this.session.index = Math.min(this.session.index, stations.length - 1);
    this.write(this.session, this.paths.radioSession);
    return true;
  }

  recordRecent(station) {
    const updated = this.recent.filter((item) => item.id !== station.id);
    updated.unshift(station);
    this.recent = updated.slice(0, this.maximumRecent);
    this.write(this.recent, this.paths.radioRecent);
  }

  replaceRecent(station) {
    const index = this.recent.findIndex((item) => item.id === station.id);
    if (index < 0) return;
    this.recent[index] = station;
    this.write(this.recent, this.paths.radioRecent);
  }

  removeRecent(ids) {
    const remove = new Set(ids);
    const next = this.recent.filter((station) => !remove.has(station.id));
    if (next.length === this.recent.length) return;
    this.recent = next;
    this.write(this.recent, this.paths.radioRecent);
  }

  clearRecent() {
    this.recent = [];
    this.write(this.recent, this.paths.radioRecent);
  }

  clearFavorites() {
    this.favorites = [];
    this.write(this.favorites, this.paths.radioFavorites);
  }

  loadSession() {
    return this.session ? this.clampList(this.session) : null;
  }

  saveSession(list) {
    const clamped = this.clampList(list);
    if (!clamped) return;
    this.session = clamped;
    this.write(clamped, this.paths.radioSession);
  }

  clearSession() {
    this.session = null;
    try { fs.rmSync(this.paths.radioSession, { force: true }); } catch { /* ignore */ }
  }
}

module.exports = { RadioStore };
