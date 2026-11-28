'use strict';

const fs = require('node:fs');
const path = require('node:path');
const { ensureDir, sha256 } = require('./util');

const IMAGE_MAGIC = {
  jpeg: (b) => b.length >= 3 && b[0] === 0xff && b[1] === 0xd8 && b[2] === 0xff,
  png: (b) => b.length >= 8 && b[0] === 0x89 && b[1] === 0x50 && b[2] === 0x4e && b[3] === 0x47,
  gif: (b) => b.length >= 6 && b[0] === 0x47 && b[1] === 0x49 && b[2] === 0x46,
  webp: (b) => b.length >= 12 && b[0] === 0x52 && b[1] === 0x49 && b[2] === 0x46
    && b[3] === 0x46 && b[8] === 0x57 && b[9] === 0x45 && b[10] === 0x42 && b[11] === 0x50,
  bmp: (b) => b.length >= 2 && b[0] === 0x42 && b[1] === 0x4d,
};

const IMAGE_MIME = {
  jpeg: 'image/jpeg',
  png: 'image/png',
  gif: 'image/gif',
  webp: 'image/webp',
  bmp: 'image/bmp',
};

function imageKind(buffer) {
  for (const [kind, test] of Object.entries(IMAGE_MAGIC)) {
    try {
      if (test(buffer)) return kind;
    } catch {
      // ignore malformed input
    }
  }
  return null;
}

function isBitmap(buffer) {
  return imageKind(buffer) !== null;
}

function mimeForImage(buffer) {
  const kind = imageKind(buffer);
  return kind ? IMAGE_MIME[kind] : 'application/octet-stream';
}

/**
 * Content-addressed artwork cache. Album covers are downscaled to 256 px JPEG
 * through Electron's nativeImage (the macOS app uses ImageIO the same way);
 * when the decoder cannot handle a format the original bytes are kept.
 */
class ArtworkStore {
  constructor(directory) {
    this.directory = ensureDir(directory);
    this.index = new Map();
    this.maxFiles = 20000;
    this.loadIndex();
  }

  loadIndex() {
    try {
      for (const name of fs.readdirSync(this.directory)) {
        if (name.startsWith('.')) continue;
        const file = path.join(this.directory, name);
        try {
          const stat = fs.statSync(file);
          if (!stat.isFile()) continue;
          this.index.set(name, stat);
        } catch {
          // ignore
        }
      }
    } catch {
      // ignore
    }
  }

  trim() {
    if (this.index.size <= this.maxFiles) return;
    const sorted = [...this.index.entries()]
      .sort((a, b) => a[1].mtimeMs - b[1].mtimeMs);
    for (const [name] of sorted.slice(0, this.index.size - this.maxFiles)) {
      try { fs.unlinkSync(path.join(this.directory, name)); } catch { /* ignore */ }
      this.index.delete(name);
    }
  }

  put(buffer) {
    if (!buffer || !buffer.length) return null;
    const kind = imageKind(buffer);
    if (!kind) return null;
    let data = buffer;
    let extension = kind;
    try {
      const { nativeImage } = require('electron');
      const image = nativeImage.createFromBuffer(buffer);
      if (image && !image.isEmpty()) {
        const size = image.getSize();
        const max = Math.max(size.width, size.height);
        const resized = max > 256
          ? image.resize({
            width: size.width >= size.height ? 256 : undefined,
            height: size.height > size.width ? 256 : undefined,
            quality: 'good',
          })
          : image;
        const jpeg = resized.toJPEG(78);
        if (jpeg && jpeg.length) {
          data = jpeg;
          extension = 'jpeg';
          // Keep PNG when transparency is likely to matter.
          if ((kind === 'png' || kind === 'webp') && (size.width <= 256 && size.height <= 256)) {
            data = buffer;
            extension = kind;
          }
        }
      }
    } catch {
      // Keep the original bytes if Electron's image decoder is unavailable.
    }
    const hash = sha256(data);
    const file = path.join(this.directory, hash);
    try {
      if (!fs.existsSync(file)) fs.writeFileSync(file, data);
      this.index.set(hash, fs.statSync(file));
      this.trim();
      return { hash, mime: IMAGE_MIME[extension] || mimeForImage(data) };
    } catch {
      return null;
    }
  }

  path(hash) {
    if (!/^[a-f0-9]{64}$/.test(String(hash))) return null;
    const file = path.join(this.directory, hash);
    return fs.existsSync(file) ? file : null;
  }

  urlFor(hash) {
    return hash ? `/artwork/${hash}` : null;
  }
}

module.exports = { ArtworkStore, imageKind, isBitmap, mimeForImage, IMAGE_MIME };
