'use strict';

const { requireUuid } = require('../../server/validation');
const { HttpError, authenticate, supabase, takeRateLimit, findStorageObject, parseBody, sendError, methodNotAllowed } = require('../../server/supabase');

module.exports = async (req, res) => {
  res.setHeader('Cache-Control', 'no-store');
  res.setHeader('X-Content-Type-Options', 'nosniff');
  if (req.method !== 'POST') return methodNotAllowed(res, 'POST');
  try {
    const { env, user } = await authenticate(req);
    const body = parseBody(req);
    const commandId = requireUuid(body && body.command_id, 'command ID');
    await takeRateLimit(user.id, 'command-execute', 30, 60);
    const commands = await supabase(`/rest/v1/alios_commands?id=eq.${commandId}&owner_id=eq.${user.id}&select=id,action,release_id,status,expires_at`);
    const command = Array.isArray(commands) ? commands[0] : null;
    if (!command) throw new HttpError(404, 'Command was not found.');

    if (command.status === 'pending' && command.action === 'publish_release' && new Date(command.expires_at).getTime() > Date.now()) {
      const releases = await supabase(`/rest/v1/alios_apk_releases?id=eq.${command.release_id}&owner_id=eq.${user.id}&select=id,storage_path,size_bytes,status`);
      const release = Array.isArray(releases) ? releases[0] : null;
      if (!release || release.status !== 'pending') throw new HttpError(409, 'This APK is not ready to publish.');
      const object = await findStorageObject(env.bucket, release.storage_path);
      const actualSize = object && object.metadata ? Number(object.metadata.size) : NaN;
      if (!object || !Number.isFinite(actualSize) || actualSize !== Number(release.size_bytes)) throw new HttpError(409, 'The uploaded APK is missing or its size does not match.');
    }

    const result = await supabase('/rest/v1/rpc/alios_execute_command', {
      method: 'POST', body: { p_owner_id: user.id, p_command_id: commandId }
    });
    if (result && result.status === 'expired') throw new HttpError(410, 'This command expired. Start the action again.');
    if (result && result.status === 'rejected') throw new HttpError(409, 'The command could not be applied.');
    return res.status(200).json({ command: result });
  } catch (error) { return sendError(res, error); }
};
