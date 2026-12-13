'use strict';
const { config, sendError } = require('../server/supabase');

module.exports = (req, res) => {
  res.setHeader('Cache-Control', 'no-store');
  if (req.method !== 'GET') { res.setHeader('Allow', 'GET'); return res.status(405).json({ error: 'Method not allowed.' }); }
  try {
    const env = config();
    return res.status(200).json({ configured: true, supabaseUrl: env.base, anonKey: env.anonKey });
  } catch (error) {
    if (error.status === 503) return res.status(200).json({ configured: false });
    return sendError(res, error);
  }
};
