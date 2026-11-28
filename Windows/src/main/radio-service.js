'use strict';

const { RadioStore } = require('./radio-store');
const { RadioBrowserClient } = require('./radio-client');
const { RadioLogoResolver } = require('./radio-logo');
const { probeStream } = require('./http');
const { secureURL } = require('../shared/radio-core');

class RadioService {
  constructor({ paths, settings, mediaServer, notify = () => {}, log = () => {} }) {
    this.paths = paths;
    this.settings = settings;
    this.mediaServer = mediaServer;
    this.notify = notify;
    this.log = log;
    this.store = new RadioStore({ paths, log });
    this.client = new RadioBrowserClient({ log });
    this.resolver = new RadioLogoResolver({
      directory: paths.radioArtwork,
      browserClient: this.client,
      log,
    });
    this.currentToken = null;
    this.metadataHandler = null;
    this.endHandler = null;
    mediaServer?.setRadioCallbacks({
      onMetadata: (token, raw) => {
        if (token === this.currentToken) {
          this.notify('radio:metadata', { token, raw });
        }
      },
      onEnd: (token, reason) => {
        if (token === this.currentToken) {
          this.currentToken = null;
          this.notify('radio:ended', { token, reason });
        }
      },
    });
  }

  state() {
    return {
      ...this.store.all(),
      volume: this.settings.get('Fader.radio.volume', 0.9),
      liveMetadata: this.settings.get('Fader.radio.liveMetadata', true),
    };
  }

  changed() {
    this.notify('radio:changed', this.state());
  }

  toggleFavorite(station) {
    const nowFavorite = this.store.toggleFavorite(station);
    this.changed();
    return { favorite: nowFavorite, state: this.state() };
  }

  addCustom(payload) {
    const result = this.store.addCustom(payload);
    if (result.ok) this.changed();
    return { ...result, state: this.state() };
  }

  updateCustom(id, payload) {
    const result = this.store.updateCustom(id, payload);
    if (result.ok) this.changed();
    return { ...result, state: this.state() };
  }

  removeCustom(id) {
    const result = this.store.removeCustom(id);
    if (result.ok) {
      const last = this.settings.get('Fader.radio.lastStation', null);
      if (last && last.id === id) {
        this.settings.set('Fader.radio.lastRoute', '');
        this.settings.set('Fader.radio.lastStation', null);
      }
      this.changed();
    }
    return { ...result, state: this.state() };
  }

  recordRecent(station) {
    this.store.recordRecent(station);
    this.changed();
    return this.state();
  }

  removeRecent(ids) {
    this.store.removeRecent(ids);
    this.changed();
    return this.state();
  }

  clearRecent() {
    this.store.clearRecent();
    this.changed();
    return this.state();
  }

  clearFavorites() {
    this.store.clearFavorites();
    this.changed();
    return this.state();
  }

  saveSession(list) {
    this.store.saveSession(list);
  }

  clearSession() {
    this.store.clearSession();
  }

  setVolume(volume) {
    const value = Math.min(1, Math.max(0, Number(volume) || 0));
    this.settings.set('Fader.radio.volume', value);
  }

  async prepare(url) {
    this.stopStream();
    const secure = secureURL(url);
    if (!secure) {
      const error = new Error('Insecure stream blocked.');
      error.kind = 'insecure';
      throw error;
    }
    const prepared = await this.mediaServer.prepareRadio(secure);
    if (prepared.kind === 'progressive') this.currentToken = prepared.token;
    return prepared;
  }

  stopStream(token = null) {
    if (this.currentToken) {
      this.mediaServer.stopRadio(this.currentToken);
      this.currentToken = null;
    }
    if (token && token !== this.currentToken) this.mediaServer.stopRadio(token);
  }

  stopAll() {
    this.mediaServer.stopAllRadio();
    this.currentToken = null;
  }

  async testStream(url) {
    return probeStream(url, { timeout: 3000 });
  }

  async logo(station) {
    try {
      return await this.resolver.logo(station);
    } catch (error) {
      this.log(`logo resolution failed for ${station?.name}: ${error.message}`);
      return null;
    }
  }

  async search(query) {
    return this.client.search(query);
  }

  async popular(limit) {
    return this.client.popular(limit);
  }

  async countries(limit) {
    return this.client.countries(limit);
  }

  async genres(limit) {
    return this.client.genres(limit);
  }
}

module.exports = { RadioService };
