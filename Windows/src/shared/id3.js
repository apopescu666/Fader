'use strict';

/**
 * Small ID3v2 reader used for HLS timed metadata (TIT2 / TPE1 / TXXX
 * StreamTitle). It complements ICY metadata from progressive streams.
 */

function toBytes(input) {
  if (input instanceof Uint8Array) return input;
  if (input instanceof ArrayBuffer) return new Uint8Array(input);
  if (ArrayBuffer.isView(input)) return new Uint8Array(input.buffer, input.byteOffset, input.byteLength);
  if (Array.isArray(input)) return Uint8Array.from(input);
  return new Uint8Array(0);
}

function syncsafe(bytes, offset) {
  return ((bytes[offset] & 0x7f) << 21)
    | ((bytes[offset + 1] & 0x7f) << 14)
    | ((bytes[offset + 2] & 0x7f) << 7)
    | (bytes[offset + 3] & 0x7f);
}

function uint32(bytes, offset) {
  return ((bytes[offset] << 24) >>> 0)
    + (bytes[offset + 1] << 16)
    + (bytes[offset + 2] << 8)
    + bytes[offset + 3];
}

function decodeText(bytes, encoding) {
  try {
    if (encoding === 0) {
      // ISO-8859-1 (windows-1252 is the practical superset used by ID3).
      return new TextDecoder('windows-1252').decode(bytes);
    }
    if (encoding === 1) {
      if (bytes.length >= 2 && bytes[0] === 0xff && bytes[1] === 0xfe) {
        return new TextDecoder('utf-16le').decode(bytes.subarray(2));
      }
      if (bytes.length >= 2 && bytes[0] === 0xfe && bytes[1] === 0xff) {
        return new TextDecoder('utf-16be').decode(bytes.subarray(2));
      }
      return new TextDecoder('utf-16le').decode(bytes);
    }
    if (encoding === 2) return new TextDecoder('utf-16be').decode(bytes);
    return new TextDecoder('utf-8').decode(bytes);
  } catch {
    return '';
  }
}

function trimNull(value) {
  return String(value || '').replace(/\u0000+$/g, '').replace(/^\u0000+/g, '').trim();
}

function splitEncoded(bytes, encoding, start) {
  if (encoding === 1 || encoding === 2) {
    for (let i = start; i + 1 < bytes.length; i += 2) {
      if (bytes[i] === 0 && bytes[i + 1] === 0) {
        return { text: bytes.subarray(start, i), next: i + 2 };
      }
    }
    return { text: bytes.subarray(start), next: bytes.length };
  }
  for (let i = start; i < bytes.length; i += 1) {
    if (bytes[i] === 0) {
      return { text: bytes.subarray(start, i), next: i + 1 };
    }
  }
  return { text: bytes.subarray(start), next: bytes.length };
}

function parseID3Frames(input) {
  const bytes = toBytes(input);
  if (bytes.length < 10) return [];
  let offset = 0;
  // Skip an ID3v1 footer or junk before the tag.
  if (!(bytes[0] === 0x49 && bytes[1] === 0x44 && bytes[2] === 0x33)) {
    const found = findHeader(bytes);
    if (found < 0) return [];
    offset = found;
  }
  if (bytes.length < offset + 10) return [];
  const major = bytes[offset + 3];
  if (major !== 3 && major !== 4) return [];
  const tagSize = syncsafe(bytes, offset + 6);
  const end = Math.min(bytes.length, offset + 10 + tagSize);
  let pos = offset + 10;
  const frames = [];
  while (pos + 10 <= end) {
    const id = String.fromCharCode(bytes[pos], bytes[pos + 1], bytes[pos + 2], bytes[pos + 3]);
    if (!/^[A-Z0-9]{4}$/.test(id)) break;
    const size = major === 4 ? syncsafe(bytes, pos + 4) : uint32(bytes, pos + 4);
    if (size <= 0 || pos + 10 + size > end + 2) break;
    const body = bytes.subarray(pos + 10, Math.min(end, pos + 10 + size));
    frames.push(parseFrame(id, body));
    pos += 10 + size;
    if (bytes[pos] === 0 && bytes[pos + 1] === 0) break;
  }
  return frames.filter(Boolean);
}

function findHeader(bytes) {
  for (let i = 0; i + 9 < bytes.length && i < 512; i += 1) {
    if (bytes[i] === 0x49 && bytes[i + 1] === 0x44 && bytes[i + 2] === 0x33) return i;
  }
  return -1;
}

function parseFrame(id, body) {
  if (!body.length) return null;
  const encoding = body[0];
  if (id === 'TIT2' || id === 'TT2') {
    return { key: 'TIT2', commonKey: 'title', value: trimNull(decodeText(body.subarray(1), encoding)) };
  }
  if (id === 'TPE1' || id === 'TP1') {
    return { key: 'TPE1', commonKey: 'artist', value: trimNull(decodeText(body.subarray(1), encoding)) };
  }
  if (id === 'TALB' || id === 'TAL') {
    return { key: 'TALB', commonKey: 'album', value: trimNull(decodeText(body.subarray(1), encoding)) };
  }
  if (id === 'TXXX' || id === 'TXX') {
    const desc = splitEncoded(body, encoding, 1);
    const value = trimNull(decodeText(body.subarray(desc.next), encoding));
    const description = trimNull(decodeText(desc.text, encoding));
    return {
      key: 'TXXX',
      commonKey: null,
      extraInfo: description,
      value: value || description,
    };
  }
  // HLS/ICY stations sometimes put a bare StreamTitle into a text frame.
  if (id === 'TCOM' || id === 'TCON' || id === 'TPE2') {
    return null;
  }
  return null;
}

function parseID3Fields(input) {
  const frames = parseID3Frames(input);
  const fields = { artist: null, title: null, streamTitle: null };
  for (const frame of frames) {
    const key = String(frame.commonKey || frame.key || '').toLowerCase();
    const info = String(frame.extraInfo || '').toLowerCase();
    if (info.includes('streamtitle') || key.includes('streamtitle')) {
      fields.streamTitle = frame.value;
    } else if (key === 'title') {
      fields.title = frame.value;
    } else if (key === 'artist') {
      fields.artist = frame.value;
    }
  }
  return { fields, frames };
}

module.exports = { parseID3Frames, parseID3Fields, toBytes };
