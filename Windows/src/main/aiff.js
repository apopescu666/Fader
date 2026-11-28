'use strict';

const fs = require('node:fs');
const path = require('node:path');
const { ensureDir } = require('./util');

/**
 * AIFF/AIFC → WAV transcoding. Chromium cannot decode AIFF, while the macOS
 * app plays it through AVFoundation. Fader for Windows converts uncompressed
 * AIFF, sowt and IEEE-float variants into a temporary WAV once, then serves it
 * through the local media server with full seeking.
 */

function readExtended80(buffer, offset) {
  const exponent = ((buffer[offset] & 0x7f) << 8) | buffer[offset + 1];
  const high = ((buffer[offset + 2] << 24) >>> 0) + (buffer[offset + 3] << 16)
    + (buffer[offset + 4] << 8) + buffer[offset + 5];
  const low = ((buffer[offset + 6] << 24) >>> 0) + (buffer[offset + 7] << 16)
    + (buffer[offset + 8] << 8) + buffer[offset + 9];
  if (exponent === 0) return 0;
  const sign = (buffer[offset] & 0x80) ? -1 : 1;
  // 64-bit significand: high*2^32 + low, exponent bias 16383.
  const mantissa = high * 4294967296 + low;
  return sign * mantissa * 2 ** (exponent - 16383 - 63);
}

function parseAiff(buffer) {
  if (buffer.length < 12) throw new Error('Not an AIFF file');
  if (buffer.toString('ascii', 0, 4) !== 'FORM') throw new Error('Not an AIFF file');
  const formType = buffer.toString('ascii', 8, 12);
  if (formType !== 'AIFF' && formType !== 'AIFC') throw new Error('Unsupported AIFF variant');

  let offset = 12;
  let comm = null;
  let ssnd = null;
  let chunks = 0;
  while (offset + 8 <= buffer.length && chunks < 256) {
    const id = buffer.toString('ascii', offset, offset + 4);
    const size = buffer.readUInt32BE(offset + 4);
    const body = offset + 8;
    if (body + size > buffer.length + 1) break;
    if (id === 'COMM') {
      if (size < 18) throw new Error('Invalid AIFF COMM chunk');
      comm = {
        channels: buffer.readInt16BE(body),
        frames: buffer.readUInt32BE(body + 2),
        bits: buffer.readInt16BE(body + 6),
        rate: readExtended80(buffer, body + 8),
        compression: size >= 22 ? buffer.toString('ascii', body + 18, body + 22) : 'NONE',
      };
    } else if (id === 'SSND') {
      if (size < 8) throw new Error('Invalid AIFF SSND chunk');
      const dataOffset = buffer.readUInt32BE(body);
      ssnd = buffer.subarray(body + 8 + dataOffset, body + size);
    }
    offset = body + size + (size % 2);
    chunks += 1;
  }
  if (!comm || !ssnd) throw new Error('AIFF is missing audio data');
  if (!(comm.rate > 0) || !(comm.frames > 0)) throw new Error('AIFF has no audio frames');
  if (comm.channels < 1 || comm.channels > 8) throw new Error('Unsupported AIFF channel count');
  if (comm.bits < 8 || comm.bits > 64) throw new Error('Unsupported AIFF bit depth');
  return { comm, data: ssnd };
}

function convertAiffToWav(buffer) {
  const { comm, data } = parseAiff(buffer);
  const { channels, frames, bits } = comm;
  const bytesPerSample = Math.ceil(bits / 8);
  const blockAlign = channels * bytesPerSample;
  const expected = frames * blockAlign;
  if (data.length < expected) throw new Error('AIFF audio data is truncated');
  const compression = (comm.compression || 'NONE').trim();
  const littleEndian = compression === 'sowt';
  const isFloat = compression === 'fl32' || compression === 'fl64';
  const isPcm = compression === 'NONE' || compression === '' || compression === 'twos'
    || compression === 'raw ' || littleEndian || isFloat;

  if (!isPcm) throw new Error(`Unsupported AIFF compression: ${compression}`);

  const outputBits = isFloat ? (compression === 'fl64' ? 64 : 32) : bits;
  const formatTag = isFloat ? 3 : 1;
  const formatBlockAlign = channels * Math.ceil(outputBits / 8);
  const dataSize = frames * formatBlockAlign;
  const header = Buffer.alloc(44);
  header.write('RIFF', 0, 'ascii');
  header.writeUInt32LE(36 + dataSize, 4);
  header.write('WAVE', 8, 'ascii');
  header.write('fmt ', 12, 'ascii');
  header.writeUInt32LE(16, 16);
  header.writeUInt16LE(formatTag, 20);
  header.writeUInt16LE(channels, 22);
  const sampleRate = Math.max(1, Math.round(comm.rate));
  header.writeUInt32LE(sampleRate, 24);
  header.writeUInt32LE(sampleRate * formatBlockAlign, 28);
  header.writeUInt16LE(formatBlockAlign, 32);
  header.writeUInt16LE(outputBits, 34);
  header.write('data', 36, 'ascii');
  header.writeUInt32LE(dataSize, 40);

  let pcm;
  const source = data.subarray(0, expected);
  if (bits === 8 && !isFloat) {
    // AIFF 8-bit PCM is signed; WAV expects unsigned bytes.
    pcm = Buffer.from(source);
    for (let i = 0; i < pcm.length; i += 1) pcm[i] ^= 0x80;
  } else if (littleEndian || isFloat) {
    // `sowt` and AIFC float are already little-endian; WAV can use them as-is
    // when the output bit depth matches.
    pcm = Buffer.from(source);
  } else {
    pcm = Buffer.from(source);
    // AIFF PCM is big-endian; WAV is little-endian.
    if (bits === 16) {
      for (let i = 0; i + 1 < pcm.length; i += 2) {
        const a = pcm[i]; pcm[i] = pcm[i + 1]; pcm[i + 1] = a;
      }
    } else if (bits === 24) {
      for (let i = 0; i + 2 < pcm.length; i += 3) {
        const a = pcm[i]; pcm[i] = pcm[i + 2]; pcm[i + 2] = a;
      }
    } else if (bits === 32) {
      for (let i = 0; i + 3 < pcm.length; i += 4) {
        const a = pcm[i]; const b = pcm[i + 1];
        pcm[i] = pcm[i + 3]; pcm[i + 1] = pcm[i + 2];
        pcm[i + 2] = b; pcm[i + 3] = a;
      }
    }
  }
  return {
    wav: Buffer.concat([header, pcm]),
    duration: frames / comm.rate,
    sampleRate: comm.rate,
    channels,
    bits: outputBits,
  };
}

/**
 * Returns a playable WAV path. Results are cached by path, size and mtime.
 */
async function ensureWavForAiff(filePath, cacheDir) {
  ensureDir(cacheDir);
  const stat = await fs.promises.stat(filePath);
  const key = path.basename(filePath).replace(/[^a-zA-Z0-9._-]/g, '_')
    + '-' + stat.size + '-' + Math.trunc(stat.mtimeMs) + '.wav';
  const target = path.join(cacheDir, key);
  try {
    const existing = await fs.promises.stat(target);
    if (existing.size > 44) return { path: target, converted: true, cached: true };
  } catch {
    // Convert below.
  }
  const source = await fs.promises.readFile(filePath);
  const { wav } = convertAiffToWav(source);
  await fs.promises.writeFile(target, wav);
  return { path: target, converted: true, cached: false };
}

module.exports = {
  parseAiff,
  convertAiffToWav,
  ensureWavForAiff,
  readExtended80,
};
