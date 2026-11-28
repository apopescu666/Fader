'use strict';

const https = require('node:https');
const http = require('node:http');
const { USER_AGENT } = require('./constants');

const DEFAULT_TIMEOUT = 20_000;
const MAX_REDIRECTS = 6;

class HttpError extends Error {
  constructor(kind, message, detail = '') {
    super(message || kind);
    this.name = 'HttpError';
    this.kind = kind;
    this.detail = detail;
  }
}

function isSecure(url) {
  try {
    return new URL(url).protocol === 'https:';
  } catch {
    return false;
  }
}

function requestOptions(url, headers = {}, method = 'GET') {
  const parsed = new URL(url);
  return {
    protocol: parsed.protocol,
    hostname: parsed.hostname,
    port: parsed.port || 443,
    path: `${parsed.pathname}${parsed.search}`,
    method,
    headers: {
      'User-Agent': USER_AGENT,
      'Accept-Encoding': 'identity',
      ...headers,
    },
    servername: parsed.hostname,
  };
}

function mapError(error) {
  if (error instanceof HttpError) return error;
  const code = error?.code || '';
  if (code === 'ENOTFOUND' || code === 'EAI_AGAIN') {
    return new HttpError('offline', 'No internet connection.', error.message);
  }
  if (code === 'ECONNREFUSED' || code === 'ECONNRESET' || code === 'EHOSTUNREACH'
    || code === 'ENETUNREACH') {
    return new HttpError('unavailable', 'The station server is unavailable.', error.message);
  }
  if (code === 'ETIMEDOUT' || code === 'ABORT_ERR') {
    return new HttpError('timeout', 'The request timed out.', error.message);
  }
  if (code === 'CERT_HAS_EXPIRED' || code === 'UNABLE_TO_VERIFY_LEAF_SIGNATURE'
    || String(code).startsWith('ERR_TLS') || String(code).includes('CERT')) {
    return new HttpError('insecure', 'The secure connection could not be verified.', error.message);
  }
  return new HttpError('unavailable', 'The service could not be reached.', error.message || String(error));
}

/**
 * Buffer a bounded HTTPS response. Redirects are followed but an HTTPS→HTTP
 * downgrade is rejected, matching RadioURLPolicy.
 */
function requestBuffer(url, {
  timeout = DEFAULT_TIMEOUT,
  maxBytes = 2_000_000,
  headers = {},
  method = 'GET',
  signal = null,
  allowHttp = false,
} = {}) {
  return new Promise((resolve, reject) => {
    let settled = false;
    let request = null;
    let timer = null;
    const finish = (fn, value) => {
      if (settled) return;
      settled = true;
      if (timer) clearTimeout(timer);
      if (signal) signal.removeEventListener('abort', onAbort);
      fn(value);
    };
    const fail = (error) => finish(reject, mapError(error));
    const onAbort = () => {
      try { request?.destroy(); } catch { /* ignore */ }
      fail(new HttpError('canceled', 'Stopped.'));
    };

    const go = (current, redirects) => {
      let parsed;
      try {
        parsed = new URL(current);
      } catch {
        fail(new HttpError('client', 'Invalid URL.'));
        return;
      }
      if (parsed.protocol !== 'https:' && !(allowHttp && parsed.protocol === 'http:')) {
        fail(new HttpError('insecure', 'Only secure HTTPS streams are supported.'));
        return;
      }
      const transport = parsed.protocol === 'https:' ? https : http;
      const options = requestOptions(current, headers, method);
      if (parsed.protocol === 'http:') options.port = parsed.port || 80;
      request = transport.request(options, (response) => {
        const status = response.statusCode || 0;
        const location = response.headers.location;
        if ([301, 302, 303, 307, 308].includes(status) && location) {
          response.resume();
          if (redirects >= MAX_REDIRECTS) {
            fail(new HttpError('server', 'Too many redirects.'));
            return;
          }
          let next;
          try {
            next = new URL(location, current).toString();
          } catch {
            fail(new HttpError('server', 'Invalid redirect.'));
            return;
          }
          if (parsed.protocol === 'https:' && next.startsWith('http:')) {
            fail(new HttpError('insecure', 'The stream redirected to an insecure address.'));
            return;
          }
          go(next, redirects + 1);
          return;
        }
        const chunks = [];
        let total = 0;
        response.on('data', (chunk) => {
          total += chunk.length;
          if (total > maxBytes) {
            response.destroy();
            fail(new HttpError('tooLarge', 'The response is too large.'));
            return;
          }
          chunks.push(chunk);
        });
        response.on('end', () => {
          finish(resolve, {
            status,
            headers: response.headers,
            data: Buffer.concat(chunks),
            finalUrl: current,
          });
        });
        response.on('error', fail);
      });
      request.on('error', (error) => {
        if (signal?.aborted) return;
        fail(error);
      });
      request.setTimeout(timeout, () => {
        request.destroy();
        fail(new HttpError('timeout', 'The request timed out.'));
      });
      request.end();
    };

    if (signal) {
      if (signal.aborted) {
        fail(new HttpError('canceled', 'Stopped.'));
        return;
      }
      signal.addEventListener('abort', onAbort, { once: true });
    }
    timer = setTimeout(() => {
      try { request?.destroy(); } catch { /* ignore */ }
      fail(new HttpError('timeout', 'The request timed out.'));
    }, timeout + 1000);
    go(url, 0);
  });
}

