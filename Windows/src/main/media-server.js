'use strict';

const fs = require('node:fs');
const fsp = require('node:fs/promises');
const http = require('node:http');
const path = require('node:path');
const { URL } = require('node:url');
const { AUDIO_EXTENSIONS, mimeFor, USER_AGENT } = require('./constants');
const { ensureWavForAiff } = require('./aiff');
const { imageKind, mimeForImage } = require('./artwork');
const { openStream, requestBuffer, HttpError, mapError } = require('./http');
const { isSecureURL } = require('../shared/radio-core');

const LRU_ART = 600;

class MediaServer {
  constructor({ paths, artworkStore, log = () => {} }) {
    this.paths = paths;
    this.artworkStore = artworkStore;
    this.log = log;
    this.server = null;
    this.port = 0;
    this.radioSessions = new Map();
    this.radioCounter = 0;
    this.artCache = new Map();
    this.onRadioMetadata = null;
    this.onRadioEnd = null;
  }

  async start() {
    if (this.server) return this;
    this.server = http.createServer((req, res) => {
      this.handle(req, res).catch((error) => {
        this.log(`media server request failed: ${error.message}`);
        if (!res.headersSent) {
          res.writeHead(500, { 'Content-Type': 'text/plain; charset=utf-8' });
        }
        res.end('Internal error');
      });
    });
    await new Promise((resolve, reject) => {
      this.server.once('error', reject);
      this.server.listen(0, '127.0.0.1', () => {
        this.server.off('error', reject);
        this.port = this.server.address().port;
        resolve();
      });
    });
    return this;
  }

  baseUrl() {
    return `http://127.0.0.1:${this.port}`;
  }

  appUrl() {
    return `${this.baseUrl()}/app/index.html`;
  }

  async stop() {
    for (const session of this.radioSessions.values()) {
      try { session.request?.destroy(); } catch { /* ignore */ }
      try { session.response?.destroy(); } catch { /* ignore */ }
    }
    this.radioSessions.clear();
    if (this.server) {
      await new Promise((resolve) => this.server.close(resolve));
      this.server = null;
    }
  }

  setRadioCallbacks({ onMetadata, onEnd }) {
    this.onRadioMetadata = onMetadata;
    this.onRadioEnd = onEnd;
  }

  headersFor(res, contentType) {
    res.setHeader('Access-Control-Allow-Origin', '*');
    res.setHeader('Access-Control-Allow-Headers', '*');
    res.setHeader('Access-Control-Allow-Methods', 'GET, HEAD, OPTIONS');
    if (contentType) res.setHeader('Content-Type', contentType);
  }

  async handle(req, res) {
    const parsed = new URL(req.url, this.baseUrl());
    if (req.method === 'OPTIONS') {
      this.headersFor(res);
      res.writeHead(204);
      res.end();
      return;
    }
    if (parsed.pathname === '/app' || parsed.pathname === '/app/') {
      res.writeHead(302, { Location: '/app/index.html' });
      res.end();
      return;
    }
    if (parsed.pathname.startsWith('/app/')) {
      await this.serveApp(parsed, req, res);
      return;
    }
    if (parsed.pathname.startsWith('/artwork/')) {
      await this.serveArtwork(parsed.pathname.slice('/artwork/'.length), res, 'immutable');
      return;
    }
    if (parsed.pathname.startsWith('/radio-art/')) {
      await this.serveArtwork(parsed.pathname.slice('/radio-art/'.length), res, 'immutable', this.paths.radioArtwork);
      return;
    }
    if (parsed.pathname === '/media') {
      await this.serveMedia(parsed.searchParams.get('p') || '', req, res);
      return;
    }
    if (parsed.pathname.startsWith('/media/')) {
      // Compatibility for pre-built URLs: base64url path.
      try {
        const raw = Buffer.from(parsed.pathname.slice('/media/'.length), 'base64url').toString('utf8');
        await this.serveMedia(raw, req, res);
      } catch {
        this.notFound(res);
      }
      return;
    }
    if (parsed.pathname.startsWith('/radio/')) {
      await this.serveRadio(parsed.pathname.slice('/radio/'.length), req, res);
      return;
    }
    if (parsed.pathname === '/hls') {
      await this.serveHls(parsed.searchParams.get('u') || '', req, res);
      return;
    }
    if (parsed.pathname === '/health') {
      this.headersFor(res, 'application/json');
      res.writeHead(200);
      res.end(JSON.stringify({ ok: true, port: this.port }));
      return;
    }
    this.notFound(res);
  }

