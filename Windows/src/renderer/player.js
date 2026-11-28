'use strict';

import { mediaUrl } from './utils.js';
import { reorder as sharedReorder } from '../shared/player-core.js';

const now = () => performance.now() / 1000;

/**
 * Playback engine ported from Fader's macOS Player: two media elements,
 * gain-based fades, a 30 ms clock, crossfade pre-roll, shuffle/repeat, seek,
 * queue/folder/Finder sources and a saved session. Apple's AVAudioPlayer
 * semantics map directly to Chromium's media pipeline here.
 */
export class Player {
  constructor({ mediaBase, settings, onChange = () => {}, onTick = () => {}, onPersist = () => {}, onSettings = () => {} }) {
    this.mediaBase = mediaBase;
    this.settings = settings;
    this.onChange = onChange;
    this.onTick = onTick;
    this.onPersist = onPersist;
    this.onSettings = onSettings;

    this.queue = [];
    this.folderTracks = [];
    this.isFolderPlayback = false;
    this.finderTracks = [];
    this.isFinderPlayback = false;
    this.finderResumeIndex = -1;
    this.finderResumePath = null;

    this.currentIndex = -1;
    this.isPlaying = false;
    this.isCrossfading = false;
    this.incoming = null;
    this.progress = 0;
    this.elapsed = 0;
    this.volume = Number.isFinite(settings['Fader.savedVolume']) ? settings['Fader.savedVolume'] : 1;
    this.lastVolume = this.volume > 0 ? this.volume : 1;
    this.isMuted = false;
    this.crossfade = Number.isFinite(settings['Fader.savedCrossfade']) ? settings['Fader.savedCrossfade'] : 3;
    this.shuffle = false;
    this.repeatMode = 'off';
    this.status = 'Ready. Add a folder or playlist to begin.';
    this.source = { kind: '', name: '', id: '' };
    this.restoring = false;
    this.preRoll = false;
    this.live = false;
    this.pauseStart = null;
    this.lastUiProgress = 0;
    this.lastPersistPosition = 0;
    this.lastPersistWall = 0;
    this.ramp = null;
    this.pausedAccum = [0, 0];
    this.startWall = [0, 0];
    this.slotIndices = [-1, -1];
    this.pendingLoad = null;
    this.lastError = null;

    this.audio = [new Audio(), new Audio()];
    this.audio.forEach((element) => {
      element.preload = 'auto';
      element.crossOrigin = 'anonymous';
      element.volume = 1;
      element.addEventListener('ended', () => this.handleEnded(element));
      element.addEventListener('error', () => this.handleAudioError(element));
      element.addEventListener('playing', () => {
        if (this.currentSlot?.audio === element) {
          if (!this.isPlaying) this.isPlaying = true;
          this.onChange('playing');
        }
      });
    });
    this.graph = null;
    this.ctx = null;
    this.active = 0;
    this.timer = setInterval(() => this.tick(), 30);
    this.applyVolumeToIdleSlots();
  }

  get playbackTracks() {
    if (this.isFinderPlayback) return this.finderTracks;
    return this.isFolderPlayback ? this.folderTracks : this.queue;
  }

  get currentTrack() {
    const tracks = this.playbackTracks;
    return this.currentIndex >= 0 && this.currentIndex < tracks.length ? tracks[this.currentIndex] : null;
  }

  get currentSlot() {
    return this.slots[this.active];
  }

  get slots() {
    return this.audio.map((element, index) => ({
      element,
      index,
      gain: this.gainNodes?.[index] || null,
    }));
  }

  get baseIndex() {
    const base = this.isFolderPlayback ? this.folderTracks : this.queue;
    if (!base.length) return -1;
    if (this.finderResumePath) {
      const found = base.findIndex((track) => track.path === this.finderResumePath);
      if (found >= 0) return found;
    }
    return Math.min(Math.max(0, this.finderResumeIndex), base.length - 1);
  }

