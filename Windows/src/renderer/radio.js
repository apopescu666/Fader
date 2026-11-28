'use strict';

import Hls from 'hls.js';
import {
  isPlayable, parseIcyTitle, interpretMetadata, isHLSStream,
} from '../shared/radio-core.js';
import { parseID3Fields } from '../shared/id3.js';

const FAILURE_MESSAGES = {
  offline: 'No internet connection.',
  timeout: 'The station timed out.',
  server: 'The station server is unavailable.',
  client: 'The station refused the stream request.',
  parse: 'The stream could not be read.',
  insecure: 'Insecure stream blocked.',
  unavailable: 'Station unavailable.',
  unsupported: "This station's audio format is not supported.",
  tooLarge: 'Image too large.',
  canceled: 'Stopped.',
};

const FATAL = new Set(['insecure', 'parse', 'unsupported', 'client', 'tooLarge', 'canceled']);

export class RadioController {
  constructor({
    api, mediaBase, settings, onChange = () => {}, onStarted = () => {},
    onUnavailable = () => {}, onStateChange = () => {},
  }) {
    this.api = api;
    this.mediaBase = mediaBase;
    this.settings = settings;
    this.onChange = onChange;
    this.onStarted = onStarted;
    this.onUnavailable = onUnavailable;
    this.onStateChange = onStateChange;

    this.audio = new Audio();
    this.audio.preload = 'none';
    this.audio.crossOrigin = 'anonymous';
    this.audio.volume = Number.isFinite(settings['Fader.radio.volume']) ? settings['Fader.radio.volume'] : 0.9;

    this.station = null;
    this.activeList = null;
    this.favorites = [];
    this.custom = [];
    this.recent = [];
    this.volume = this.audio.volume;
    this.liveMetadata = settings['Fader.radio.liveMetadata'] !== false;
    this.status = 'idle';
    this.error = null;
    this.artist = null;
    this.title = null;
    this.streamTitle = null;
    this.attemptsUsed = 0;
    this.retried = 0;
    this.recordedStationId = null;
    this.startedStationId = null;
    this.reportedUnavailable = false;
    this.token = null;
    this.generation = 0;
    this.hls = null;
    this.connectTimer = null;
    this.retryTimer = null;
    this.stableTimer = null;
    this.mediaRecoveryTried = false;
    this.intentionalPause = false;
    this.stoppedByUser = false;
    this.lastFailure = null;
    this.logoCache = new Map();
    this.logoPending = new Map();

    this.audio.addEventListener('playing', () => this.handlePlaying());
    this.audio.addEventListener('waiting', () => this.handleBuffering());
    this.audio.addEventListener('stalled', () => this.handleBuffering());
    this.audio.addEventListener('pause', () => this.handlePauseEvent());
    this.audio.addEventListener('error', () => this.handleElementError());
    this.audio.addEventListener('ended', () => this.handleStreamEnded('The stream ended.'));
  }

  get state() {
    return {
      station: this.station,
      activeList: this.activeList,
      favorites: this.favorites,
      custom: this.custom,
      recent: this.recent,
      volume: this.volume,
      liveMetadata: this.liveMetadata,
      status: this.status,
      error: this.error,
      artist: this.artist,
      title: this.title,
      streamTitle: this.streamTitle,
      attemptsUsed: this.attemptsUsed,
    };
  }

  get isActive() {
    return this.status !== 'idle' && Boolean(this.station);
  }

  get isPlaying() {
    return this.status === 'playing';
  }

  get canGoNext() {
    return Boolean(this.activeList) && this.status !== 'idle'
      && this.activeList.index < this.activeList.stations.length - 1;
  }

  get canGoPrevious() {
    return Boolean(this.activeList) && this.status !== 'idle' && this.activeList.index > 0;
  }

  get displayTitle() {
    return this.title || this.station?.name || 'Radio';
  }

  get displayArtist() {
    return this.artist || this.streamTitle || this.station?.subtitle || '';
  }

