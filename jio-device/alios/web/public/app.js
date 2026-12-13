'use strict';

const $ = (selector) => document.querySelector(selector);
const state = { config: null, accessToken: sessionStorage.getItem('alios_access_token') || '' };
const status = $('#status');

function notice(message, kind = 'info') {
  status.textContent = message;
  status.dataset.kind = kind;
  status.hidden = false;
}

function clearNotice() { status.textContent = ''; status.hidden = true; }
function headers(json = false) {
  const out = {};
  if (json) out['Content-Type'] = 'application/json';
  if (state.accessToken) out.Authorization = `Bearer ${state.accessToken}`;
  return out;
}

async function api(path, options = {}) {
  const response = await fetch(path, { ...options, headers: { ...headers(Boolean(options.body)), ...(options.headers || {}) }, cache: 'no-store' });
  const data = await response.json().catch(() => ({}));
  if (!response.ok) throw new Error(data.error || 'The request could not be completed.');
  return data;
}

function setBusy(form, busy, label) {
  const button = form.querySelector('button[type=submit]');
  if (!button) return;
  if (!button.dataset.label) button.dataset.label = button.textContent;
  button.disabled = busy;
  button.textContent = busy ? label : button.dataset.label;
}

function takeCallbackToken() {
  const hash = new URLSearchParams(location.hash.slice(1));
  const token = hash.get('access_token');
  if (token) {
    state.accessToken = token;
    sessionStorage.setItem('alios_access_token', token);
    history.replaceState(null, '', location.pathname + location.search);
  }
  const error = hash.get('error_description');
  if (error) {
    history.replaceState(null, '', location.pathname + location.search);
    notice('The sign-in link could not be verified. Request a new link.', 'error');
  }
}

function showLogin() {
  $('#login-card').hidden = false;
  $('#library').hidden = true;
  $('#email').focus();
}

function showLibrary() {
  $('#login-card').hidden = true;
  $('#library').hidden = false;
}

async function sendLink(event) {
  event.preventDefault();
  const form = event.currentTarget;
  const email = new FormData(form).get('email').trim();
  setBusy(form, true, 'Sending link…');
  try {
    const redirect = `${location.origin}${location.pathname}`;
    const url = `${state.config.supabaseUrl}/auth/v1/otp?redirect_to=${encodeURIComponent(redirect)}`;
    const response = await fetch(url, {
      method: 'POST',
      headers: { apikey: state.config.anonKey, 'Content-Type': 'application/json' },
      body: JSON.stringify({ email, create_user: false })
    });
    if (!response.ok) throw new Error('Unable to send the sign-in link.');
    notice('If this email belongs to the configured owner, a one-time sign-in link is on its way.', 'success');
    form.reset();
  } catch (error) {
    notice(error.message || 'Unable to send the sign-in link.', 'error');
  } finally { setBusy(form, false); }
}

function formatBytes(value) {
  const size = Number(value);
  if (!Number.isFinite(size) || size < 0) return 'Unknown size';
  if (size < 1024 * 1024) return `${Math.max(1, Math.round(size / 1024))} KB`;
  return `${(size / (1024 * 1024)).toFixed(size >= 10 * 1024 * 1024 ? 0 : 1)} MB`;
}

function releaseCard(release) {
  const article = document.createElement('article');
  article.className = 'release';
  const head = document.createElement('div'); head.className = 'release-head';
  const info = document.createElement('div');
  const title = document.createElement('h3'); title.className = 'release-title';
  title.textContent = `AliOS ${release.version_name} · build ${release.version_code}`;
  const meta = document.createElement('p'); meta.className = 'release-meta';
  const date = release.created_at ? new Date(release.created_at).toLocaleDateString(undefined, { year: 'numeric', month: 'short', day: 'numeric' }) : 'Date unavailable';
  meta.textContent = `${release.status} · ${formatBytes(release.size_bytes)} · Android API ${release.min_api}+ · ${date}`;
  info.append(title, meta);
  const actions = document.createElement('div'); actions.className = 'release-actions';
  if (release.status === 'published') {
    const download = document.createElement('button'); download.type = 'button'; download.className = 'button primary'; download.textContent = 'Download APK'; download.dataset.action = 'download'; download.dataset.releaseId = release.id; actions.append(download);
    const revoke = document.createElement('button'); revoke.type = 'button'; revoke.className = 'button quiet'; revoke.textContent = 'Revoke'; revoke.dataset.action = 'revoke'; revoke.dataset.releaseId = release.id; actions.append(revoke);
  } else if (release.status === 'pending') {
    const publish = document.createElement('button'); publish.type = 'button'; publish.className = 'button primary'; publish.textContent = 'Publish'; publish.dataset.action = 'publish'; publish.dataset.releaseId = release.id; actions.append(publish);
    const revoke = document.createElement('button'); revoke.type = 'button'; revoke.className = 'button quiet'; revoke.textContent = 'Cancel'; revoke.dataset.action = 'revoke'; revoke.dataset.releaseId = release.id; actions.append(revoke);
  } else {
    const label = document.createElement('span'); label.className = 'pill'; label.textContent = 'Revoked'; actions.append(label);
  }
  head.append(info, actions);
  const hash = document.createElement('p'); hash.className = 'hash'; hash.textContent = `SHA-256  ${release.sha256}`;
  article.append(head, hash);
  return article;
}