  async ensureGraph() {
    if (this.graph) {
      if (this.ctx?.state === 'suspended') {
        try { await this.ctx.resume(); } catch { /* ignore */ }
      }
      return this.graph;
    }
    try {
      const AudioContextClass = window.AudioContext || window.webkitAudioContext;
      if (!AudioContextClass) return null;
      this.ctx = new AudioContextClass();
      this.gainNodes = [];
      this.sourceNodes = [];
      for (const element of this.audio) {
        const source = this.ctx.createMediaElementSource(element);
        const gain = this.ctx.createGain();
        gain.gain.value = 0;
        source.connect(gain).connect(this.ctx.destination);
        this.sourceNodes.push(source);
        this.gainNodes.push(gain);
      }
      this.graph = true;
      if (this.ctx.state === 'suspended') await this.ctx.resume();
      this.applyVolumeToIdleSlots();
    } catch {
      this.graph = false;
    }
    return this.graph;
  }

  setSlotGain(slotIndex, value) {
    const clamped = Math.max(0, Math.min(1, value));
    if (this.graph && this.gainNodes?.[slotIndex]) {
      const gain = this.gainNodes[slotIndex].gain;
      if (this.ctx) gain.setTargetAtTime(clamped, this.ctx.currentTime, 0.008);
      else gain.value = clamped;
    } else {
      this.audio[slotIndex].volume = clamped;
    }
  }

  applyVolumeToIdleSlots() {
    if (this.ramp) return;
    this.audio.forEach((_, index) => this.setSlotGain(index, this.volume));
  }

  setVolume(value, { persist = true, unmute = true } = {}) {
    const next = Math.max(0, Math.min(1, Number(value) || 0));
    this.volume = next;
    if (next > 0) {
      this.lastVolume = next;
      if (unmute) this.isMuted = false;
    }
    if (!this.isCrossfading && !this.ramp) {
      this.audio.forEach((_, index) => this.setSlotGain(index, next));
    }
    if (persist) {
      this.settings['Fader.savedVolume'] = next;
      this.onSettings({ 'Fader.savedVolume': next });
    }
    this.onChange('volume');
  }

  setVolumeWithoutMute(value) {
    this.volume = Math.max(0, Math.min(1, Number(value) || 0));
    if (!this.isCrossfading && !this.ramp) {
      this.audio.forEach((_, index) => this.setSlotGain(index, this.volume));
    }
    this.onChange('volume');
  }

  toggleMute() {
    if (this.isMuted) {
      this.setVolume(this.lastVolume || 0.8, { persist: false, unmute: true });
    } else {
      this.lastVolume = this.volume > 0 ? this.volume : this.lastVolume;
      this.setVolumeWithoutMute(0);
      this.isMuted = true;
    }
    this.onChange('volume');
  }

  setCrossfade(value) {
    this.crossfade = Math.max(0, Math.min(10, Number(value) || 0));
    this.settings['Fader.savedCrossfade'] = this.crossfade;
    this.onSettings({ 'Fader.savedCrossfade': this.crossfade });
    this.onChange('crossfade');
  }

  toggleShuffle() {
    this.shuffle = !this.shuffle;
    this.status = `Shuffle ${this.shuffle ? 'on' : 'off'}.`;
    this.onChange('shuffle');
    this.persist();
  }

  cycleRepeat() {
    const order = ['off', 'all', 'one'];
    this.repeatMode = order[(order.indexOf(this.repeatMode) + 1) % order.length];
    this.status = this.repeatMode === 'one' ? 'Repeat one' : (this.repeatMode === 'all' ? 'Repeat all' : 'Repeat off');
    this.onChange('repeat');
    this.persist();
  }

  setSourceInfo(kind, name, id = '') {
    this.source = { kind, name, id };
    this.onSettings({
      'Fader.playingSourceKind': kind,
      'Fader.playingSourceName': name,
      'Fader.playingSourceID': id,
    });
  }

  statusError(message) {
    this.status = message;
    this.lastError = message;
    this.onChange('status');
  }

  snapshot(includeArtwork = false) {
    const serialize = (track) => ({
      id: track.id,
      path: track.path,
      title: track.title,
      artist: track.artist,
      album: track.album,
      duration: track.duration,
      format: track.format,
      artwork: track.artwork || null,
    });
    return {
      queue: this.queue.map(serialize),
      folderTracks: this.folderTracks.map(serialize),
      isFolderPlayback: this.isFolderPlayback,
      currentIndex: this.isFinderPlayback ? this.finderResumeIndex : this.currentIndex,
      shuffle: this.shuffle,
      repeatMode: this.repeatMode,
    };
  }