  notFound(res) {
    this.headersFor(res, 'text/plain; charset=utf-8');
    res.writeHead(404);
    res.end('Not found');
  }

  async serveApp(parsed, req, res) {
    const root = path.resolve(__dirname, '..', 'renderer');
    let relative;
    try {
      relative = decodeURIComponent(parsed.pathname.slice('/app/'.length));
    } catch {
      this.notFound(res);
      return;
    }
    const file = path.resolve(root, relative);
    if (file !== root && !file.startsWith(root + path.sep)) {
      this.notFound(res);
      return;
    }
    try {
      const stat = await fsp.stat(file);
      if (!stat.isFile()) {
        this.notFound(res);
        return;
      }
      this.headersFor(res, mimeFor(file));
      res.setHeader('Cache-Control', 'no-cache');
      res.setHeader('Content-Length', stat.size);
      res.writeHead(200);
      if (req.method === 'HEAD') {
        res.end();
        return;
      }
      fs.createReadStream(file).pipe(res);
    } catch {
      this.notFound(res);
    }
  }

  async serveArtwork(hash, res, cacheControl, directory = this.paths.artwork) {
    if (!/^[a-f0-9]{64}$/.test(hash)) {
      this.notFound(res);
      return;
    }
    const file = path.join(directory, hash);
    let data;
    try {
      data = await fsp.readFile(file);
    } catch {
      this.notFound(res);
      return;
    }
    this.headersFor(res, mimeForImage(data));
    res.setHeader('Cache-Control', cacheControl);
    res.setHeader('Content-Length', data.length);
    res.writeHead(200);
    res.end(data);
    // Bound the in-memory art cache; files are on disk anyway.
    if (this.artCache.size < LRU_ART) this.artCache.set(hash, true);
  }

  async serveMedia(rawPath, req, res) {
    let filePath;
    try {
      filePath = path.resolve(rawPath);
    } catch {
      this.notFound(res);
      return;
    }
    const extension = path.extname(filePath).slice(1).toLowerCase();
    if (!AUDIO_EXTENSIONS.has(extension)) {
      this.notFound(res);
      return;
    }
    try {
      const stat = await fsp.stat(filePath);
      if (!stat.isFile()) {
        this.notFound(res);
        return;
      }
    } catch {
      this.notFound(res);
      return;
    }

    let servedPath = filePath;
    let contentType = mimeFor(filePath);
    if (extension === 'aiff' || extension === 'aif') {
      try {
        const converted = await ensureWavForAiff(filePath, this.paths.transcoded);
        servedPath = converted.path;
        contentType = 'audio/wav';
      } catch (error) {
        this.log(`AIFF conversion failed for ${filePath}: ${error.message}`);
        this.headersFor(res, 'text/plain; charset=utf-8');
        res.writeHead(415);
        res.end('Unsupported AIFF');
        return;
      }
    }

    let stat;
    try {
      stat = await fsp.stat(servedPath);
    } catch {
      this.notFound(res);
      return;
    }
    const range = req.headers.range;
    this.headersFor(res, contentType);
    res.setHeader('Accept-Ranges', 'bytes');
    res.setHeader('Cache-Control', 'no-store');
    if (req.method === 'HEAD') {
      res.setHeader('Content-Length', stat.size);
      res.writeHead(200);
      res.end();
      return;
    }
    if (range) {
      const match = /^bytes=(\d*)-(\d*)$/.exec(range.trim());
      if (!match) {
        res.writeHead(416, { 'Content-Range': `bytes */${stat.size}` });
        res.end();
        return;
      }
      let start = match[1] === '' ? null : Number(match[1]);
      let end = match[2] === '' ? null : Number(match[2]);
      if (start === null && end === null) {
        res.writeHead(416, { 'Content-Range': `bytes */${stat.size}` });
        res.end();
        return;
      }
      if (start === null) {
        const suffix = end;
        start = Math.max(0, stat.size - suffix);
        end = stat.size - 1;
      } else if (end === null) {
        end = stat.size - 1;
      }
      if (start < 0 || end >= stat.size || start > end) {
        res.writeHead(416, { 'Content-Range': `bytes */${stat.size}` });
        res.end();
        return;
      }
      res.setHeader('Content-Range', `bytes ${start}-${end}/${stat.size}`);
      res.setHeader('Content-Length', end - start + 1);
      res.writeHead(206);
      const stream = fs.createReadStream(servedPath, { start, end });
      stream.on('error', () => res.destroy());
      stream.pipe(res);
      return;
    }
    res.setHeader('Content-Length', stat.size);
    res.writeHead(200);
    const stream = fs.createReadStream(servedPath);
    stream.on('error', () => res.destroy());
    stream.pipe(res);
  }