  get statusText() {
    switch (this.status) {
      case 'connecting': return 'Connecting…';
      case 'buffering': return 'Buffering…';
      case 'playing': return 'Live';
      case 'paused': return 'Paused';
      case 'reconnecting': return 'Reconnecting…';
      case 'error': return 'Unavailable';
      default: return 'Ready';
    }
  }

  detailLine() {
    if (this.status === 'error' && this.error) return this.error;
    if (this.status === 'reconnecting') return 'Reconnecting…';
    if (this.artist && this.title) return `${this.artist} — ${this.title}`;
    if (this.title) return this.title;
    return this.statusText + (this.station?.subtitle ? ` · ${this.station.subtitle}` : '');
  }

  async init() {
    try {
      const state = await this.api.state();
      if (state && !state.__error) {
        this.favorites = state.favorites || [];
        this.custom = state.custom || [];
        this.recent = state.recent || [];
        this.volume = Number.isFinite(state.volume) ? state.volume : this.volume;
        this.audio.volume = this.volume;
        this.liveMetadata = state.liveMetadata !== false;
        const session = state.session;
        if (session?.stations?.length) {
          this.activeList = session;
          this.station = session.stations[Math.min(Math.max(0, session.index || 0), session.stations.length - 1)]
            || session.stations[0];
          this.status = 'idle';
        }
      }
    } catch {
      // Radio data is optional at startup.
    }
    this.emit();
  }

  applyState(state) {
    if (!state) return;
    if (Array.isArray(state.favorites)) this.favorites = state.favorites;
    if (Array.isArray(state.custom)) this.custom = state.custom;
    if (Array.isArray(state.recent)) this.recent = state.recent;
    if (state.session?.stations?.length) {
      this.activeList = state.session;
      if (!this.station) {
        this.station = state.session.stations[Math.min(Math.max(0, state.session.index || 0), state.session.stations.length - 1)]
          || state.session.stations[0];
      }
    }
    if (Number.isFinite(state.volume)) {
      this.volume = state.volume;
      this.audio.volume = state.volume;
    }
    this.emit();
  }

  emit() {
    this.onChange(this.state);
    this.onStateChange(this);
  }

  isFavorite(station) {
    return this.favorites.some((item) => item.id === station.id);
  }

  async toggleFavorite(station) {
    const result = await this.api.toggleFavorite(station);
    if (result && !result.__error) {
      this.applyState(result.state);
    }
    return result;
  }

  async clearRecent() {
    const result = await this.api.clearRecent();
    if (result && !result.__error) this.applyState(result.state);
    return result;
  }

  async clearFavorites() {
    const result = await this.api.clearFavorites();
    if (result && !result.__error) this.applyState(result.state);
    return result;
  }

  async refreshState() {
    const state = await this.api.state();
    if (state && !state.__error) this.applyState(state);
  }

  async addCustom(payload) {
    const result = await this.api.addCustom(payload);
    if (result && !result.__error && result.ok) this.applyState(result.state);
    return result;
  }

  async updateCustom(id, payload) {
    const result = await this.api.updateCustom(id, payload);
    if (result && !result.__error && result.ok) {
      this.applyState(result.state);
      if (this.station?.id === id) {
        this.station = result.station;
        if (this.activeList) {
          const index = this.activeList.stations.findIndex((item) => item.id === id);
          if (index >= 0) this.activeList.stations[index] = result.station;
        }
      }
    }
    return result;
  }

  async removeCustom(id) {
    const result = await this.api.removeCustom(id);
    if (result && !result.__error && result.ok) {
      this.applyState(result.state);
      const wasCurrent = this.station?.id === id;
      if (wasCurrent) {
        await this.api.clearSession();
        this.close();
      } else if (this.activeList) {
        const index = this.activeList.stations.findIndex((item) => item.id === id);
        if (index >= 0) {
          this.activeList.stations.splice(index, 1);
          this.activeList.index = Math.max(0, Math.min(this.activeList.index, this.activeList.stations.length - 1));
          if (!this.activeList.stations.length) this.activeList = null;
          else await this.api.saveSession(this.activeList);
        }
      }
    }
    return result;
  }

