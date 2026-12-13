'use strict';

const { parseCommand } = require('../server/validation');
const { authenticate, supabase, parseBody, sendError, methodNotAllowed } = require('../server/supabase');

module.exports = async (req, res) => {
  res.setHeader('Cache-Control', 'no-store');
  res.setHeader('X-Content-Type-Options', 'nosniff');
  if (req.method !== 'POST') return methodNotAllowed(res, 'POST');
  try {
    const { user } = await authenticate(req);
    const input = parseCommand(parseBody(req));
    const result = await supabase('/rest/v1/rpc/alios_issue_command', {
      method: 'POST',
      body: {
        p_owner_id: user.id,
        p_action: input.action,
        p_release_id: input.release_id,
        p_idempotency_key: input.idempotency_key
      }
    });
    return res.status(200).json({ command: result });
  } catch (error) { return sendError(res, error); }
};