  // MARK: - Radio progressive streams

  async prepareRadio(stationUrl) {
    if (!isSecureURL(stationUrl)) {
      throw new HttpError('insecure', 'Insecure stream blocked.');
    }
    const { request, response, finalUrl, status } = await openStream(stationUrl, {
      timeout: 12_000,
      headers: {
        Accept: '*/*',
        'Icy-MetaData': '1',
        Connection: 'keep-alive',
      },
    });
    if (status < 200 || status >= 300) {
      try { request.destroy(); } catch { /* ignore */ }
      const error = new HttpError('server', `The station server returned HTTP ${status}.`);
      throw error;
    }
    const contentType = String(response.headers['content-type'] || '').toLowerCase();
    const baseType = contentType.split(';')[0].trim();
    const looksHls = /mpegurl/.test(baseType)
      || /\.m3u8(?:$|\?)/i.test(finalUrl)
      || /\.m3u8(?:$|\?)/i.test(stationUrl);
    if (looksHls) {
      try { request.destroy(); } catch { /* ignore */ }
      return { kind: 'hls', url: stationUrl, finalUrl };
    }
    if (baseType && !baseType.startsWith('audio/') && !baseType.includes('ogg')
      && baseType !== 'application/octet-stream' && baseType !== 'video/mp2t') {
      try { request.destroy(); } catch { /* ignore */ }
      throw new HttpError('unsupported', `This station's audio format is not supported (${baseType}).`);
    }
    if (baseType === 'video/mp2t') {
      // A raw MPEG-TS endpoint cannot be decoded progressively by Chromium.
      try { request.destroy(); } catch { /* ignore */ }
      throw new HttpError('unsupported', "This station's audio format is not supported.");
    }
    const metaintRaw = response.headers['icy-metaint'];
    const metaint = Number.parseInt(String(metaintRaw || ''), 10);
    const token = `${process.pid}-${Date.now().toString(36)}-${(this.radioCounter += 1)}`;
    const session = {
      token,
      request,
      response,
      finalUrl,
      status,
      contentType: this.normalizeAudioType(baseType),
      metaint: Number.isFinite(metaint) && metaint > 0 ? metaint : 0,
      state: 'idle', // idle -> meta-length -> metadata
      bytesUntilMeta: Number.isFinite(metaint) && metaint > 0 ? metaint : 0,
      metaLength: 0,
      metadata: Buffer.alloc(0),
      localResponse: null,
      connected: false,
      closed: false,
      startedAt: Date.now(),
      lastDataAt: Date.now(),
      clientGoneTimer: null,
      connectTimer: null,
    };
    session.connectTimer = setTimeout(() => {
      if (!session.connected) this.failSession(session, 'The station timed out.');
    }, 20_000);
    this.radioSessions.set(token, session);
    request.on('error', (error) => {
      if (session.closed) return;
      this.failSession(session, mapError(error).message);
    });
    return {
      kind: 'progressive',
      token,
      url: `/radio/${token}`,
      contentType: session.contentType,
      metaint: session.metaint,
    };
  }

  normalizeAudioType(baseType) {
    const type = String(baseType || '').toLowerCase();
    if (type === 'audio/aacp' || type === 'audio/x-aac') return 'audio/aac';
    if (type === 'audio/mp3' || type === 'audio/mpeg3' || type === 'audio/x-mpeg') return 'audio/mpeg';
    if (type === 'application/ogg') return 'audio/ogg';
    return type || 'audio/mpeg';
  }