  persist() {
    if (this.restoring) return;
    this.onPersist(this.snapshot());
  }

  persistPosition(force = false) {
    if (this.restoring) return;
    const current = now();
    if (!force && current - this.lastPersistWall < 2) return;
    this.lastPersistWall = current;
    const value = Math.max(0, this.elapsed);
    this.settings['Fader.lastPlaybackPosition'] = value;
    this.onSettings({ 'Fader.lastPlaybackPosition': value });
  }

  async restoreSession(session, savedPosition = 0) {
    if (!session) return false;
    const withIds = (tracks) => (Array.isArray(tracks) ? tracks : []).map((track) => ({
      ...track,
      id: track.id || (globalThis.crypto?.randomUUID ? crypto.randomUUID() : `track-${Math.random().toString(36).slice(2)}`),
    }));
    this.restoring = true;
    this.queue = withIds(session.queue);
    this.folderTracks = withIds(session.folderTracks);
    this.isFolderPlayback = Boolean(session.isFolderPlayback);
    this.shuffle = Boolean(session.shuffle);
    this.repeatMode = ['off', 'all', 'one'].includes(session.repeatMode) ? session.repeatMode : 'off';
    const tracks = this.isFolderPlayback ? this.folderTracks : this.queue;
    if (!tracks.length) {
      this.currentIndex = -1;
      this.restoring = false;
      this.onChange('restore');
      return false;
    }
    this.currentIndex = Math.min(Math.max(0, session.currentIndex), tracks.length - 1);
    const track = this.currentTrack;
    this.elapsed = track && track.duration > 0
      ? Math.min(Math.max(0, savedPosition), Math.max(0, track.duration - 0.1))
      : Math.max(0, savedPosition);
    this.progress = track && track.duration > 0 ? Math.min(this.elapsed / track.duration, 1) : 0;
    this.isPlaying = false;
    this.live = false;
    this.isCrossfading = false;
    this.incoming = null;
    this.status = 'Previous playback restored. Press Play to continue.';
    this.restoring = false;
    this.onChange('restore');
    this.persist();
    return true;
  }

  clearSessionState() {
    this.queue = [];
    this.folderTracks = [];
    this.currentIndex = -1;
    this.elapsed = 0;
    this.progress = 0;
    this.isPlaying = false;
    this.persist();
  }

  async playCurrent() {
    await this.ensureGraph();
    if (this.live) {
      this.resume();
      return;
    }
    if (!this.playbackTracks.length) return;
    const saved = this.elapsed;
    this.playIndex(this.currentIndex >= 0 ? this.currentIndex : 0);
    if (this.live && saved > 0) this.seek(saved);
  }

  play() {
    this.playCurrent();
  }

  async playIndex(index) {
    const tracks = this.playbackTracks;
    if (index < 0 || index >= tracks.length) return;
    await this.ensureGraph();
    this.stopSlots();
    this.active = 0;
    const track = tracks[index];
    const element = this.audio[0];
    this.currentIndex = index;
    this.slotIndices = [index, -1];
    this.startWall[0] = now();
    this.pausedAccum[0] = 0;
    this.pauseStart = null;
    this.elapsed = 0;
    this.progress = 0;
    this.preRoll = false;
    this.isCrossfading = false;
    this.incoming = null;
    this.ramp = null;
    this.lastError = null;
    this.setSlotGain(0, 0);
    this.setSlotGain(1, 0);
    element.src = mediaUrl(this.mediaBase, track.path);
    element.load();
    this.live = true;
    this.isPlaying = true;
    const playPromise = element.play();
    if (playPromise?.catch) {
      playPromise.catch((error) => {
        if (error?.name === 'AbortError') return;
        this.failTrack(track, error);
      });
    }
    this.startRamp({ frontTo: this.volume, backTo: null, over: 1 });
    this.status = `Now playing: ${track.title}`;
    this.onChange('track');
    this.onTick();
    this.persist();
  }

  failTrack(track, error) {
    this.live = false;
    this.isPlaying = false;
    this.isCrossfading = false;
    this.ramp = null;
    this.incoming = null;
    this.pauseStart = null;
    this.elapsed = 0;
    this.progress = 0;
    this.statusError(`Couldn't load ${track?.title || 'this track'}.`);
    this.onChange('error');
  }

