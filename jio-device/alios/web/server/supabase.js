'use strict';

const crypto = require('node:crypto');

class HttpError extends Error {
  constructor(status, message) { super(message); this.status = status; }
}

function config() {
  const rawUrl = process.env.SUPABASE_URL || '';
  const anonKey = process.env.SUPABASE_ANON_KEY || '';
  const serviceKey = process.env.SUPABASE_SERVICE_ROLE_KEY || '';
  const ownerId = process.env.ALIOS_OWNER_USER_ID || '';
  let url;
  try { url = new URL(rawUrl); } catch (_) { throw new HttpError(503, 'Cloud storage is not configured.'); }
  if (url.protocol !== 'https:' || !url.hostname.endsWith('.supabase.co') || url.port || url.pathname !== '/' || url.search || url.hash || url.username || url.password || !anonKey || !serviceKey || !/^[0-9a-f]{8}-[0-9a-f]{4}-[1-8][0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$/i.test(ownerId)) throw new HttpError(503, 'Cloud storage is not configured.');
  const bucket = process.env.ALIOS_STORAGE_BUCKET || 'alios-apks';
  if (!/^[a-z0-9][a-z0-9_-]{1,62}$/.test(bucket)) throw new HttpError(503, 'Cloud storage is not configured.');
  return { base: url.origin, anonKey, serviceKey, ownerId, bucket };
}

async function request(url, options) {
  const controller = new AbortController();
  const timer = setTimeout(() => controller.abort(), 10000);
  try {
    return await fetch(url, { ...options, signal: controller.signal });
  } catch (_) {
    throw new HttpError(502, 'The cloud service could not be reached.');
  } finally {
    clearTimeout(timer);
  }
}

async function decode(response) {
  const text = await response.text();
  let data = null;
  if (text) { try { data = JSON.parse(text); } catch (_) { data = null; } }
  if (!response.ok) {
    const limited = response.status === 429 || /rate limit/i.test((data && (data.message || data.msg || data.error_description)) || '');
    const status = limited ? 429 : response.status >= 500 ? 502 : 400;
    const message = limited ? 'Too many requests. Please try again shortly.' : response.status === 404 ? 'Requested cloud item was not found.' : 'The cloud service rejected the request.';
    throw new HttpError(status, message);
  }
  return data;
}

async function authenticate(req) {
  const env = config();
  const header = req.headers.authorization || '';
  const match = /^Bearer\s+([^\s]+)$/i.exec(header);
  if (!match) throw new HttpError(401, 'Sign in to continue.');
  const response = await request(`${env.base}/auth/v1/user`, {
    method: 'GET',
    headers: { apikey: env.anonKey, Authorization: `Bearer ${match[1]}` }
  });
  if (!response.ok) throw new HttpError(401, 'Your session has expired. Sign in again.');
  const user = await response.json().catch(() => null);
  if (!user || user.id !== env.ownerId) throw new HttpError(403, 'This account is not authorized for AliOS.');
  return { env, user };
}

function authenticateDevice(req) {
  const env = config();
  const configured = process.env.ALIOS_TV_DEVICE_TOKEN || '';
  const match = /^Bearer\s+([^\s]+)$/i.exec(req.headers.authorization || '');
  if (configured.length < 32) throw new HttpError(503, 'TV catalog sync is not configured.');
  if (!match) throw new HttpError(401, 'TV device token is required.');
  const expected = Buffer.from(configured, 'utf8');
  const supplied = Buffer.from(match[1], 'utf8');
  if (expected.length !== supplied.length || !crypto.timingSafeEqual(expected, supplied))
    throw new HttpError(401, 'TV device token was rejected.');
  return env;
}

async function supabase(path, options = {}) {
  const env = config();
  const response = await request(`${env.base}${path}`, {
    method: options.method || 'GET',
    headers: {
      apikey: env.serviceKey,
      Authorization: `Bearer ${env.serviceKey}`,
      ...(options.body === undefined ? {} : { 'Content-Type': 'application/json' }),
      ...(options.prefer ? { Prefer: options.prefer } : {}),
      ...(options.headers || {})
    },
    body: options.body === undefined ? undefined : JSON.stringify(options.body)
  });
  return decode(response);
}

async function takeRateLimit(ownerId, bucket, limit, windowSeconds) {
  const result = await supabase('/rest/v1/rpc/alios_take_rate_limit', {
    method: 'POST', body: { p_owner_id: ownerId, p_bucket: bucket, p_limit: limit, p_window_seconds: windowSeconds }
  });
  if (result !== true) throw new HttpError(429, 'Too many requests. Please try again shortly.');
}

async function audit(ownerId, action, subjectType, subjectId, details = {}) {
  await supabase('/rest/v1/alios_audit_log', {
    method: 'POST',
    prefer: 'return=minimal',
    body: { owner_id: ownerId, action, subject_type: subjectType, subject_id: subjectId || null, details }
  });
}

async function signDownload(bucket, path, expiresIn = 60) {
  const result = await supabase(`/storage/v1/object/sign/${encodeURIComponent(bucket)}/${path.split('/').map(encodeURIComponent).join('/')}`, {
    method: 'POST', body: { expiresIn }
  });
  const signed = result && (result.signedURL || result.signedUrl || result.url);
  if (typeof signed !== 'string') throw new HttpError(502, 'Could not create a download link.');
  if (/^https:\/\//i.test(signed)) return signed;
  if (signed.startsWith('/storage/v1/')) return `${config().base}${signed}`;
  const relative = signed.startsWith('/') ? signed : `/${signed}`;
  return `${config().base}/storage/v1${relative}`;
}

async function signUpload(bucket, path, upsert = false) {
  const encodedPath = path.split('/').map(encodeURIComponent).join('/');
  const result = await supabase(`/storage/v1/object/upload/sign/${encodeURIComponent(bucket)}/${encodedPath}`, {
    method: 'POST', body: { upsert }
  });
  const token = result && result.token;
  if (typeof token !== 'string' || !token) throw new HttpError(502, 'Could not create an upload link.');
  const uploadUrl = `${config().base}/storage/v1/object/upload/sign/${encodeURIComponent(bucket)}/${encodedPath}?token=${encodeURIComponent(token)}`;
  return { upload_url: uploadUrl };
}

async function findStorageObject(bucket, path) {
  const parts = path.split('/');
  const prefix = parts.slice(0, -1).join('/');
  const name = parts[parts.length - 1];
  const rows = await supabase(`/storage/v1/object/list/${encodeURIComponent(bucket)}`, {
    method: 'POST', body: { prefix, search: name, limit: 10, offset: 0, sortBy: { column: 'name', order: 'asc' } }
  });
  if (!Array.isArray(rows)) return null;
  return rows.find((row) => row && (row.name === name || row.name === path)) || null;
}

function parseBody(req, maxBytes = 16384) {
  const length = Number(req.headers['content-length'] || 0);
  if (Number.isFinite(length) && length > maxBytes) throw new HttpError(413, 'Request body is too large.');
  if (req.body && typeof req.body === 'object' && !Buffer.isBuffer(req.body)) {
    if (Buffer.byteLength(JSON.stringify(req.body)) > maxBytes) throw new HttpError(413, 'Request body is too large.');
    return req.body;
  }
  const raw = Buffer.isBuffer(req.body) ? req.body.toString('utf8') : typeof req.body === 'string' ? req.body : '';
  if (!raw || Buffer.byteLength(raw) > maxBytes) throw new HttpError(400, 'Invalid request body.');
  try { return JSON.parse(raw); } catch (_) { throw new HttpError(400, 'Invalid JSON.'); }
}

function sendError(res, error) {
  const status = error instanceof HttpError ? error.status : 500;
  if (status === 500) console.error('AliOS API failure', error && error.message);
  if (res.headersSent) return res.end();
  res.status(status).json({ error: status === 500 ? 'The request could not be completed.' : error.message });
}

function methodNotAllowed(res, allow) {
  res.setHeader('Allow', allow);
  res.status(405).json({ error: 'Method not allowed.' });
}

module.exports = { HttpError, config, authenticate, authenticateDevice, supabase, takeRateLimit, audit, signDownload, signUpload, findStorageObject, parseBody, sendError, methodNotAllowed };