  attachRadioSession(session, res, req) {
    session.connected = true;
    session.localResponse = res;
    if (session.connectTimer) {
      clearTimeout(session.connectTimer);
      session.connectTimer = null;
    }
    this.headersFor(res, session.contentType);
    res.setHeader('Cache-Control', 'no-store');
    res.setHeader('Accept-Ranges', 'none');
    res.setHeader('Connection', 'keep-alive');
    res.writeHead(200);
    res.flushHeaders?.();

    const upstream = session.response;
    const onData = (chunk) => {
      if (session.closed) return;
      session.lastDataAt = Date.now();
      try {
        this.processIcyChunk(session, chunk, res);
      } catch (error) {
        this.failSession(session, 'The stream could not be read.');
      }
    };
    const onEnd = () => {
      if (session.closed) return;
      this.endSession(session, 'The stream ended.');
    };
    const onError = (error) => {
      if (session.closed) return;
      this.failSession(session, mapError(error).message);
    };
    upstream.on('data', onData);
    upstream.on('end', onEnd);
    upstream.on('error', onError);
    upstream.on('aborted', onEnd);

    const onResClose = () => {
      if (session.closed) return;
      // The media element may reconnect after a pause. Keep the upstream for a
      // short grace period, then release it if no new client attaches.
      session.connected = false;
      session.clientGoneTimer = setTimeout(() => {
        if (!session.connected) this.closeSession(session, null);
      }, 8000);
    };
    res.on('close', onResClose);
    res.on('drain', () => {
      try { upstream.resume(); } catch { /* ignore */ }
    });
    try { session.request?.setTimeout(0); } catch { /* ignore */ }
    upstream.resume();
  }

  processIcyChunk(session, chunk, res) {
    if (!session.metaint) {
      if (!res.write(chunk)) {
        try { session.response.pause(); } catch { /* ignore */ }
      }
      return;
    }
    let buffer = Buffer.isBuffer(chunk) ? chunk : Buffer.from(chunk);
    while (buffer.length) {
      if (session.state === 'metadata') {
        const wanted = session.metaLength - session.metadata.length;
        const take = Math.min(wanted, buffer.length);
        session.metadata = Buffer.concat([session.metadata, buffer.subarray(0, take)]);
        buffer = buffer.subarray(take);
        if (session.metadata.length >= session.metaLength) {
          const raw = session.metadata.toString('utf8').replace(/\u0000+$/g, '').trim();
          session.metadata = Buffer.alloc(0);
          session.metaLength = 0;
          session.state = 'audio';
          session.bytesUntilMeta = session.metaint;
          if (raw) {
            const match = /StreamTitle='([\s\S]*?)';/.exec(raw);
            const title = match ? match[1] : raw;
            if (title) this.onRadioMetadata?.(session.token, title);
          }
        }
        continue;
      }
      if (session.state === 'audio') {
        const take = Math.min(session.bytesUntilMeta, buffer.length);
        if (take > 0) {
          const audio = buffer.subarray(0, take);
          if (!res.write(audio)) {
            try { session.response.pause(); } catch { /* ignore */ }
          }
          session.bytesUntilMeta -= take;
          buffer = buffer.subarray(take);
        }
        if (session.bytesUntilMeta === 0 && buffer.length) {
          const lengthByte = buffer[0];
          buffer = buffer.subarray(1);
          session.metaLength = lengthByte * 16;
          session.state = session.metaLength > 0 ? 'metadata' : 'audio';
          session.bytesUntilMeta = session.metaint;
          if (session.metaLength === 0) {
            session.state = 'audio';
          }
        }
        continue;
      }
      // idle / meta-length state
      if (session.bytesUntilMeta > 0) {
        session.state = 'audio';
        continue;
      }
      const lengthByte = buffer[0];
      buffer = buffer.subarray(1);
      session.metaLength = lengthByte * 16;
      session.state = session.metaLength > 0 ? 'metadata' : 'audio';
      session.bytesUntilMeta = session.metaint;
    }
  }

