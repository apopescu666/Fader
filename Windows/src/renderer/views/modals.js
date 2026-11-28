'use strict';

import { icon } from '../icons.js';
import { escapeHTML as esc } from '../utils.js';

function backdrop(content, extraClass = '') {
  return `<div class="modal-backdrop" data-action="modal-backdrop">
    <div class="sheet ${extraClass}" role="dialog" aria-modal="true">${content}</div>
  </div>`;
}

export function renderModal(app) {
  const root = document.getElementById('modal-root');
  const modal = app.state.modal;
  if (!modal) {
    root.innerHTML = '';
    return;
  }
  let html = '';
  switch (modal.type) {
    case 'appearance':
      html = appearanceModal(app, modal);
      break;
    case 'station-editor':
      html = stationEditorModal(app, modal);
      break;
    case 'playlist-name':
      html = playlistNameModal(modal);
      break;
    case 'queue-transfer':
      html = queueTransferModal(modal);
      break;
    case 'confirm':
      html = confirmModal(modal);
      break;
    case 'reduction':
      html = reductionModal(modal);
      break;
    case 'about':
      html = aboutModal();
      break;
    default:
      html = '';
  }
  root.innerHTML = html;
  app.bindModal(modal);
}

function header(title, iconName) {
  return `<div class="sheet-header">${icon(iconName, 17)}<h2>${esc(title)}</h2><span class="spacer"></span></div>`;
}

function appearanceModal(app, modal) {
  const mode = app.state.settings['Fader.appearance.mode'] || 'system';
  const option = (value, title, subtitle, iconName) => `
    <button class="theme-option ${mode === value ? 'selected' : ''}" data-action="set-theme" data-theme="${value}">
      <span class="theme-icon">${icon(iconName, 25)}</span>
      <span class="theme-title">${title}</span>
      <span class="theme-sub">${subtitle}</span>
    </button>`;
  return backdrop(`
    <div class="appearance-head">
      <div class="appearance-icon">${icon('slider', 23)}</div>
      <div>
        <h2>Appearance</h2>
        <div class="sub">Make Fader feel at home on Windows</div>
      </div>
      <span class="spacer"></span>
      <button class="icon-button" data-action="close-modal" title="Close">${icon('xmark', 15)}</button>
    </div>
    <div class="section-label">Theme</div>
    <div class="theme-grid">
      ${option('system', 'System', 'Follow Windows', 'monitor')}
      ${option('light', 'Light', 'Bright & clean', 'sun')}
      ${option('dark', 'Dark', 'Easy on the eyes', 'moon')}
    </div>
    <div style="height:1px;background:var(--separator);margin:2px 0 16px"></div>
    <div class="section-label">Accent color</div>
    <div class="accent-note">${icon('slider', 15)} Uses the Windows accent color</div>
    <div class="accent-help">Fader follows your Windows personalization color automatically. Change it in Settings → Personalization → Colors.</div>
    <div class="reset-row">
      <span class="spacer"></span>
      <button class="button small" data-action="reset-appearance">Reset to System Defaults</button>
    </div>
  `, 'wide');
}

function stationEditorModal(app, modal) {
  const station = modal.station;
  const values = modal.values;
  const editing = Boolean(station);
  const urlValid = !values.url || /^https:\/\/[^\s]+$/i.test(values.url.trim());
  const logoValid = !values.logo || /^https:\/\/[^\s]+$/i.test(values.logo.trim());
  const canSave = values.name.trim() && urlValid && logoValid;
  return backdrop(`
    <div class="sheet-header">${icon('radioWaves', 18)}<h2>${editing ? 'Edit Station' : 'Add Station'}</h2><span class="spacer"></span></div>
    <div class="field">
      <label class="field-label">Station name</label>
      <input type="text" data-modal-field="name" value="${esc(values.name)}" placeholder="Radio station" autofocus>
    </div>
    <div class="field">
      <label class="field-label">Stream URL (HTTPS only)</label>
      <input type="url" class="mono" data-modal-field="url" value="${esc(values.url)}" placeholder="https://example.com/stream.mp3">
      ${values.url && !urlValid ? '<span class="field-error">Enter a valid HTTPS stream URL.</span>' : ''}
      <div class="test-row">
        <button class="button small" data-action="test-stream" ${urlValid && values.url ? '' : 'disabled'}>${modal.testing ? 'Checking…' : 'Check Stream'}</button>
        ${modal.testResult ? `<span class="test-result ${modal.testOK ? 'ok' : 'warn'}">${esc(modal.testResult)}</span>` : ''}
      </div>
    </div>
    <div class="field-row">
      <div class="field">
        <label class="field-label">Country (optional)</label>
        <input type="text" data-modal-field="country" value="${esc(values.country)}" placeholder="Country">
      </div>
      <div class="field">
        <label class="field-label">Genre (optional)</label>
        <input type="text" data-modal-field="genre" value="${esc(values.genre)}" placeholder="jazz, lounge">
      </div>
    </div>
    <div class="field">
      <label class="field-label">Logo URL (optional, HTTPS only)</label>
      <input type="url" class="mono" data-modal-field="logo" value="${esc(values.logo)}" placeholder="https://example.com/logo.png">
      ${values.logo && !logoValid ? '<span class="field-error">Logos must use HTTPS.</span>' : ''}
    </div>
    <div class="field">
      <label class="field-label">Notes (optional)</label>
      <input type="text" data-modal-field="notes" value="${esc(values.notes)}" placeholder="Anything worth remembering">
    </div>
    ${modal.error ? `<div class="field-error" style="margin-bottom:8px">${esc(modal.error)}</div>` : ''}
    <div class="sheet-footer">
      <span class="sheet-note">Radio keeps its own list; nothing is added to the music library.</span>
      <span class="spacer"></span>
      <button class="button" data-action="close-modal">Cancel</button>
      <button class="button primary" data-action="save-station" ${canSave ? '' : 'disabled'}>${editing ? 'Save Changes' : 'Add Station'}</button>
    </div>
  `);
}