/**
 * Open a streaming HTTPS response, following redirects. The caller owns the
 * returned IncomingMessage and must consume/resume it. The response is paused
 * when returned, so a radio stream can be prepared before an audio element is
 * attached.
 */
function openStream(url, {
  timeout = 15_000,
  headers = {},
  signal = null,
  method = 'GET',
} = {}) {
  return new Promise((resolve, reject) => {
    let settled = false;
    let request = null;
    const finish = (fn, value) => {
      if (settled) return;
      settled = true;
      if (signal) signal.removeEventListener('abort', onAbort);
      fn(value);
    };
    const fail = (error) => finish(reject, mapError(error));
    const onAbort = () => {
      try { request?.destroy(); } catch { /* ignore */ }
      fail(new HttpError('canceled', 'Stopped.'));
    };

    const go = (current, redirects) => {
      let parsed;
      try {
        parsed = new URL(current);
      } catch {
        fail(new HttpError('client', 'Invalid URL.'));
        return;
      }
      if (parsed.protocol !== 'https:') {
        fail(new HttpError('insecure', 'Insecure stream blocked.'));
        return;
      }
      const options = requestOptions(current, headers, method);
      request = https.request(options, (response) => {
        const status = response.statusCode || 0;
        const location = response.headers.location;
        if ([301, 302, 303, 307, 308].includes(status) && location) {
          response.resume();
          if (redirects >= MAX_REDIRECTS) {
            fail(new HttpError('server', 'Too many redirects.'));
            return;
          }
          let next;
          try {
            next = new URL(location, current).toString();
          } catch {
            fail(new HttpError('server', 'Invalid redirect.'));
            return;
          }
          if (next.startsWith('http:')) {
            fail(new HttpError('insecure', 'Insecure stream blocked.'));
            return;
          }
          go(next, redirects + 1);
          return;
        }
        response.pause();
        finish(resolve, { request, response, finalUrl: current, status });
      });
      request.on('error', (error) => {
        if (signal?.aborted) return;
        fail(error);
      });
      request.setTimeout(timeout, () => {
        request.destroy();
        fail(new HttpError('timeout', 'The station timed out.'));
      });
      request.end();
    };

    if (signal) {
      if (signal.aborted) {
        fail(new HttpError('canceled', 'Stopped.'));
        return;
      }
      signal.addEventListener('abort', onAbort, { once: true });
    }
    go(url, 0);
  });
}

/**
 * Read only status/headers/final URL and close the body. Used by "Check
 * Stream" and HTTP-only station promotion.
 */
function probeStream(url, { timeout = 3000 } = {}) {
  return new Promise((resolve) => {
    let settled = false;
    let request = null;
    const done = (result) => {
      if (settled) return;
      settled = true;
      try { request?.destroy(); } catch { /* ignore */ }
      resolve(result);
    };
    if (!isSecure(url)) {
      resolve({ ok: false, detail: 'Only HTTPS stream URLs are allowed' });
      return;
    }
    try {
      request = https.request(requestOptions(url, {
        Accept: '*/*',
        'Icy-MetaData': '1',
        Range: 'bytes=0-1023',
      }), (response) => {
        const status = response.statusCode || 0;
        const type = String(response.headers['content-type'] || '').toLowerCase();
        const base = type.split(';')[0].trim();
        const location = response.headers.location;
        if ([301, 302, 303, 307, 308].includes(status) && location) {
          done({ ok: false, detail: 'Stream redirect requires HTTPS verification' });
          return;
        }
        if (status < 200 || status >= 400) {
          done({ ok: false, detail: `Station returned HTTP ${status}` });
          return;
        }
        if (status >= 300) {
          done({ ok: false, detail: 'Stream requires an insecure redirect' });
          return;
        }
        const audio = !base || base.startsWith('audio/') || base.includes('ogg')
          || base.includes('mpegurl') || base.includes('mpeg');
        if (!audio) {
          done({ ok: false, detail: `Not an audio stream (${base})` });
          return;
        }
        done({
          ok: true,
          detail: base ? `Stream reachable (${base})` : 'Stream reachable',
          contentType: base,
        });
      });
      request.on('error', (error) => {
        const mapped = mapError(error);
        let detail = 'Station could not be reached';
        if (mapped.kind === 'timeout') detail = 'Connection timed out';
        done({ ok: false, detail });
      });
      request.setTimeout(timeout, () => {
        done({ ok: false, detail: 'Connection timed out' });
      });
      request.end();
    } catch {
      done({ ok: false, detail: 'Station could not be reached' });
    }
  });
}

module.exports = {
  HttpError,
  DEFAULT_TIMEOUT,
  requestBuffer,
  openStream,
  probeStream,
  mapError,
  isSecure,
};
