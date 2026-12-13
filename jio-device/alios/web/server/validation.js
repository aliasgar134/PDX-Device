'use strict';

const UUID = /^[0-9a-f]{8}-[0-9a-f]{4}-[1-8][0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$/i;
const SHA256 = /^[0-9a-f]{64}$/i;
const MAX_APK_BYTES = 250 * 1024 * 1024;
const COMMANDS = new Set(['publish_release', 'revoke_release']);

function requireUuid(value, label) {
  if (typeof value !== 'string' || !UUID.test(value)) throw new Error(`Invalid ${label}.`);
  return value.toLowerCase();
}

function parseUpload(body) {
  if (!body || typeof body !== 'object' || Array.isArray(body)) throw new Error('Invalid upload request.');
  const versionCode = Number(body.version_code);
  const sizeBytes = Number(body.size_bytes);
  const minApi = Number(body.min_api);
  if (!Number.isSafeInteger(versionCode) || versionCode < 1 || versionCode > 1000000) throw new Error('Version code is invalid.');
  if (typeof body.version_name !== 'string' || !/^[0-9][A-Za-z0-9.+_-]{0,31}$/.test(body.version_name)) throw new Error('Version name is invalid.');
  if (!Number.isSafeInteger(sizeBytes) || sizeBytes < 1024 || sizeBytes > MAX_APK_BYTES) throw new Error('APK size is outside the allowed range.');
  if (!Number.isSafeInteger(minApi) || minApi < 23 || minApi > 100) throw new Error('Minimum Android API is invalid.');
  if (typeof body.sha256 !== 'string' || !SHA256.test(body.sha256)) throw new Error('SHA-256 must contain 64 hexadecimal characters.');
  return {
    version_code: versionCode,
    version_name: body.version_name,
    size_bytes: sizeBytes,
    min_api: minApi,
    sha256: body.sha256.toLowerCase(),
    idempotency_key: requireUuid(body.idempotency_key, 'idempotency key')
  };
}

function parseCommand(body) {
  if (!body || typeof body !== 'object' || Array.isArray(body)) throw new Error('Invalid command request.');
  if (typeof body.action !== 'string' || !COMMANDS.has(body.action)) throw new Error('Command is not allowed.');
  return {
    action: body.action,
    release_id: requireUuid(body.release_id, 'release ID'),
    idempotency_key: requireUuid(body.idempotency_key, 'idempotency key')
  };
}

function parseCommandId(body) {
  if (!body || typeof body !== 'object' || Array.isArray(body)) throw new Error('Invalid command request.');
  return requireUuid(body.command_id, 'command ID');
}

module.exports = { MAX_APK_BYTES, COMMANDS, requireUuid, parseUpload, parseCommand, parseCommandId };
