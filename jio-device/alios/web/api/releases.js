'use strict';

const crypto = require('node:crypto');
const { parseUpload } = require('../server/validation');
const { HttpError, authenticate, supabase, takeRateLimit, audit, signUpload, findStorageObject, parseBody, sendError, methodNotAllowed } = require('../server/supabase');

const PUBLIC_FIELDS = 'id,version_code,version_name,sha256,size_bytes,min_api,status,created_at';
const RELEASE_FIELDS = 'id,owner_id,storage_path,idempotency_key,version_code,version_name,sha256,size_bytes,min_api,status';

async function list(req, res) {
  const { user } = await authenticate(req);
  await takeRateLimit(user.id, 'release-list', 60, 60);
  const rows = await supabase(`/rest/v1/alios_apk_releases?owner_id=eq.${user.id}&select=${PUBLIC_FIELDS}&order=version_code.desc`);
  return res.status(200).json({ releases: rows || [] });
}

function matchesInput(release, input) {
  return release.version_code === input.version_code && release.version_name === input.version_name
    && release.sha256 === input.sha256 && Number(release.size_bytes) === input.size_bytes
    && release.min_api === input.min_api;
}

async function uploadUrl(req, res) {
  const { env, user } = await authenticate(req);
  const body = parseBody(req);
  if (body.action !== 'upload_url') throw new HttpError(400, 'Action is not allowed.');
  const input = parseUpload(body);
  await takeRateLimit(user.id, 'release-upload', 5, 60);
  const query = `owner_id=eq.${user.id}&idempotency_key=eq.${input.idempotency_key}&select=${RELEASE_FIELDS}`;
  let rows = await supabase(`/rest/v1/alios_apk_releases?${query}`);
  let release = Array.isArray(rows) ? rows[0] : null;
  if (release) {
    if (!matchesInput(release, input)) throw new HttpError(409, 'That idempotency key was already used for a different APK.');
    if (release.status !== 'pending') throw new HttpError(409, 'This upload request is no longer pending.');
  } else {
    const path = `${user.id}/${crypto.randomUUID()}.apk`;
    try {
      rows = await supabase('/rest/v1/alios_apk_releases', {
        method: 'POST', prefer: 'return=representation',
        body: [{
          owner_id: user.id, storage_path: path, idempotency_key: input.idempotency_key,
          version_code: input.version_code, version_name: input.version_name, sha256: input.sha256,
          size_bytes: input.size_bytes, min_api: input.min_api, status: 'pending'
        }]
      });
      release = Array.isArray(rows) ? rows[0] : null;
    } catch (error) {
      // A simultaneous retry can win the unique idempotency constraint. Re-read that row.
      rows = await supabase(`/rest/v1/alios_apk_releases?${query}`);
      release = Array.isArray(rows) ? rows[0] : null;
      if (!release) throw error;
      if (!matchesInput(release, input)) throw new HttpError(409, 'That idempotency key was already used for a different APK.');
    }
    if (!release) throw new HttpError(502, 'The upload record could not be created.');
  }

  const object = await findStorageObject(env.bucket, release.storage_path);
  const alreadyUploaded = Boolean(object);
  if (alreadyUploaded) {
    const actualSize = object.metadata ? Number(object.metadata.size) : NaN;
    if (!Number.isFinite(actualSize) || actualSize !== Number(release.size_bytes)) throw new HttpError(409, 'The stored APK size does not match its release record.');
  }
  await audit(user.id, alreadyUploaded ? 'apk.upload_retry_verified' : 'apk.upload_url_issued', 'apk_release', release.id, { version_code: input.version_code, size_bytes: input.size_bytes });
  const signed = alreadyUploaded ? { upload_url: null } : await signUpload(env.bucket, release.storage_path, false);
  return res.status(200).json({
    release: { id: release.id, version_code: release.version_code, version_name: release.version_name, size_bytes: Number(release.size_bytes), sha256: release.sha256, status: release.status },
    already_uploaded: alreadyUploaded,
    ...signed
  });
}

module.exports = async (req, res) => {
  res.setHeader('Cache-Control', 'no-store');
  res.setHeader('X-Content-Type-Options', 'nosniff');
  try {
    if (req.method === 'GET') return await list(req, res);
    if (req.method === 'POST') return await uploadUrl(req, res);
    return methodNotAllowed(res, 'GET, POST');
  } catch (error) { return sendError(res, error); }
};
