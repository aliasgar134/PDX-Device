'use strict';

const { requireUuid } = require('../server/validation');
const { HttpError, authenticate, supabase, takeRateLimit, audit, signDownload, sendError, methodNotAllowed } = require('../server/supabase');

module.exports = async (req, res) => {
  res.setHeader('Cache-Control', 'no-store');
  res.setHeader('X-Content-Type-Options', 'nosniff');
  if (req.method !== 'GET') return methodNotAllowed(res, 'GET');
  try {
    const { env, user } = await authenticate(req);
    const id = requireUuid(typeof req.query.id === 'string' ? req.query.id : '', 'release ID');
    await takeRateLimit(user.id, 'release-download', 30, 60);
    const rows = await supabase(`/rest/v1/alios_apk_releases?id=eq.${id}&owner_id=eq.${user.id}&status=eq.published&select=id,storage_path,version_code,version_name,sha256,size_bytes`);
    const release = Array.isArray(rows) ? rows[0] : null;
    if (!release) throw new HttpError(404, 'Published APK was not found.');
    await audit(user.id, 'apk.download_link_issued', 'apk_release', release.id, { version_code: release.version_code });
    const url = await signDownload(env.bucket, release.storage_path, 60);
    return res.status(200).json({ url, expires_in: 60, sha256: release.sha256, size_bytes: Number(release.size_bytes) });
  } catch (error) { return sendError(res, error); }
};