  resume() {
    const current = now();
    if (this.pauseStart != null) {
      const delta = current - this.pauseStart;
      this.pausedAccum[this.active] += delta;
      if (this.isCrossfading) this.pausedAccum[1 - this.active] += delta;
      this.pauseStart = null;
    }
    this.currentSlot?.element.play().catch(() => {});
    if (this.isCrossfading) this.audio[1 - this.active].play().catch(() => {});
    this.isPlaying = true;
    this.status = 'Playing.';
    this.onChange('playing');
  }

  pause() {
    this.currentSlot?.element.pause();
    if (this.isCrossfading) this.audio[1 - this.active].pause();
    this.pauseStart = now();
    this.isPlaying = false;
    this.status = 'Paused.';
    this.persistPosition(true);
    this.onChange('paused');
  }

  togglePlay() {
    if (this.isPlaying) this.pause();
    else this.play();
  }

  stop() {
    this.stopSlots();
    this.live = false;
    this.isPlaying = false;
    this.isCrossfading = false;
    this.ramp = null;
    this.incoming = null;
    this.progress = 0;
    this.elapsed = 0;
    this.pauseStart = null;
    this.preRoll = false;
    this.status = 'Stopped.';
    this.onChange('stopped');
  }

  stopSlots() {
    for (const element of this.audio) {
      try { element.pause(); } catch { /* ignore */ }
      element.removeAttribute('src');
      try { element.load(); } catch { /* ignore */ }
    }
    this.ramp = null;
    this.pauseStart = null;
  }

  startRamp({ frontTo, backTo, over, done = null }) {
    const front = this.active;
    const back = 1 - this.active;
    this.ramp = {
      start: now(),
      duration: Math.max(0.02, over || 0.02),
      front,
      back,
      frontFrom: this.gainNodes?.[front]?.gain.value ?? 0,
      frontTo,
      backFrom: this.gainNodes?.[back]?.gain.value ?? 0,
      backTo,
      done,
      frontActive: frontTo != null,
      backActive: backTo != null,
    };
  }

  rampTick() {
    if (!this.ramp) return;
    const ramp = this.ramp;
    const t = Math.min(1, (now() - ramp.start) / ramp.duration);
    const lerp = (a, b) => a + (b - a) * t;
    if (ramp.frontActive) this.setSlotGain(ramp.front, lerp(ramp.frontFrom, ramp.frontTo));
    if (ramp.backActive) this.setSlotGain(ramp.back, lerp(ramp.backFrom, ramp.backTo));
    if (t >= 1) {
      if (ramp.frontActive) this.setSlotGain(ramp.front, ramp.frontTo);
      if (ramp.backActive) this.setSlotGain(ramp.back, ramp.backTo);
      this.ramp = null;
      ramp.done?.();
    }
  }

  elapsedNow() {
    const reference = this.pauseStart ?? now();
    return reference - this.startWall[this.active] - this.pausedAccum[this.active];
  }

  tick() {
    this.rampTick();
    if (!this.isPlaying || !this.currentTrack) return;
    const track = this.currentTrack;
    if (!(track.duration > 0)) return;
    const elapsed = Math.max(0, this.elapsedNow());
    this.elapsed = elapsed;
    this.progress = Math.min(elapsed / track.duration, 1);
    const current = now();
    if (current - this.lastUiProgress >= 0.095) {
      this.lastUiProgress = current;
      this.onTick();
      this.persistPosition();
    }
    if (!this.preRoll) {
      const remaining = track.duration - elapsed;
      if (this.crossfade > 0.05 && remaining <= this.crossfade && remaining > 0) {
        this.preRoll = true;
        const next = this.nextIndex(this.currentIndex);
        if (next != null) this.crossfadeTo(next);
        else this.fadeOutAndStop();
      } else if (this.crossfade <= 0.05 && elapsed >= track.duration) {
        this.preRoll = true;
        const next = this.nextIndex(this.currentIndex);
        if (next != null) this.crossfadeTo(next);
        else this.fadeOutAndStop();
      }
    }
  }