async function loadReleases() {
  const data = await api('/api/releases');
  const list = $('#release-list');
  list.replaceChildren();
  if (!Array.isArray(data.releases) || data.releases.length === 0) {
    const empty = document.createElement('div'); empty.className = 'empty';
    empty.textContent = 'No releases yet. Add a signed APK to begin your private library.';
    list.append(empty); return;
  }
  for (const release of data.releases) list.append(releaseCard(release));
}

function idempotencyKey(action, releaseId) {
  const slot = `alios_pending_command_${action}_${releaseId}`;
  try {
    const current = JSON.parse(sessionStorage.getItem(slot) || 'null');
    if (current && current.action === action && current.release_id === releaseId && current.key) return current.key;
  } catch (_) { }
  const key = crypto.randomUUID();
  sessionStorage.setItem(slot, JSON.stringify({ action, release_id: releaseId, key }));
  return key;
}

async function runCommand(action, releaseId) {
  const slot = `alios_pending_command_${action}_${releaseId}`;
  const key = idempotencyKey(action, releaseId);
  const issued = await api('/api/commands', {
    method: 'POST', body: JSON.stringify({ action, release_id: releaseId, idempotency_key: key })
  });
  const commandId = issued.command && issued.command.id;
  if (!commandId) throw new Error('The command could not be prepared.');
  try {
    const completed = await api('/api/commands/execute', { method: 'POST', body: JSON.stringify({ command_id: commandId }) });
    sessionStorage.removeItem(slot);
    return completed.command;
  } catch (error) {
    if (/expired/i.test(error.message)) sessionStorage.removeItem(slot);
    throw error;
  }
}

async function downloadRelease(releaseId) {
  const data = await api(`/api/download?id=${encodeURIComponent(releaseId)}`);
  const target = new URL(data.url);
  if (!state.config || target.origin !== new URL(state.config.supabaseUrl).origin || data.expires_in !== 60) throw new Error('The download link was not valid.');
  location.assign(target.href);
}

async function doAction(action, releaseId) {
  if (action === 'download') return downloadRelease(releaseId);
  const verb = action === 'publish' ? 'publish this APK' : 'revoke this release';
  if (!window.confirm(`Are you sure you want to ${verb}? The command expires after 60 seconds.`)) return;
  await runCommand(action === 'publish' ? 'publish_release' : 'revoke_release', releaseId);
  await loadReleases();
  notice(action === 'publish' ? 'Release published.' : 'Release revoked. Its signed download links can no longer be created.', 'success');
}

async function hashFile(file) {
  if (!globalThis.crypto || !crypto.subtle || !crypto.randomUUID) throw new Error('This browser needs HTTPS and Web Crypto to upload.');
  const digest = await crypto.subtle.digest('SHA-256', await file.arrayBuffer());
  return Array.from(new Uint8Array(digest), (byte) => byte.toString(16).padStart(2, '0')).join('');
}

function uploadRequestKey(file, sha256, versionCode, versionName, minApi) {
  const slot = 'alios_pending_upload';
  try {
    const prior = JSON.parse(sessionStorage.getItem(slot) || 'null');
    if (prior && prior.sha256 === sha256 && prior.size === file.size && prior.name === file.name && prior.version_code === versionCode && prior.version_name === versionName && prior.min_api === minApi && prior.key) return prior.key;
  } catch (_) { }
  const key = crypto.randomUUID();
  sessionStorage.setItem(slot, JSON.stringify({ sha256, size: file.size, name: file.name, version_code: versionCode, version_name: versionName, min_api: minApi, key }));
  return key;
}

