'use strict';

const test = require('node:test');
const assert = require('node:assert/strict');
const { parseID3Fields } = require('../src/shared/id3');

function syncsafe(value) {
  return Buffer.from([
    (value >> 21) & 0x7f, (value >> 14) & 0x7f, (value >> 7) & 0x7f, value & 0x7f,
  ]);
}

function frame(id, body, version = 3) {
  const size = Buffer.alloc(4);
  if (version === 4) syncsafe(body.length).copy(size);
  else size.writeUInt32BE(body.length);
  return Buffer.concat([Buffer.from(id, 'ascii'), size, Buffer.from([0, 0]), body]);
}

function tag(frames, version = 3) {
  const body = Buffer.concat(frames);
  return Buffer.concat([
    Buffer.from('ID3'), Buffer.from([version, 0, 0]), syncsafe(body.length), body,
  ]);
}

test('ID3v2.3 TIT2/TPE1/TXXX StreamTitle are read', () => {
  const data = tag([
    frame('TIT2', Buffer.from([3, ...Buffer.from('Song Title')])),
    frame('TPE1', Buffer.from([3, ...Buffer.from('The Artist')])),
    frame('TXXX', Buffer.concat([
      Buffer.from([3]), Buffer.from('StreamTitle'), Buffer.from([0]),
      Buffer.from('Artist - Title'),
    ])),
  ]);
  const { fields } = parseID3Fields(data);
  assert.equal(fields.title, 'Song Title');
  assert.equal(fields.artist, 'The Artist');
  assert.equal(fields.streamTitle, 'Artist - Title');
});

test('ID3v2.4 syncsafe frame sizes and UTF-16 text', () => {
  const utf16 = Buffer.concat([Buffer.from([1, 0xff, 0xfe]),
    Buffer.from('Titlu', 'utf16le')]);
  const data = tag([frame('TIT2', utf16, 4)], 4);
  const { fields } = parseID3Fields(data);
  assert.equal(fields.title, 'Titlu');
});

test('ID3 header may be preceded by padding', () => {
  const data = Buffer.concat([Buffer.from([0, 0]), tag([
    frame('TIT2', Buffer.from([0, ...Buffer.from('Padded')])),
  ])]);
  assert.equal(parseID3Fields(data).fields.title, 'Padded');
});
