'use strict';

const test = require('node:test');
const assert = require('node:assert/strict');
const { parseAiff, convertAiffToWav } = require('../src/main/aiff');

// 44100 encoded as an 80-bit IEEE extended value (from a real AIFF COMM chunk).
const RATE_44100 = Buffer.from('400eac44000000000000', 'hex');

function chunk(id, body) {
  const size = Buffer.alloc(4);
  size.writeUInt32BE(body.length);
  const pad = body.length % 2 ? Buffer.alloc(1) : Buffer.alloc(0);
  return Buffer.concat([Buffer.from(id, 'ascii'), size, body, pad]);
}

function aiff({ channels = 1, bits = 16, frames = 8, data, compression = null, rate = RATE_44100 }) {
  const comm = Buffer.alloc(compression ? 22 : 18);
  comm.writeInt16BE(channels, 0);
  comm.writeUInt32BE(frames, 2);
  comm.writeInt16BE(bits, 6);
  rate.copy(comm, 8);
  if (compression) comm.write(compression, 18, 'ascii');
  const ssnd = Buffer.alloc(8 + data.length);
  ssnd.writeUInt32BE(0, 0);
  ssnd.writeUInt32BE(0, 4);
  data.copy(ssnd, 8);
  const body = Buffer.concat([chunk('COMM', comm), chunk('SSND', ssnd)]);
  const form = Buffer.alloc(12);
  form.write('FORM', 0, 'ascii');
  form.writeUInt32BE(body.length + 4, 4);
  form.write(compression ? 'AIFC' : 'AIFF', 8, 'ascii');
  return Buffer.concat([form, body]);
}

test('16-bit AIFF is parsed and converted to a seekable WAV', () => {
  const pcm = Buffer.alloc(16);
  [0, 1000, -1000, 32767, -32768, 1234, -5678, 42].forEach((value, index) => {
    pcm.writeInt16BE(value, index * 2);
  });
  const buffer = aiff({ data: pcm });
  const parsed = parseAiff(buffer);
  assert.equal(parsed.comm.channels, 1);
  assert.equal(parsed.comm.frames, 8);
  assert.equal(parsed.comm.bits, 16);
  assert.equal(Math.round(parsed.comm.rate), 44100);
  const { wav, duration } = convertAiffToWav(buffer);
  assert.equal(wav.toString('ascii', 0, 4), 'RIFF');
  assert.equal(wav.toString('ascii', 8, 12), 'WAVE');
  assert.equal(wav.readUInt16LE(20), 1);
  assert.equal(wav.readUInt16LE(22), 1);
  assert.equal(wav.readUInt32LE(24), 44100);
  assert.equal(wav.readUInt16LE(34), 16);
  assert.equal(wav.readUInt32LE(40), 16);
  assert.equal(wav.readInt16LE(44), 0);
  assert.equal(wav.readInt16LE(46), 1000);
  assert.equal(wav.readInt16LE(48), -1000);
  assert.ok(Math.abs(duration - 8 / 44100) < 1e-9);
});

test('8-bit AIFF PCM is converted from signed to unsigned', () => {
  const buffer = aiff({ bits: 8, frames: 2, data: Buffer.from([0x80, 0x00]) });
  const { wav } = convertAiffToWav(buffer);
  assert.deepEqual([...wav.subarray(44)], [0x00, 0x80]);
});

test('AIFC sowt little-endian 16-bit data is accepted', () => {
  const pcm = Buffer.alloc(4);
  pcm.writeInt16LE(1234, 0);
  pcm.writeInt16LE(-1234, 2);
  const buffer = aiff({ bits: 16, frames: 2, data: pcm, compression: 'sowt' });
  const { wav } = convertAiffToWav(buffer);
  assert.equal(wav.readInt16LE(44), 1234);
  assert.equal(wav.readInt16LE(46), -1234);
});

test('unsupported AIFC compression is rejected', () => {
  const buffer = aiff({ bits: 16, frames: 1, data: Buffer.alloc(2), compression: 'ulaw' });
  assert.throws(() => convertAiffToWav(buffer), /Unsupported AIFF compression/);
});