  async recordRecentIfNeeded() {
    if (!this.station || this.status !== 'playing') return;
    if (this.station.id !== this.startedStationId) return;
    if (this.recordedStationId === this.station.id) return;
    this.recordedStationId = this.station.id;
    const state = await this.api.recordRecent(this.station);
    if (state && !state.__error) this.applyState(state);
  }

  select(station) {
    if (this.isActive) return;
    this.station = station;
    if (!this.activeList || !this.activeList.stations.some((item) => item.id === station.id)) {
      this.activeList = { title: station.name, origin: 'other', stations: [station], index: 0 };
    }
    this.emit();
  }

  async play(station, { origin = 'other', title = null, list = null, listIndex = null } = {}) {
    if (!isPlayable(station)) {
      await this.fail({ kind: 'insecure', message: 'Insecure stream blocked.' });
      return;
    }
    this.onStarted();
    this.stopPlayback({ keepStation: true, silent: true });
    this.stoppedByUser = false;
    this.retried = 0;
    this.reportedUnavailable = false;
    this.attemptsUsed = 0;
    this.recordedStationId = null;
    this.startedStationId = station.id;
    this.station = station;
    this.error = null;
    this.artist = null;
    this.title = null;
    this.streamTitle = null;
    this.mediaRecoveryTried = false;

    if (Array.isArray(list) && list.length) {
      this.activeList = {
        title: title || station.name,
        origin,
        stations: [...list],
        index: Number.isInteger(listIndex) ? listIndex : Math.max(0, list.findIndex((item) => item.id === station.id)),
      };
    } else if (this.activeList?.stations?.some((item) => item.id === station.id)) {
      this.activeList.index = this.activeList.stations.findIndex((item) => item.id === station.id);
    } else {
      this.activeList = { title: title || station.name, origin, stations: [station], index: 0 };
    }
    if (this.activeList) await this.api.saveSession(this.activeList);
    this.status = 'connecting';
    this.emit();
    await this.startStream();
  }

  async playList(stations, index, title, origin) {
    if (!stations.length) return;
    const safe = Math.max(0, Math.min(index, stations.length - 1));
    this.activeList = { title, origin, stations: [...stations], index: safe };
    await this.play(stations[safe], { origin, title });
  }

  async startStream() {
    const station = this.station;
    if (!station) return;
    const generation = ++this.generation;
    this.teardownPlayback();
    this.status = 'connecting';
    this.error = null;
    this.emit();
    this.scheduleConnectTimeout(generation);
    let prepared;
    try {
      prepared = await this.api.prepare(station.url);
    } catch (error) {
      if (generation === this.generation) await this.fail({ kind: 'unavailable', message: error?.message });
      return;
    }
    if (generation !== this.generation) return;
    if (!prepared || prepared.__error) {
      await this.fail({
        kind: prepared?.kind || 'unavailable',
        message: prepared?.message || FAILURE_MESSAGES.unavailable,
      });
      return;
    }
    if (prepared.kind === 'hls' || isHLSStream(station)) {
      this.streamKind = 'hls';
      this.token = null;
      this.setupHls(prepared.url || station.url, generation);
    } else {
      this.streamKind = 'progressive';
      this.token = prepared.token;
      this.audio.src = `${this.mediaBase}${prepared.url}`;
      this.audio.load();
      this.status = 'connecting';
      this.emit();
      try {
        await this.audio.play();
      } catch (error) {
        if (generation !== this.generation) return;
        if (error?.name === 'NotSupportedError') {
          await this.fail({ kind: 'unsupported', message: FAILURE_MESSAGES.unsupported });
        } else if (error?.name !== 'AbortError') {
          await this.fail({ kind: 'unavailable', message: error?.message || FAILURE_MESSAGES.unavailable });
        }
      }
    }
  }

