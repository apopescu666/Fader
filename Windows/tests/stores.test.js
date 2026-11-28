'use strict';

const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const { SettingsStore } = require('../src/main/settings');
const { PlaylistStore } = require('../src/main/playlists');
const { SessionStore } = require('../src/main/session');
const { RadioStore } = require('../src/main/radio-store');
const { createPaths } = require('../src/main/paths');

function tempDir(name) {
  return fs.mkdtempSync(path.join(os.tmpdir(), `fader-${name}-`));
}

test('settings are persisted atomically and merged with defaults', () => {
  const dir = tempDir('settings');
  const file = path.join(dir, 'Settings.json');
  const store = new SettingsStore(file);
  store.set('Fader.savedCrossfade', 5.5);
  store.patch({ 'Fader.playerMode': 'radio', 'Fader.savedVolume': 0.25 });
  store.flush();
  const reopened = new SettingsStore(file);
  assert.equal(reopened.get('Fader.savedCrossfade'), 5.5);
  assert.equal(reopened.get('Fader.playerMode'), 'radio');
  assert.equal(reopened.get('Fader.savedVolume'), 0.25);
  assert.equal(reopened.get('Fader.radio.volume'), 0.9);
});

test('playlists keep a previous valid copy and deduplicate paths', () => {
  const dir = tempDir('playlists');
  const store = new PlaylistStore(path.join(dir, 'Playlists.json'), path.join(dir, 'Playlists.previous.json'));
  const created = store.create('The Hits');
  assert.equal(created.ok, true);
  const id = created.playlist.id;
  store.addPaths(id, ['/a.mp3', '/b.mp3', '/a.mp3']);
  assert.deepEqual(store.find(id).trackPaths, ['/a.mp3', '/b.mp3']);
  store.flush();
  const first = JSON.parse(fs.readFileSync(path.join(dir, 'Playlists.json'), 'utf8'));
  store.addPaths(id, ['/c.mp3']);
  store.flush();
  const previous = JSON.parse(fs.readFileSync(path.join(dir, 'Playlists.previous.json'), 'utf8'));
  assert.equal(previous[0].trackPaths.length, 2);
  assert.equal(store.all()[0].trackPaths.length, 3);
  store.reorder(id, '/c.mp3', '/a.mp3', false);
  assert.deepEqual(store.find(id).trackPaths, ['/c.mp3', '/a.mp3', '/b.mp3']);
  store.removeMissing(id, ['/b.mp3']);
  assert.deepEqual(store.find(id).trackPaths, ['/c.mp3', '/a.mp3']);
  assert.deepEqual(first[0].trackPaths, ['/a.mp3', '/b.mp3']);
});

test('session round-trips queue, folder source and repeat settings', () => {
  const dir = tempDir('session');
  const store = new SessionStore(path.join(dir, 'PlaybackSession.json'));
  store.save({
    queue: [{ path: '/a.mp3', title: 'A', artist: 'X', album: '', duration: 12, format: 'MP3', artwork: null }],
    folderTracks: [{ path: '/a.mp3', title: 'A', artist: 'X', album: '', duration: 12, format: 'MP3', artwork: null }],
    isFolderPlayback: true,
    currentIndex: 0,
    shuffle: true,
    repeatMode: 'all',
  });
  store.flush();
  const restored = store.load();
  assert.equal(restored.queue.length, 1);
  assert.equal(restored.queue[0].title, 'A');
  assert.equal(restored.isFolderPlayback, true);
  assert.equal(restored.shuffle, true);
  assert.equal(restored.repeatMode, 'all');
  assert.ok(restored.queue[0].id);
});

test('radio store persists favorites, custom stations, recents and session', () => {
  const root = tempDir('radio');
  const paths = createPaths(root);
  const store = new RadioStore({ paths, log: () => {} });
  assert.equal(store.addCustom({
    name: 'Test', url: 'https://example.com/live', country: 'Romania', genre: 'jazz, test',
  }).ok, true);
  assert.equal(store.addCustom({ name: 'Dup', url: 'https://example.com/live' }).ok, false);
  const station = store.custom[0];
  assert.equal(station.subtitle, 'Romania · jazz, test');
  store.toggleFavorite(station);
  assert.equal(store.isFavorite(station.id), true);
  store.recordRecent(station);
  for (let i = 0; i < 60; i += 1) {
    store.recordRecent({ ...station, id: `s${i}`, name: `S${i}` });
  }
  assert.equal(store.recent.length, 50);
  store.saveSession({ title: 'Test', origin: 'custom', stations: [station], index: 0 });
  assert.equal(store.loadSession().stations[0].name, 'Test');
  store.removeCustom(station.id);
  assert.equal(store.custom.length, 0);
  assert.equal(store.session, null);
  const reopened = new RadioStore({ paths, log: () => {} });
  assert.equal(reopened.favorites.length, 1);
  assert.equal(reopened.recent.length, 50);
});

test('radio store clears recents and favorites without touching custom stations', () => {
  const root = tempDir('radio-clear');
  const paths = createPaths(root);
  const store = new RadioStore({ paths, log: () => {} });
  store.addCustom({ name: 'Keep', url: 'https://example.com/keep' });
  const station = store.custom[0];
  store.toggleFavorite(station);
  store.recordRecent(station);
  assert.equal(store.favorites.length, 1);
  assert.equal(store.recent.length, 1);
  store.clearFavorites();
  assert.equal(store.favorites.length, 0);
  assert.equal(store.custom.length, 1);
  assert.equal(store.recent.length, 1);
  store.clearRecent();
  assert.equal(store.recent.length, 0);
  assert.equal(store.custom.length, 1);
});
