'use strict';

const test = require('node:test');
const assert = require('node:assert/strict');
const { parseUpload, parseCommand, parseCommandId, MAX_APK_BYTES } = require('../server/validation');

const baseUpload = () => ({
  version_code: 10,
  version_name: '0.9.0',
  size_bytes: 128000,
  min_api: 23,
  sha256: 'a'.repeat(64),
  idempotency_key: 'f47ac10b-58cc-4372-a567-0e02b2c3d479'
});

test('accepts bounded release metadata for AliOS 0.9.0', () => {
  const parsed = parseUpload(baseUpload());
  assert.equal(parsed.version_code, 10);
  assert.equal(parsed.version_name, '0.9.0');
  assert.equal(parsed.sha256.length, 64);
});

test('rejects malformed hash, unsupported platform, invalid version and oversized APK', () => {
  for (const changed of [
    { sha256: 'bad' },
    { min_api: 22 },
    { version_name: '../unsafe' },
    { size_bytes: MAX_APK_BYTES + 1 }
  ]) assert.throws(() => parseUpload({ ...baseUpload(), ...changed }));
});

test('only explicit APK release commands are accepted', () => {
  const command = parseCommand({
    action: 'publish_release',
    release_id: 'f47ac10b-58cc-4372-a567-0e02b2c3d479',
    idempotency_key: '4f47ac10-58cc-4372-a567-0e02b2c3d479'
  });
  assert.equal(command.action, 'publish_release');
  assert.throws(() => parseCommand({ ...command, action: 'run_shell' }));
  assert.throws(() => parseCommand({ ...command, action: 'terminal' }));
});

test('requires a valid command UUID', () => {
  assert.equal(parseCommandId({ command_id: '4f47ac10-58cc-4372-a567-0e02b2c3d479' }), '4f47ac10-58cc-4372-a567-0e02b2c3d479');
  assert.throws(() => parseCommandId({ command_id: 'not-a-uuid' }));
});
