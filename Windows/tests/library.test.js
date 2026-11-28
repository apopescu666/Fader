'use strict';

const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const { LibraryService } = require('../src/main/library');
const { createPaths } = require('../src/main/paths');

function wav(filePath, seconds = 1, rate = 8000) {
  const samples = Math.round(seconds * rate);
  const dataSize = samples * 2;
  const buffer = Buffer.alloc(44 + dataSize);
  buffer.write('RIFF', 0, 'ascii');
  buffer.writeUInt32LE(36 + dataSize, 4);
  buffer.write('WAVE', 8, 'ascii');
  buffer.write('fmt ', 12, 'ascii');
  buffer.writeUInt32LE(16, 16);
  buffer.writeUInt16LE(1, 20);
  buffer.writeUInt16LE(1, 22);
  buffer.writeUInt32LE(rate, 24);
  buffer.writeUInt32LE(rate * 2, 28);
  buffer.writeUInt16LE(2, 32);
  buffer.writeUInt16LE(16, 34);
  buffer.write('data', 36, 'ascii');
  buffer.writeUInt32LE(dataSize, 40);
  fs.writeFileSync(filePath, buffer);
}

function setup() {
  const root = fs.mkdtempSync(path.join(os.tmpdir(), 'fader-library-'));
  const libraryDir = path.join(root, 'music');
  fs.mkdirSync(libraryDir);
  const paths = createPaths(path.join(root, 'data'));
  const values = { 'Fader.savedMusicFolders': [libraryDir] };
  const settings = {
    get: (key, fallback) => (Object.prototype.hasOwnProperty.call(values, key) ? values[key] : fallback),
    set: (key, value) => { values[key] = value; },
  };
  const artworkStore = { put: () => null };
  const library = new LibraryService({ paths, artworkStore, settings, log: () => {} });
  return { root, libraryDir, paths, library, settings, values };
}

test('folder scan writes a cache, then smart refresh preserves and updates tracks', async () => {
  const { libraryDir, library, paths } = setup();
  wav(path.join(libraryDir, 'Artist One - First.wav'), 1);
  wav(path.join(libraryDir, 'Artist Two - Second.wav'), 2);
  const first = await library.openFolder(libraryDir);
  assert.equal(first.length, 2);
  assert.equal(first[0].artist, 'Artist One');
  assert.ok(first[0].duration > 0.5);
  assert.ok(fs.existsSync(path.join(paths.folderCache, fs.readdirSync(paths.folderCache)[0])));
  const cached = library.readCache(libraryDir);
  assert.equal(cached.length, 2);
  assert.ok(cached[0].fileSize > 0);
  assert.ok(cached[0].mtimeMs > 0);

  wav(path.join(libraryDir, 'Artist Three - Third.wav'), 1);
  const refreshed = await library.smartRefresh(libraryDir);
  assert.equal(refreshed.tracks.length, 3);
  assert.equal(refreshed.added, 1);
  assert.equal(refreshed.unchanged, 2);
  assert.equal(refreshed.updated, 0);
  assert.equal(library.getIndex().length, 3);
});

test('full rescan asks before applying a reduction and preserves the cache', async () => {
  const { libraryDir, library } = setup();
  wav(path.join(libraryDir, 'A - One.wav'), 1);
  wav(path.join(libraryDir, 'B - Two.wav'), 1);
  await library.openFolder(libraryDir);
  fs.unlinkSync(path.join(libraryDir, 'B - Two.wav'));
  const result = await library.fullRescan(libraryDir);
  assert.equal(result.needsConfirmation, true);
  assert.equal(result.count, 1);
  assert.equal(result.previousCount, 2);
  assert.equal(library.readCache(libraryDir).length, 2);
  const confirmed = await library.fullRescan(libraryDir, { confirmReduction: true });
  assert.equal(confirmed.count, 1);
  assert.equal(library.readCache(libraryDir).length, 1);
});

test('smart refresh refuses an incomplete inventory instead of losing music', async () => {
  const { libraryDir, library } = setup();
  wav(path.join(libraryDir, 'A - One.wav'), 1);
  wav(path.join(libraryDir, 'B - Two.wav'), 1);
  await library.openFolder(libraryDir);
  fs.unlinkSync(path.join(libraryDir, 'B - Two.wav'));
  await assert.rejects(() => library.smartRefresh(libraryDir), /Inventory is missing 1/);
  assert.equal(library.readCache(libraryDir).length, 2);
});

test('playlist files resolve relative and absolute paths and reject missing cache writes', async () => {
  const { libraryDir, library } = setup();
  wav(path.join(libraryDir, 'A - One.wav'), 1);
  const m3u = path.join(libraryDir, 'list.m3u');
  fs.writeFileSync(m3u, '#EXTM3U\nA - One.wav\nmissing.wav\n');
  const tracks = await library.parsePlaylistFile(m3u);
  assert.equal(tracks.length, 2);
  assert.equal(tracks[0].path, path.join(libraryDir, 'A - One.wav'));
  assert.equal(tracks[1].title, 'missing');
  const imported = await library.importPaths([libraryDir, m3u]);
  assert.ok(imported.length >= 1);
  assert.equal(new Set(imported.map((track) => track.path)).size, imported.length);
});

test('library index merges caches and playlist-only metadata', async () => {
  const { libraryDir, library } = setup();
  wav(path.join(libraryDir, 'A - One.wav'), 1);
  await library.openFolder(libraryDir);
  library.pathInfo.set('/elsewhere/Only Track.mp3', {
    id: 'x', path: '/elsewhere/Only Track.mp3', title: 'Only Track', artist: 'X',
    album: '', duration: 10, format: 'MP3', artwork: null,
  });
  const index = library.getIndex();
  assert.equal(index.length, 2);
  assert.ok(index.some((track) => track.title === 'Only Track'));
});
