'use strict';

const test = require('node:test');
const assert = require('node:assert/strict');
const core = require('../src/shared/player-core');

test('reorder uses original insertion slots exactly like FaderReorderEngine', () => {
  assert.deepEqual(core.reorder(['a', 'b', 'c'], 'a', 3), ['b', 'c', 'a']);
  assert.deepEqual(core.reorder(['a', 'b', 'c'], 'c', 0), ['c', 'a', 'b']);
  assert.deepEqual(core.reorder(['a', 'b', 'c'], 'b', 2), ['a', 'b', 'c']);
  assert.equal(core.reorder(['a', 'b'], 'a', 99), null);
  assert.equal(core.reorder(['a', 'a'], 'a', 1), null);
  assert.equal(core.reorder(['a'], 'missing', 0), null);
});

test('formatting and matching keep diacritics and case insensitive behavior', () => {
  assert.equal(core.formatDuration(0), '0:00');
  assert.equal(core.formatDuration(125.8), '2:05');
  assert.equal(core.formatDuration(undefined), '0:00');
  assert.equal(core.matchesTrack({ title: 'Știință', artist: 'Artist', album: '' }, 'stiinta'), true);
  assert.equal(core.matchesTrack({ title: 'Hello', artist: 'World', album: '' }, 'wor'), true);
  assert.equal(core.matchesTrack({ title: 'Hello', artist: 'World', album: '' }, 'xyz'), false);
});

test('crossfade timing matches Player.tick', () => {
  assert.equal(core.shouldStartCrossfade({ duration: 100, elapsed: 97.5, crossfade: 3 }), true);
  assert.equal(core.shouldStartCrossfade({ duration: 100, elapsed: 98, crossfade: 1.5 }), false);
  assert.equal(core.shouldStartCrossfade({ duration: 100, elapsed: 98.5, crossfade: 1.5 }), true);
  assert.equal(core.shouldStartCrossfade({ duration: 100, elapsed: 101, crossfade: 0 }), true);
  assert.equal(core.shouldStartCrossfade({ duration: 100, elapsed: 101, crossfade: 0, preRoll: true }), false);
});
