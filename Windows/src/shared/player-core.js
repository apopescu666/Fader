'use strict';

/** Pure transformations shared by the UI and the tests. */

/**
 * FaderReorderEngine semantics: the slot belongs to the original array,
 * 0 = before first, ids.length = after last.
 */
function reorder(ids, sourceID, slot) {
  if (!Number.isInteger(slot) || slot < 0 || slot > ids.length) return null;
  const unique = new Set(ids);
  if (unique.size !== ids.length) return null;
  const sourceIndex = ids.indexOf(sourceID);
  if (sourceIndex < 0) return null;
  const result = [...ids];
  result.splice(sourceIndex, 1);
  const insertionIndex = slot - (sourceIndex < slot ? 1 : 0);
  if (insertionIndex < 0 || insertionIndex > result.length) return null;
  result.splice(insertionIndex, 0, sourceID);
  return result;
}

/** Fold/unfold case and diacritics for library search (SQLite parity). */
function fold(value) {
  return String(value ?? '')
    .normalize('NFD')
    .replace(/[\u0300-\u036f]/g, '')
    .toLowerCase();
}

function matchesTrack(track, query) {
  const q = fold(query).trim();
  if (!q) return true;
  return fold(`${track.title} ${track.artist} ${track.album}`).includes(q);
}

function splitName(name) {
  const index = name.indexOf(' - ');
  if (index > 0) {
    const artist = name.slice(0, index).trim();
    const title = name.slice(index + 3).trim();
    if (artist && title) return { title, artist };
  }
  return { title: name, artist: 'Unknown' };
}

function formatDuration(seconds) {
  if (!Number.isFinite(seconds) || seconds <= 0) return '0:00';
  const value = Math.floor(seconds);
  return `${Math.floor(value / 60)}:${String(value % 60).padStart(2, '0')}`;
}

/** Crossfade timing from Player.tick(). */
function shouldStartCrossfade({ duration, elapsed, crossfade, preRoll }) {
  if (preRoll || !(duration > 0)) return false;
  const remaining = duration - elapsed;
  if (crossfade > 0.05) return remaining <= crossfade && remaining > 0;
  return elapsed >= duration;
}

module.exports = {
  reorder,
  fold,
  matchesTrack,
  splitName,
  formatDuration,
  shouldStartCrossfade,
};