function playlistNameModal(modal) {
  return backdrop(`
    ${header(modal.editing ? 'Rename Playlist' : 'New Playlist', 'musicNoteList')}
    <p>Choose a name for your playlist.</p>
    <div class="field">
      <label class="field-label">Playlist name</label>
      <input type="text" data-modal-field="name" value="${esc(modal.name || '')}" placeholder="Playlist name" autofocus>
    </div>
    ${modal.error ? `<div class="field-error">${esc(modal.error)}</div>` : ''}
    <div class="modal-buttons">
      <button class="button" data-action="close-modal">Cancel</button>
      <button class="button primary" data-action="save-playlist-name">Save</button>
    </div>
  `, 'narrow');
}

function queueTransferModal(modal) {
  return backdrop(`
    ${header('Add to Current Queue', 'musicNoteList')}
    <p class="queue-transfer-detail">${esc(modal.detail)}</p>
    <p>Add these ${modal.count} tracks (including the currently playing song) to the existing queue, replace the queue with this new list, or cancel without changing the saved queue. Finder playback continues. Music files will not be deleted.</p>
    <div class="modal-buttons" style="flex-wrap:wrap">
      <button class="button" data-action="transfer-cancel">Cancel</button>
      <span class="spacer" style="flex:1"></span>
      <button class="button" data-action="transfer-replace">Replace Queue</button>
      <button class="button primary" data-action="transfer-append">Add to Current Queue</button>
    </div>
  `, 'wide');
}

function confirmModal(modal) {
  return backdrop(`
    ${header(modal.title || 'Confirm', modal.icon || 'warning')}
    <p>${esc(modal.message || '')}</p>
    ${modal.detail ? `<p style="margin-top:-4px">${esc(modal.detail)}</p>` : ''}
    <div class="modal-buttons">
      <button class="button" data-action="close-modal">${esc(modal.cancelLabel || 'Cancel')}</button>
      <button class="button ${modal.danger ? 'danger' : 'primary'}" data-action="confirm-modal">${esc(modal.confirmLabel || 'OK')}</button>
    </div>
  `, 'narrow');
}

function reductionModal(modal) {
  const warn = modal.previousCount >= 20 && modal.count < modal.previousCount * 0.8;
  return backdrop(`
    ${header('Full Rescan: fewer songs found', 'warning')}
    <p>Folder: <strong>${esc(modal.folderName)}</strong></p>
    <p>Previously: ${modal.previousCount} songs<br>Now: ${modal.count} songs<br>Missing: ${modal.missing} songs</p>
    ${warn ? `<p style="color:var(--danger)">WARNING: More than 20% of the songs are missing. Verify that the folder and network connection are complete.</p>` : ''}
    <p>Apply this change to the Fader library? Original audio files will not be deleted.</p>
    <div class="modal-buttons">
      <button class="button" data-action="close-modal">Cancel</button>
      <button class="button danger" data-action="confirm-reduction">Apply Changes</button>
    </div>
  `, 'narrow');
}

function aboutModal() {
  return backdrop(`
    <div style="display:flex;align-items:center;gap:14px;margin-bottom:12px">
      <div style="width:54px;height:54px;border-radius:13px;overflow:hidden;box-shadow:var(--shadow-card)">
        <img src="assets/RadioFallback.png" alt="" style="width:100%;height:100%;object-fit:cover">
      </div>
      <div><h2 style="margin:0">Fader</h2><div style="font-size:11.5px;color:var(--secondary)">Version 2.0 · Build 78 · Windows</div></div>
    </div>
    <p>Local music library and live radio, with crossfade, smart refresh, playlists, favorites and full Radio Browser discovery.</p>
    <p>MIT License · © 2026 Andrei Serban</p>
    <div class="modal-buttons"><button class="button primary" data-action="close-modal">OK</button></div>
  `, 'narrow');
}
