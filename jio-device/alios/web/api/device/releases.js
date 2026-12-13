'use strict';

const { authenticateDevice, supabase, takeRateLimit, audit, sendError, methodNotAllowed } = require('../../server/supabase');

module.exports = async (req, res) => {
  res.setHeader('Cache-Control', 'no-store');
  res.setHeader('X-Content-Type-Options', 'nosniff');
  if (req.method !== 'GET') return methodNotAllowed(res, 'GET');
  try {
    const env = authenticateDevice(req);
    await takeRateLimit(env.ownerId, 'tv-catalog-list', 30, 60);
    const rows = await supabase(`/rest/v1/alios_apk_releases?owner_id=eq.${env.ownerId}&status=eq.published&select=id,version_code,version_name,sha256,size_bytes,min_api,created_at&order=version_code.desc&limit=100`);
    await audit(env.ownerId, 'tv.catalog_listed', 'tv_device', null, { release_count: Array.isArray(rows) ? rows.length : 0 });
    return res.status(200).json({ releases: Array.isArray(rows) ? rows : [] });
  } catch (error) { return sendError(res, error); }
};
