'use strict';

const test = require('node:test');
const assert = require('node:assert/strict');
const core = require('../src/shared/radio-core');

test('HTTPS URL policy mirrors RadioURLPolicy', () => {
  assert.equal(core.secureURL('https://example.com/stream.mp3'), 'https://example.com/stream.mp3');
  assert.equal(core.secureURL(' http://example.com '), null);
  assert.equal(core.secureURL('https://user:pass@example.com/stream'), null);
  assert.equal(core.secureURL('https://example.com/a b'), null);
  assert.equal(core.secureURL('https://example.com:70000/stream'), null);
  assert.equal(core.isSecureURL('https://example.com'), true);
  assert.equal(core.isDowngrade('https://a/b', 'http://a/b'), true);
  assert.equal(core.isDowngrade('https://a/b', 'https://a/c'), false);
  assert.equal(core.hostOf('https://Example.COM:8443/x'), 'example.com');
});

test('ICY StreamTitle parser handles artist and title forms', () => {
  assert.deepEqual(core.parseIcyTitle('Daft Punk - One More Time'), {
    artist: 'Daft Punk', title: 'One More Time', raw: 'Daft Punk - One More Time',
  });
  assert.deepEqual(core.parseIcyTitle('Artist – En Dash'), {
    artist: 'Artist', title: 'En Dash', raw: 'Artist – En Dash',
  });
  assert.deepEqual(core.parseIcyTitle('Only a title'), {
    artist: null, title: 'Only a title', raw: 'Only a title',
  });
  assert.equal(core.parseIcyTitle('   '), null);
  assert.equal(core.parseIcyTitle('null'), null);
  const parsed = core.parseIcyTitle('A\u0000B - C\u0007D');
  assert.equal(parsed.artist, 'A B');
  assert.equal(parsed.title, 'C D');
});

test('directories are parsed, de-duplicated and decorated for the UI', () => {
  const raw = [
    {
      stationuuid: 'uuid-1', name: 'Jazz FM', url: 'http://jazz.example/stream',
      url_resolved: 'https://jazz.example/stream', favicon: 'http://jazz.example/logo.png',
      homepage: 'https://jazz.example/', tags: 'jazz, smooth, jazz',
      country: 'Romania', countrycode: 'ro', language: 'romanian, english',
      codec: 'AAC', bitrate: '128', hls: 0, clickcount: '5', votes: '9', lastcheckok: 1,
    },
    { stationuuid: 'uuid-1', name: 'Duplicate', url: 'https://dup.example/stream' },
    { name: 'No UUID', url: 'https://no-uuid.example/stream' },
    { name: 'Insecure only', url: 'http://insecure.example/stream' },
  ];
  const stations = core.stationsFromData(Buffer.from(JSON.stringify(raw)), true);
  assert.equal(stations.length, 2);
  assert.equal(stations[0].id, 'uuid-1');
  assert.equal(stations[0].subtitle, 'Romania · jazz, smooth');
  assert.equal(stations[0].qualityLabel, 'AAC · 128 kbps');
  assert.equal(stations[0].isPlayable, true);
  assert.equal(stations[0].faviconURL, null);
  assert.match(stations[1].id, /^dir:[0-9a-f]{32}$/);
  const all = core.stationsFromData(Buffer.from(JSON.stringify(raw)), false);
  assert.equal(all.length, 3);
  assert.equal(all[2].isPlayable, false);
});

test('manual station validation keeps HTTPS identity and country default', () => {
  const station = core.manualStation({
    name: ' My Station ', url: 'https://example.com/live', countryName: '',
    tags: ['jazz', 'Jazz', 'lounge'], description: ' note ',
  });
  assert.ok(station.id.startsWith('manual:'));
  assert.equal(station.name, 'My Station');
  assert.equal(station.countryName, 'Custom station');
  assert.deepEqual(station.tags, ['jazz', 'lounge']);
  assert.equal(station.subtitle, 'Custom station · jazz, lounge');
  assert.equal(core.manualStation({ name: 'x', url: 'http://example.com' }), null);
});

test('facet parsing merges case-duplicate country codes', () => {
  const data = Buffer.from(JSON.stringify([
    { name: 'Romania', stationcount: '10', iso_3166_1: 'RO' },
    { name: 'Romania', stationcount: 5, iso_3166_1: 'ro' },
    { name: 'Jazz', stationcount: '7' },
    { name: '', stationcount: 4 },
  ]));
  const facets = core.facetsFromData(data);
  assert.equal(facets.length, 2);
  const romania = facets.find((item) => item.name === 'Romania');
  assert.equal(romania.count, 15);
  assert.equal(romania.code, 'RO');
  const jazz = facets.find((item) => item.name === 'Jazz');
  assert.equal(jazz.code, '');
});

test('HTTP stream promotions are rewritten to HTTPS and validated', () => {
  assert.equal(core.promotedSecureURL('http://example.com/live'), 'https://example.com/live');
  assert.equal(core.promotedSecureURL('https://example.com/live'), null);
  assert.equal(core.promotedSecureURL(' http://example.com/a b '), null);
});

test('metadata interpretation follows ICY/ID3 precedence', () => {
  const fields = core.interpretMetadata([
    { key: 'TIT2', commonKey: 'title', value: 'Title' },
    { key: 'TPE1', commonKey: 'artist', value: 'Artist' },
    { key: 'TXXX', commonKey: null, extraInfo: 'StreamTitle', value: 'S - T' },
  ]);
  assert.equal(fields.title, 'Title');
  assert.equal(fields.artist, 'Artist');
  assert.equal(fields.streamTitle, 'S - T');
  assert.equal(core.sortStations([
    { name: 'B', bitrateKbps: 1 }, { name: 'A', bitrateKbps: 2 },
  ], 'name')[0].name, 'A');
  assert.equal(core.sortStations([
    { name: 'B', bitrateKbps: 1 }, { name: 'A', bitrateKbps: 2 },
  ], 'bitrate')[0].name, 'A');
});