  setupHls(url, generation) {
    this.teardownHls();
    if (!Hls.isSupported()) {
      this.fail({ kind: 'unsupported', message: FAILURE_MESSAGES.unsupported });
      return;
    }
    const hls = new Hls({
      enableWorker: true,
      lowLatencyMode: false,
      backBufferLength: 30,
      maxBufferLength: 20,
      manifestLoadingTimeOut: 15_000,
      levelLoadingTimeOut: 15_000,
    });
    this.hls = hls;
    hls.on(Hls.Events.MANIFEST_PARSED, () => {
      if (generation !== this.generation) return;
      this.audio.play().catch((error) => {
        if (error?.name === 'NotSupportedError') {
          this.fail({ kind: 'unsupported', message: FAILURE_MESSAGES.unsupported });
        } else if (error?.name !== 'AbortError') {
          this.fail({ kind: 'unavailable', message: error?.message || FAILURE_MESSAGES.unavailable });
        }
      });
    });
    hls.on(Hls.Events.ERROR, (_event, data) => {
      if (generation !== this.generation) return;
      if (!data?.fatal) return;
      if (data.type === Hls.ErrorTypes.MEDIA_ERROR && !this.mediaRecoveryTried) {
        this.mediaRecoveryTried = true;
        try { hls.recoverMediaError(); } catch { /* ignore */ }
        return;
      }
      const failure = data.type === Hls.ErrorTypes.NETWORK_ERROR ? 'unavailable'
        : (data.type === Hls.ErrorTypes.MEDIA_ERROR ? 'parse' : 'unavailable');
      this.fail({ kind: failure, message: data.details || FAILURE_MESSAGES[failure] });
    });
    const onMetadata = (_event, data) => {
      if (generation !== this.generation || !this.liveMetadata) return;
      const samples = data?.samples || [];
      for (const sample of samples) {
        const payload = sample?.data || sample?.payload;
        if (!payload) continue;
        try {
          const { fields } = parseID3Fields(payload);
          this.applyMetadataFields(fields);
        } catch {
          // A malformed ID3 frame must not stop audio.
        }
      }
    };
    hls.on(Hls.Events.FRAG_PARSING_METADATA, onMetadata);
    if (Hls.Events.FRAG_PARSING_USERDATA) hls.on(Hls.Events.FRAG_PARSING_USERDATA, onMetadata);
    hls.attachMedia(this.audio);
    hls.loadSource(`${this.mediaBase}/hls?u=${encodeURIComponent(url)}`);
  }

  teardownHls() {
    if (this.hls) {
      try { this.hls.destroy(); } catch { /* ignore */ }
      this.hls = null;
    }
  }

  teardownPlayback() {
    this.clearTimers();
    this.teardownHls();
    try {
      this.audio.pause();
      this.audio.removeAttribute('src');
      this.audio.load();
    } catch { /* ignore */ }
    if (this.token) {
      this.api.stopStream(this.token).catch(() => {});
      this.token = null;
    }
  }

  stopPlayback({ keepStation = true, silent = false } = {}) {
    this.generation += 1;
    this.teardownPlayback();
    this.stoppedByUser = true;
    this.intentionalPause = false;
    this.artist = null;
    this.title = null;
    this.streamTitle = null;
    this.error = null;
    this.status = 'idle';
    this.attemptsUsed = 0;
    this.retried = 0;
    if (!keepStation) {
      this.station = null;
      this.activeList = null;
    }
    if (!silent) this.emit();
  }

  stop() {
    this.stopPlayback({ keepStation: true });
    this.emit();
  }

  close() {
    this.stopPlayback({ keepStation: false });
    this.emit();
  }

  stopForMusic() {
    if (this.isActive || this.status === 'paused') this.stop();
  }