  async serveRadio(token, req, res) {
    const session = this.radioSessions.get(token);
    if (!session || session.closed) {
      this.notFound(res);
      return;
    }
    if (session.connected) {
      this.headersFor(res, 'text/plain; charset=utf-8');
      res.writeHead(409);
      res.end('Stream already connected');
      return;
    }
    if (session.clientGoneTimer) {
      clearTimeout(session.clientGoneTimer);
      session.clientGoneTimer = null;
    }
    this.attachRadioSession(session, res, req);
  }

  closeSession(session, reason) {
    if (!session || session.closed) return;
    session.closed = true;
    if (session.connectTimer) clearTimeout(session.connectTimer);
    if (session.clientGoneTimer) clearTimeout(session.clientGoneTimer);
    this.radioSessions.delete(session.token);
    try { session.request?.destroy(); } catch { /* ignore */ }
    try { session.response?.destroy(); } catch { /* ignore */ }
    try { session.localResponse?.end(); } catch { /* ignore */ }
    if (reason) this.onRadioEnd?.(session.token, reason);
  }

  failSession(session, message) {
    if (!session || session.closed) return;
    this.closeSession(session, message);
  }

  endSession(session, message) {
    if (!session || session.closed) return;
    this.closeSession(session, message);
  }

  stopRadio(token) {
    const session = this.radioSessions.get(token);
    if (session) this.closeSession(session, null);
  }

  stopAllRadio() {
    for (const session of [...this.radioSessions.values()]) this.closeSession(session, null);
  }

  // MARK: - HLS proxy

  async serveHls(rawUrl, req, res) {
    let target;
    try {
      target = decodeURIComponent(rawUrl);
    } catch {
      this.notFound(res);
      return;
    }
    if (!isSecureURL(target)) {
      this.headersFor(res, 'text/plain; charset=utf-8');
      res.writeHead(403);
      res.end('Only HTTPS HLS URLs are supported');
      return;
    }
    try {
      const headers = { Accept: '*/*' };
      if (req.headers.range) headers.Range = req.headers.range;
      const result = await requestBuffer(target, {
        timeout: 20_000,
        maxBytes: 64 * 1024 * 1024,
        headers,
      });
      const contentType = String(result.headers['content-type'] || '').toLowerCase();
      const isPlaylist = contentType.includes('mpegurl')
        || result.data.subarray(0, 7).toString('ascii') === '#EXTM3U';
      this.headersFor(res, isPlaylist ? 'application/vnd.apple.mpegurl' : (contentType || 'application/octet-stream'));
      res.setHeader('Cache-Control', 'no-cache');
      res.setHeader('Access-Control-Allow-Origin', '*');
      if (isPlaylist) {
        const body = this.rewritePlaylist(result.data.toString('utf8'), result.finalUrl);
        res.setHeader('Content-Length', Buffer.byteLength(body));
        res.writeHead(200);
        res.end(body);
        return;
      }
      const range = result.headers['content-range'];
      if (range) res.setHeader('Content-Range', range);
      if (result.headers['content-length']) res.setHeader('Content-Length', result.headers['content-length']);
      res.writeHead(result.status || 200);
      res.end(result.data);
    } catch (error) {
      this.log(`HLS proxy failed for ${target}: ${error.message}`);
      if (!res.headersSent) {
        this.headersFor(res, 'text/plain; charset=utf-8');
        res.writeHead(502);
      }
      res.end('HLS request failed');
    }
  }

  rewritePlaylist(text, baseUrl) {
    const proxify = (raw) => {
      const value = String(raw || '').trim();
      if (!value) return value;
      let absolute;
      try {
        absolute = new URL(value, baseUrl);
      } catch {
        return value;
      }
      if (absolute.protocol !== 'https:') return value;
      return `/hls?u=${encodeURIComponent(absolute.toString())}`;
    };
    const lines = text.split(/\r?\n/);
    const output = [];
    for (let line of lines) {
      const trimmed = line.trim();
      if (!trimmed) {
        output.push(line);
        continue;
      }
      if (trimmed.startsWith('#')) {
        line = line.replace(/URI="([^"]*)"/g, (match, uri) => `URI="${proxify(uri)}"`);
        output.push(line);
        continue;
      }
      output.push(proxify(trimmed));
    }
    return output.join('\n');
  }
}

module.exports = { MediaServer };