  nextIndex(from) {
    const count = this.playbackTracks.length;
    if (!count) return null;
    if (this.repeatMode === 'one') return from;
    if (this.isFinderPlayback && count === 1) return null;
    if (this.shuffle) {
      if (count <= 1) return from;
      let result = from;
      while (result === from) result = Math.floor(Math.random() * count);
      return result;
    }
    if (from + 1 < count) return from + 1;
    return this.repeatMode === 'all' ? 0 : null;
  }

  previousIndex(from) {
    const count = this.playbackTracks.length;
    if (!count) return 0;
    if (this.shuffle) return count > 1 ? Math.floor(Math.random() * count) : from;
    if (from - 1 >= 0) return from - 1;
    return this.repeatMode === 'all' ? count - 1 : 0;
  }

  next(manual = false) {
    if (!this.playbackTracks.length) return;
    const next = this.nextIndex(this.currentIndex);
    if (next != null) this.crossfadeTo(next, manual);
    else this.fadeOutAndStop();
  }

  previous() {
    if (!this.playbackTracks.length) return;
    if (this.elapsed > 3) {
      this.playIndex(this.currentIndex);
      return;
    }
    const target = this.previousIndex(this.currentIndex);
    if (this.live && this.isPlaying && target !== this.currentIndex) {
      this.crossfadeTo(target, true);
    } else {
      this.playIndex(target);
    }
  }

  async crossfadeTo(index, manual = false) {
    const tracks = this.playbackTracks;
    if (index < 0 || index >= tracks.length) return;
    await this.ensureGraph();
    const target = tracks[index];
    const outgoingSlot = this.active;
    const incomingSlot = 1 - this.active;
    const element = this.audio[incomingSlot];
    try { element.pause(); } catch { /* ignore */ }
    this.slotIndices[incomingSlot] = index;
    element.src = mediaUrl(this.mediaBase, target.path);
    element.load();
    this.setSlotGain(incomingSlot, 0);
    this.startWall[incomingSlot] = now();
    this.pausedAccum[incomingSlot] = 0;
    this.active = incomingSlot;
    this.isCrossfading = true;
    this.incoming = target;
    this.currentIndex = index;
    this.elapsed = 0;
    this.progress = 0;
    this.preRoll = false;
    this.pauseStart = null;
    this.live = true;
    this.isPlaying = true;
    const playPromise = element.play();
    if (playPromise?.catch) {
      playPromise.catch((error) => {
        if (error?.name === 'AbortError') return;
        this.failTrack(target, error);
      });
    }
    this.persist();
    if (this.crossfade <= 0.05) {
      this.setSlotGain(this.active, this.volume);
      this.audio[outgoingSlot].pause();
      this.audio[outgoingSlot].removeAttribute('src');
      this.slotIndices[outgoingSlot] = -1;
      this.isCrossfading = false;
      this.incoming = null;
      this.status = `Now playing: ${target.title}`;
    } else {
      this.startRamp({
        frontTo: this.volume,
        backTo: 0,
        over: this.crossfade,
        done: () => {
          this.audio[outgoingSlot].pause();
          this.audio[outgoingSlot].removeAttribute('src');
          this.slotIndices[outgoingSlot] = -1;
          this.isCrossfading = false;
          this.incoming = null;
          this.pauseStart = this.isPlaying ? null : now();
          this.status = `Now playing: ${target.title}`;
          this.onChange('crossfade-done');
        },
      });
      this.status = `Crossfading into ${target.title}…`;
    }
    this.onChange('track');
  }

  fadeOutAndStop() {
    const over = Math.max(this.crossfade, 1);
    this.startRamp({
      frontTo: 0,
      backTo: null,
      over,
      done: () => {
        this.stopSlots();
        this.live = false;
        this.isPlaying = false;
        this.isCrossfading = false;
        this.progress = 0;
        this.elapsed = 0;
        this.status = 'Finished.';
        this.onChange('finished');
      },
    });
  }

  handleEnded(element) {
    if (!this.isPlaying) return;
    const slotIndex = this.audio.indexOf(element);
    if (slotIndex !== this.active) return;
    if (this.preRoll) return;
    this.preRoll = true;
    const next = this.nextIndex(this.currentIndex);
    if (next != null) this.crossfadeTo(next, true);
    else this.fadeOutAndStop();
  }

