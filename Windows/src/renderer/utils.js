export const clamp = (value, min, max) => Math.min(max, Math.max(min, value));

export function escapeHTML(value) {
  return String(value ?? '')
    .replaceAll('&', '&amp;')
    .replaceAll('<', '&lt;')
    .replaceAll('>', '&gt;')
    .replaceAll('"', '&quot;')
    .replaceAll("'", '&#39;');
}

export const escapeAttr = escapeHTML;

export function formatTime(seconds) {
  if (!Number.isFinite(seconds) || seconds <= 0) return '0:00';
  const value = Math.max(0, Math.floor(seconds));
  return `${Math.floor(value / 60)}:${String(value % 60).padStart(2, '0')}`;
}

export function durationText(seconds) {
  if (!Number.isFinite(seconds) || seconds <= 0) return '--:--';
  const value = Math.floor(seconds);
  return `${Math.floor(value / 60)}:${String(value % 60).padStart(2, '0')}`;
}

export function fold(value) {
  return String(value ?? '')
    .normalize('NFD')
    .replace(/[\u0300-\u036f]/g, '')
    .toLowerCase();
}

export function splitName(name) {
  const index = name.indexOf(' - ');
  if (index > 0) {
    const artist = name.slice(0, index).trim();
    const title = name.slice(index + 3).trim();
    if (artist && title) return { title, artist };
  }
  return { title: name, artist: 'Unknown' };
}

export function debounce(fn, delay) {
  let timer = null;
  let args = null;
  const wrapped = (...nextArgs) => {
    args = nextArgs;
    if (timer) clearTimeout(timer);
    timer = setTimeout(() => {
      timer = null;
      fn(...args);
    }, delay);
  };
  wrapped.cancel = () => {
    if (timer) clearTimeout(timer);
    timer = null;
  };
  wrapped.flush = () => {
    if (timer) {
      clearTimeout(timer);
      timer = null;
      fn(...args);
    }
  };
  return wrapped;
}

export function throttle(fn, delay) {
  let last = 0;
  let timer = null;
  let args = null;
  return (...nextArgs) => {
    args = nextArgs;
    const now = Date.now();
    const remaining = delay - (now - last);
    if (remaining <= 0) {
      last = now;
      fn(...args);
    } else if (!timer) {
      timer = setTimeout(() => {
        timer = null;
        last = Date.now();
        fn(...args);
      }, remaining);
    }
  };
}

export function mediaUrl(mediaBase, filePath) {
  return `${mediaBase}/media?p=${encodeURIComponent(filePath)}`;
}

export function artworkUrl(mediaBase, hash) {
  if (!hash) return null;
  return `${mediaBase}/artwork/${hash}`;
}

export function absoluteServerUrl(mediaBase, pathValue) {
  if (!pathValue) return null;
  if (/^https?:/i.test(pathValue)) return pathValue;
  return `${mediaBase}${pathValue.startsWith('/') ? '' : '/'}${pathValue}`;
}

export function initials(value) {
  const words = String(value || '').trim().split(/\s+/).filter(Boolean);
  if (!words.length) return '?';
  return (words[0][0] + (words[1]?.[0] || '')).toUpperCase();
}

export function uid() {
  if (globalThis.crypto?.randomUUID) return globalThis.crypto.randomUUID();
  return 'id-' + Math.random().toString(36).slice(2) + Date.now().toString(36);
}

export function tidyText(value) {
  return String(value ?? '').replace(/\s+/g, ' ').trim();
}

export function encodeTrackPaths(paths) {
  try {
    const bytes = new TextEncoder().encode(JSON.stringify(paths));
    let binary = '';
    for (const byte of bytes) binary += String.fromCharCode(byte);
    return `fader-tracks:${btoa(binary)}`;
  } catch {
    return `fader-tracks:${btoa('[]')}`;
  }
}

export function decodeTrackPaths(text) {
  const value = String(text || '');
  if (!value.startsWith('fader-tracks:')) return null;
  try {
    const binary = atob(value.slice('fader-tracks:'.length));
    const bytes = Uint8Array.from(binary, (char) => char.charCodeAt(0));
    const parsed = JSON.parse(new TextDecoder().decode(bytes));
    return Array.isArray(parsed) ? parsed.filter((item) => typeof item === 'string') : null;
  } catch {
    return null;
  }
}

export function formatCount(count, singular, plural = `${singular}s`) {
  return `${count} ${count === 1 ? singular : plural}`;
}

export function regionFlag(code) {
  const upper = String(code || '').toUpperCase();
  if (upper.length !== 2) return '🌐';
  const base = 127397;
  try {
    return String.fromCodePoint(base + upper.charCodeAt(0), base + upper.charCodeAt(1));
  } catch {
    return '🌐';
  }
}

export function compareText(a, b) {
  return String(a).localeCompare(String(b), 'en', { sensitivity: 'base', numeric: true });
}