  async togglePlayPause() {
    switch (this.status) {
      case 'playing':
      case 'buffering':
      case 'connecting':
        this.intentionalPause = true;
        this.clearConnectTimeout();
        try { this.audio.pause(); } catch { /* ignore */ }
        if (this.hls) {
          try { this.hls.stopLoad(); } catch { /* ignore */ }
        }
        this.status = 'paused';
        this.emit();
        return;
      case 'paused':
        this.intentionalPause = false;
        this.status = 'connecting';
        this.scheduleConnectTimeout(this.generation);
        this.emit();
        if (this.audio.src) {
          if (this.hls) {
            try { this.hls.startLoad(); } catch { /* ignore */ }
          }
          const result = this.audio.play();
          if (result?.catch) {
            result.catch(() => this.startStream());
          }
        } else {
          await this.startStream();
        }
        return;
      case 'error':
      case 'idle':
      default:
        if (this.station) await this.play(this.station, {
          origin: this.activeList?.origin || 'other',
          title: this.activeList?.title || this.station.name,
        });
    }
  }

  async next() {
    if (!this.canGoNext) return;
    const list = this.activeList;
    await this.playList(list.stations, list.index + 1, list.title, list.origin);
  }

  async previous() {
    if (!this.canGoPrevious) return;
    const list = this.activeList;
    await this.playList(list.stations, list.index - 1, list.title, list.origin);
  }

  setVolume(value) {
    this.volume = Math.max(0, Math.min(1, Number(value) || 0));
    this.audio.volume = this.volume;
    this.settings['Fader.radio.volume'] = this.volume;
    this.api.setVolume(this.volume).catch(() => {});
  }

  setLiveMetadata(enabled) {
    this.liveMetadata = Boolean(enabled);
    this.settings['Fader.radio.liveMetadata'] = this.liveMetadata;
    this.emit();
  }

  handlePlaying() {
    if (this.intentionalPause || this.stoppedByUser) return;
    const was = this.status;
    this.status = 'playing';
    this.error = null;
    this.clearConnectTimeout();
    this.markStable();
    this.recordRecentIfNeeded();
    this.emit();
    if (was !== 'playing') this.onStarted();
  }

  handleBuffering() {
    if (this.stoppedByUser || this.intentionalPause || this.status === 'paused' || this.status === 'idle'
      || this.status === 'error' || this.status === 'reconnecting') return;
    if (this.status === 'playing' || this.status === 'connecting') {
      this.status = 'buffering';
      this.emit();
    }
  }

  handlePauseEvent() {
    if (this.intentionalPause || this.status === 'idle' || this.status === 'error'
      || this.status === 'reconnecting') return;
    if (this.status === 'playing' || this.status === 'buffering') {
      this.status = 'paused';
      this.emit();
    }
  }

  handleStreamEnded(message) {
    if (this.stoppedByUser || this.intentionalPause || this.status === 'idle') return;
    if (this.status === 'paused') {
      this.token = null;
      return;
    }
    this.fail({ kind: 'unavailable', message });
  }

  handleMainEnd(token, reason) {
    if (token && this.token && token !== this.token) return;
    this.handleStreamEnded(reason || 'The stream ended.');
  }

  handleElementError() {
    if (this.stoppedByUser || this.intentionalPause) return;
    const mediaError = this.audio.error;
    const code = mediaError?.code;
    if (code === 4) {
      this.fail({ kind: 'unsupported', message: FAILURE_MESSAGES.unsupported });
    } else if (code === 2) {
      this.fail({ kind: 'unavailable', message: 'The station network connection was lost.' });
    } else if (code === 3) {
      this.fail({ kind: 'parse', message: FAILURE_MESSAGES.parse });
    } else {
      this.fail({ kind: 'unavailable', message: FAILURE_MESSAGES.unavailable });
    }
  }