  handleAudioError(element) {
    if (this.graph === null && !this.live) return;
    const slotIndex = this.audio.indexOf(element);
    if (slotIndex !== this.active) return;
    if (!this.isPlaying) return;
    const mediaError = element.error;
    const code = mediaError?.code;
    const track = this.currentTrack;
    if (code === 4) {
      this.failTrack(track, mediaError);
    } else if (code === 2) {
      this.statusError('Playback was interrupted.');
    } else {
      this.statusError(`Couldn't play ${track?.title || 'this track'}.`);
    }
  }

  seek(seconds) {
    const track = this.currentTrack;
    if (!track) return;
    const wasPlaying = this.isPlaying;
    const target = Math.max(0, Math.min(seconds, track.duration || seconds));
    if (wasPlaying) this.pause();
    const element = this.currentSlot?.element;
    if (element) {
      try {
        element.currentTime = target;
        const reference = this.pauseStart ?? now();
        this.startWall[this.active] = reference - target;
        this.pausedAccum[this.active] = 0;
        this.elapsed = target;
        this.progress = track.duration > 0 ? Math.min(target / track.duration, 1) : 0;
        this.preRoll = false;
      } catch {
        // ignore
      }
    }
    if (wasPlaying) this.play();
    this.onTick();
    this.persistPosition(true);
  }

  setQueue(queue, { index = -1 } = {}) {
    this.queue = queue;
    this.currentIndex = queue.length ? Math.min(Math.max(0, index), queue.length - 1) : -1;
    this.elapsed = 0;
    this.progress = 0;
    this.onChange('queue');
    this.persist();
  }

  replaceQueue(tracks) {
    this.leaveFinderPlayback(true);
    this.stop();
    this.queue = tracks;
    this.currentIndex = tracks.length ? 0 : -1;
    this.progress = 0;
    this.elapsed = 0;
    this.incoming = null;
    this.status = tracks.length ? `${tracks.length} tracks ready.` : 'Queue empty.';
    this.onChange('queue');
    this.persist();
  }

  replaceQueueFromLite(tracks) {
    if (!this.isFolderPlayback && !this.isFinderPlayback && this.currentTrack) {
      this.finderResumeIndex = this.currentIndex;
      this.finderResumePath = this.currentTrack.path;
      this.finderTracks = this.queue;
      this.isFinderPlayback = true;
    }
    const seen = new Set();
    this.queue = tracks.filter((track) => {
      if (seen.has(track.path)) return false;
      seen.add(track.path);
      return true;
    });
    this.status = `Current Queue replaced: ${this.queue.length} track(s).`;
    this.onChange('queue');
    this.persist();
  }

  append(tracks) {
    const known = new Set(this.queue.map((track) => track.path));
    const unique = tracks.filter((track) => {
      if (known.has(track.path)) return false;
      known.add(track.path);
      return true;
    });
    this.queue.push(...unique);
    this.status = `Added ${tracks.length} track(s). Queue: ${this.queue.length}.`;
    this.onChange('queue');
    this.persist();
    return unique.length;
  }

  insertExternalQueueTracks(tracks, slot) {
    const known = new Set(this.queue.map((track) => track.path));
    const unique = tracks.filter((track) => {
      if (known.has(track.path)) return false;
      known.add(track.path);
      return true;
    });
    if (!unique.length) return 0;
    const insertion = Math.max(0, Math.min(slot, this.queue.length));
    if (!this.isFolderPlayback && !this.isFinderPlayback) {
      if (this.currentIndex >= insertion) this.currentIndex += unique.length;
      for (let i = 0; i < 2; i += 1) {
        if (this.slotIndices[i] >= insertion) this.slotIndices[i] += unique.length;
      }
    }
    this.queue.splice(insertion, 0, ...unique);
    this.status = `Inserted ${unique.length} song(s). Queue: ${this.queue.length}.`;
    this.onChange('queue');
    this.persist();
    return unique.length;
  }

