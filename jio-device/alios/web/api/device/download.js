'use strict';

const { requireUuid } = require('../../server/validation');
const { HttpError, authenticateDevice, supabase, takeRateLimit, audit, signDownload, sendError, methodNotAllowed } = require('../../server/supabase');

module.exports = async (req, res) => {
  res.setHeader('Cache-Control', 'no-store');
  res.setHeader('X-Content-Type-Options', 'nosniff');
  if (req.method !== 'GET') return methodNotAllowed(res, 'GET');
  try {
    const env = authenticateDevice(req);
    let id;
    try { id = requireUuid(typeof req.query.id === 'string' ? req.query.id : '', 'release ID'); }
    catch (_) { throw new HttpError(400, 'Invalid release ID.'); }
    await takeRateLimit(env.ownerId, 'tv-catalog-download', 10, 60);
    const rows = await supabase(`/rest/v1/alios_apk_releases?id=eq.${id}&owner_id=eq.${env.ownerId}&status=eq.published&select=id,storage_path,version_code,version_name,sha256,size_bytes,min_api`);
    const release = Array.isArray(rows) ? rows[0] : null;
    if (!release) throw new HttpError(404, 'Published APK was not found.');
    const url = await signDownload(env.bucket, release.storage_path, 60);
    await audit(env.ownerId, 'tv.apk_download_link_issued', 'apk_release', release.id, { version_code: release.version_code });
    return res.status(200).json({
      url, expires_in: 60, release: {
        id: release.id, version_code: release.version_code, version_name: release.version_name,
        sha256: release.sha256, size_bytes: Number(release.size_bytes), min_api: release.min_api
      }
    });
  } catch (error) { return sendError(res, error); }
};