  scheduleConnectTimeout(generation = this.generation) {
    this.clearConnectTimeout();
    this.connectTimer = setTimeout(() => {
      if (generation !== this.generation) return;
      if (this.status === 'connecting' || this.status === 'buffering') {
        this.fail({ kind: 'timeout', message: FAILURE_MESSAGES.timeout });
      }
    }, 20_000);
  }

  clearConnectTimeout() {
    if (this.connectTimer) clearTimeout(this.connectTimer);
    this.connectTimer = null;
  }

  markStable() {
    if (this.stableTimer) clearTimeout(this.stableTimer);
    this.stableTimer = setTimeout(() => {
      if (this.status === 'playing') {
        this.attemptsUsed = 0;
        this.retried = 0;
      }
    }, 30_000);
  }

  clearTimers() {
    this.clearConnectTimeout();
    if (this.retryTimer) clearTimeout(this.retryTimer);
    if (this.stableTimer) clearTimeout(this.stableTimer);
    this.retryTimer = null;
    this.stableTimer = null;
  }

  async fail({ kind = 'unavailable', message = null } = {}) {
    if (this.stoppedByUser) return;
    this.clearTimers();
    this.teardownPlayback();
    const readable = message || FAILURE_MESSAGES[kind] || FAILURE_MESSAGES.unavailable;
    this.lastFailure = { kind, message: readable };
    this.error = readable;
    this.artist = null;
    this.title = null;
    this.streamTitle = null;
    const fatal = FATAL.has(kind);
    const canRetry = !fatal && this.station && this.retried < 3;
    if (canRetry) {
      this.retried += 1;
      this.attemptsUsed = this.retried;
      this.status = 'reconnecting';
      this.emit();
      const delay = Math.min(8, 2 ** (this.retried - 1)) * 1000;
      this.retryTimer = setTimeout(() => {
        if (this.stoppedByUser) return;
        this.status = 'connecting';
        this.error = null;
        this.emit();
        this.startStream();
      }, delay);
      return;
    }
    this.status = 'error';
    this.emit();
    if (!this.reportedUnavailable) {
      this.reportedUnavailable = true;
      this.onUnavailable(this.station, readable);
    }
  }

  applyMetadataFields(fields) {
    if (!fields) return;
    if (fields.streamTitle) {
      const parsed = parseIcyTitle(fields.streamTitle);
      if (parsed) this.setMetadata(parsed.artist, parsed.title, parsed.raw);
      return;
    }
    if (fields.title) {
      if (fields.artist && fields.artist !== fields.title) {
        this.setMetadata(fields.artist, fields.title, `${fields.artist} - ${fields.title}`);
      } else {
        const parsed = parseIcyTitle(fields.title);
        if (parsed) this.setMetadata(parsed.artist, parsed.title, parsed.raw);
      }
      return;
    }
    if (fields.artist && fields.artist !== this.artist) {
      this.artist = fields.artist;
      this.emit();
    }
  }

  applyIcyString(raw) {
    if (!this.liveMetadata) return;
    const parsed = parseIcyTitle(raw);
    if (!parsed) return;
    this.setMetadata(parsed.artist, parsed.title, parsed.raw);
  }

  setMetadata(artist, title, raw) {
    if (this.streamTitle === raw && this.artist === artist && this.title === title) return;
    this.streamTitle = raw;
    this.artist = artist || null;
    this.title = title || null;
    this.emit();
  }

  async getLogo(station) {
    const key = station.id;
    if (this.logoCache.has(key)) return this.logoCache.get(key);
    if (this.logoPending.has(key)) return this.logoPending.get(key);
    const promise = this.api.logo(station).then((result) => {
      const url = result && !result.__error && result ? `${this.mediaBase}${result}` : null;
      this.logoCache.set(key, url);
      this.logoPending.delete(key);
      return url;
    }).catch(() => {
      this.logoPending.delete(key);
      this.logoCache.set(key, null);
      return null;
    });
    this.logoPending.set(key, promise);
    return promise;
  }
}