  removeIndexes(indexes) {
    if (!indexes.length) return;
    const remove = new Set(indexes);
    if (!this.isFinderPlayback && this.currentIndex >= 0 && remove.has(this.currentIndex)) {
      this.stop();
      this.currentIndex = -1;
    } else if (!this.isFinderPlayback && this.currentIndex >= 0) {
      const delta = indexes.filter((index) => index < this.currentIndex).length;
      this.currentIndex -= delta;
    }
    this.queue = this.queue.filter((_, index) => !remove.has(index));
    this.slotIndices = this.slotIndices.map((value) => {
      if (value < 0) return value;
      const removedBefore = indexes.filter((index) => index < value).length;
      const nextValue = value - removedBefore;
      return remove.has(value) ? -1 : nextValue;
    });
    if (this.isFinderPlayback) {
      this.finderResumeIndex = Math.min(this.finderResumeIndex, Math.max(0, this.queue.length - 1));
    }
    this.status = `Removed ${indexes.length}. Queue: ${this.queue.length}.`;
    this.onChange('queue');
    this.persist();
  }

  reorderQueue(sourceId, slot) {
    const ids = this.queue.map((track) => track.id);
    const reordered = sharedReorder(ids, sourceId, slot);
    if (!reordered || reordered.join('|') === ids.join('|')) return false;
    const byId = new Map(this.queue.map((track) => [track.id, track]));
    const activeId = this.currentTrack?.id;
    this.queue = reordered.map((id) => byId.get(id)).filter(Boolean);
    if (activeId) {
      const index = this.queue.findIndex((track) => track.id === activeId);
      if (index >= 0) this.currentIndex = index;
    }
    this.status = 'Current Queue order updated.';
    this.onChange('queue');
    this.persist();
    return true;
  }

  playFolder(tracks, startingAt = 0) {
    if (!tracks.length) return;
    this.leaveFinderPlayback(true);
    this.stop();
    this.folderTracks = tracks;
    this.isFolderPlayback = true;
    this.currentIndex = Math.max(0, Math.min(startingAt, tracks.length - 1));
    this.playIndex(this.currentIndex);
  }

  playQueueIndex(index) {
    if (!this.queue[index]) return;
    this.leaveFinderPlayback(true);
    this.stop();
    this.isFolderPlayback = false;
    this.folderTracks = [];
    this.currentIndex = index;
    this.playIndex(index);
    this.setSourceInfo('queue', 'Current Queue', '');
  }

  leaveFinderPlayback(restore = false) {
    if (!this.isFinderPlayback) return;
    this.stop();
    this.finderTracks = [];
    this.isFinderPlayback = false;
    if (restore) this.currentIndex = this.baseIndex;
  }

  openFinderTracks(tracks, { forceTemporary = true } = {}) {
    if (!tracks.length) return;
    const first = tracks[0];
    const active = this.playbackTracks;
    if (!forceTemporary && !this.isFinderPlayback) {
      const index = active.findIndex((track) => track.path === first.path);
      if (index >= 0) {
        this.stop();
        this.playQueueIndex(index);
        return;
      }
    }
    if (!this.isFinderPlayback) {
      this.persistPosition(true);
      this.finderResumeIndex = this.currentIndex;
      this.finderResumePath = this.currentTrack?.path || null;
    }
    this.stop();
    this.isFinderPlayback = true;
    this.finderTracks = tracks;
    this.currentIndex = 0;
    this.playIndex(0);
    this.source = { kind: 'finder', name: 'Opened from Finder', id: '' };
    this.onChange('finder');
  }

  attachLitePlaybackToQueue(pathValue) {
    if (this.currentTrack?.path !== pathValue) return false;
    const index = this.queue.findIndex((track) => track.path === pathValue);
    if (index < 0) return false;
    const outgoingPath = this.queue[this.slotIndices[1 - this.active]]?.path || null;
    this.isFolderPlayback = false;
    this.folderTracks = [];
    this.isFinderPlayback = false;
    this.finderTracks = [];
    this.currentIndex = index;
    this.slotIndices[this.active] = index;
    this.slotIndices[1 - this.active] = outgoingPath
      ? this.queue.findIndex((track) => track.path === outgoingPath) : -1;
    this.setSourceInfo('queue', 'Current Queue', '');
    this.persist();
    this.onChange('queue');
    return true;
  }

  goToPlayingIndex() {
    if (this.isFinderPlayback) return -1;
    if (this.currentTrack) {
      const tracks = this.playbackTracks;
      return tracks.findIndex((track) => track.path === this.currentTrack.path);
    }
    return -1;
  }
}
