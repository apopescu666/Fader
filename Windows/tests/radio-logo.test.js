'use strict';

const test = require('node:test');
const assert = require('node:assert/strict');
const {
  iconCandidates, sameStation, normalizeName, lautFmSlug, homepagesFor, isUnsupportedURL,
} = require('../src/main/radio-logo');

const station = {
  id: '1', name: 'Radio Test (HD)', url: 'https://stream.example/live',
  faviconURL: 'https://cdn.example/favicon.png', homepage: 'https://example.com/info',
  countryCode: 'RO',
};

test('logo candidates prefer apple icons, skip ICO/SVG and resolve relatives', () => {
  const html = `
    <link rel="icon" href="/favicon.ico">
    <link rel="shortcut icon" href="/icon.svg">
    <link rel="apple-touch-icon" href="/apple.png?v=2">
    <link rel="icon" href="//cdn.example/icon.png">
    <meta property="og:image" content="https://cdn.example/social.jpg">
    <meta name="twitter:image" content="http://insecure.example/x.jpg">
  `;
  const result = iconCandidates(html, 'https://example.com/page');
  assert.deepEqual(result, [
    'https://example.com/apple.png',
    'https://cdn.example/icon.png',
    'https://cdn.example/social.jpg',
  ]);
  assert.equal(isUnsupportedURL('https://x/y.ico'), true);
  assert.equal(isUnsupportedURL('https://x/y.svg?q=1'), true);
});

test('station identity normalization and laut.fm slug detection', () => {
  assert.equal(normalizeName('Radio Test (HD)'), 'radiotest');
  assert.equal(sameStation({ name: 'Radio Test (HD)', countryCode: 'RO' }, { name: 'radio test', countryCode: 'ro' }), true);
  assert.equal(sameStation({ name: 'Radio Test', countryCode: 'RO' }, { name: 'radio test', countryCode: 'DE' }), false);
  assert.equal(lautFmSlug({ url: 'https://mangoradio.stream.laut.fm/mangoradio' }), 'mangoradio');
  assert.equal(lautFmSlug({ url: 'https://laut.fm/chillout' }), 'chillout');
  assert.equal(lautFmSlug({ url: 'https://example.com/live' }), null);
  assert.deepEqual(homepagesFor(station), ['https://example.com/info', 'https://cdn.example/']);
});