function uploadWithProgress(url, file, form) {
  return new Promise((resolve, reject) => {
    const xhr = new XMLHttpRequest();
    xhr.open('PUT', url, true);
    xhr.setRequestHeader('Content-Type', 'application/vnd.android.package-archive');
    xhr.setRequestHeader('x-upsert', 'false');
    xhr.upload.addEventListener('progress', (event) => {
      if (!event.lengthComputable || event.total <= 0) return;
      const percent = Math.min(100, Math.floor(event.loaded * 100 / event.total));
      const sent = (event.loaded / (1024 * 1024)).toFixed(1);
      const total = (event.total / (1024 * 1024)).toFixed(1);
      setBusy(form, true, `Uploading ${percent}% (${sent}/${total} MiB)`);
    });
    xhr.addEventListener('load', () => {
      if (xhr.status >= 200 && xhr.status < 300) resolve();
      else reject(new Error('The direct storage upload failed. The pending release can be retried from this page.'));
    });
    xhr.addEventListener('error', () => reject(new Error('The direct storage upload failed. Check the connection and retry.')));
    xhr.addEventListener('timeout', () => reject(new Error('The direct storage upload timed out. The pending release can be retried from this page.')));
    xhr.timeout = 300000;
    xhr.send(file);
  });
}

async function uploadRelease(event) {
  event.preventDefault();
  const form = event.currentTarget;
  const file = $('#apk-file').files[0];
  if (!file) return notice('Choose a signed APK first.', 'error');
  if (!file.name.toLowerCase().endsWith('.apk')) return notice('Choose a file with the .apk extension.', 'error');
  if (file.size > 250 * 1024 * 1024 || file.size < 1024) return notice('APK size must be between 1 KiB and 250 MiB.', 'error');
  if (!$('#confirm-signed').checked) return notice('Confirm the APK signing key before upload.', 'error');
  setBusy(form, true, 'Preparing…');
  try {
    const digest = await hashFile(file);
    notice('Creating a private upload link…');
    const versionCode = Number($('#version-code').value);
    const versionName = $('#version-name').value.trim();
    const minApi = Number($('#min-api').value);
    const idKey = uploadRequestKey(file, digest, versionCode, versionName, minApi);
    const created = await api('/api/releases', {
      method: 'POST', body: JSON.stringify({
        action: 'upload_url',
        version_code: versionCode,
        version_name: versionName,
        min_api: minApi,
        size_bytes: file.size,
        sha256: digest,
        idempotency_key: idKey
      })
    });
    if (!created.already_uploaded) {
      const upload = new URL(created.upload_url);
      if (upload.origin !== new URL(state.config.supabaseUrl).origin) throw new Error('Storage returned an unexpected upload host.');
      setBusy(form, true, 'Uploading directly…');
      await uploadWithProgress(upload.href, file, form);
    }
    setBusy(form, true, 'Publishing…');
    await runCommand('publish_release', created.release.id);
    sessionStorage.removeItem('alios_pending_upload');
    form.reset();
    $('#version-name').value = '0.9.0';
    $('#version-code').value = '10';
    $('#min-api').value = '23';
    await loadReleases();
    notice('The signed APK was uploaded directly and published.', 'success');
  } catch (error) {
    notice(error.message || 'The APK could not be uploaded.', 'error');
    try { await loadReleases(); } catch (_) { }
  } finally { setBusy(form, false); }
}

async function start() {
  takeCallbackToken();
  $('#login-form').addEventListener('submit', sendLink);
  $('#upload-form').addEventListener('submit', uploadRelease);
  $('#signout').addEventListener('click', async () => {
    const token = state.accessToken;
    try {
      if (token && state.config) await fetch(`${state.config.supabaseUrl}/auth/v1/logout`, {
        method: 'POST', headers: { apikey: state.config.anonKey, Authorization: `Bearer ${token}` }
      });
    } catch (_) { }
    state.accessToken = '';
    sessionStorage.removeItem('alios_access_token');
    sessionStorage.removeItem('alios_pending_upload');
    for (const key of Object.keys(sessionStorage)) if (key.startsWith('alios_pending_command_')) sessionStorage.removeItem(key);
    clearNotice(); showLogin();
  });
  $('#release-list').addEventListener('click', async (event) => {
    const button = event.target.closest('button[data-action]');
    if (!button) return;
    button.disabled = true;
    try { await doAction(button.dataset.action, button.dataset.releaseId); }
    catch (error) { notice(error.message || 'The action could not be completed.', 'error'); }
    finally { button.disabled = false; }
  });

  const config = await fetch('/api/config', { cache: 'no-store' }).then((response) => response.json()).catch(() => ({ configured: false }));
  if (!config.configured) {
    notice('Private storage is not configured yet. Complete the owner-side Vercel and Supabase setup before sign-in.', 'error');
    showLogin(); $('#login-form').hidden = true; return;
  }
  state.config = config;
  if (state.accessToken) {
    try { await loadReleases(); showLibrary(); clearNotice(); }
    catch (error) {
      state.accessToken = ''; sessionStorage.removeItem('alios_access_token');
      showLogin(); notice(error.message || 'Sign in again to continue.', 'error');
    }
  } else showLogin();
}

start().catch((error) => notice(error.message || 'AliOS Library could not start.', 'error'));
