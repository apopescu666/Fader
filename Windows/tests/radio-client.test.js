'use strict';

const test = require('node:test');
const assert = require('node:assert/strict');
const { RadioBrowserClient } = require('../src/main/radio-client');

function payload(stations) {
  return Buffer.from(JSON.stringify(stations));
}

test('directory search uses HTTPS filters, host failover and cached responses', async () => {
  const calls = [];
  let failFirst = true;
  const request = async (url) => {
    calls.push(url);
    if (failFirst && url.startsWith('https://all.api.radio-browser.info')) {
      failFirst = false;
      throw Object.assign(new Error('down'), { code: 'ECONNREFUSED' });
    }
    return {
      status: 200,
      headers: {},
      finalUrl: url,
      data: payload([{
        stationuuid: 'u1', name: 'Test Radio', url_resolved: 'https://example.com/live',
        country: 'Romania', countrycode: 'RO', tags: 'jazz', codec: 'MP3', bitrate: '128',
      }]),
    };
  };
  const client = new RadioBrowserClient({ request, log: () => {} });
  const stations = await client.search({ text: 'test', page: 0, pageSize: 50 });
  assert.equal(stations.length, 1);
  assert.equal(stations[0].name, 'Test Radio');
  assert.ok(calls[0].includes('is_https=true'));
  assert.ok(calls.some((url) => url.startsWith('https://de1.api.radio-browser.info')));
  const before = calls.length;
  const again = await client.search({ text: 'test', page: 0, pageSize: 50 });
  assert.equal(again.length, 1);
  assert.equal(calls.length, before, 'second identical query must come from the TTL cache');
});

test('artwork alternates can include HTTP-only entries', async () => {
  let seenUrl = '';
  const request = async (url) => {
    seenUrl = url;
    return {
      status: 200, headers: {}, finalUrl: url,
      data: payload([{ stationuuid: 'u2', name: 'Art', url: 'http://art.example/live' }]),
    };
  };
  const client = new RadioBrowserClient({ request, log: () => {} });
  const alternates = await client.artworkAlternates('Art', 'RO', 20);
  assert.equal(alternates.length, 1);
  assert.equal(alternates[0].isPlayable, false);
  assert.ok(seenUrl.includes('countrycode=RO'));
  assert.ok(!seenUrl.includes('is_https=true'));
});

test('directory failures are mapped to human errors', async () => {
  const request = async () => { throw Object.assign(new Error('offline'), { code: 'ENOTFOUND' }); };
  const client = new RadioBrowserClient({ hosts: ['https://only.example'], request, log: () => {} });
  await assert.rejects(() => client.search({ text: 'x' }), /No internet connection/);
});
