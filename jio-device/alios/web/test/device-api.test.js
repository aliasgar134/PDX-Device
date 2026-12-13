'use strict';

const test = require('node:test');
const assert = require('node:assert/strict');
const releases = require('../api/device/releases');
const download = require('../api/device/download');

function response(status, body) {
  return new Response(body === null ? null : JSON.stringify(body), { status, headers: { 'Content-Type': 'application/json' } });
}
function mockResponse() {
  const result = { statusCode: 0, payload: null, headers: {} };
  return { result, res: {
    setHeader(name, value) { result.headers[name] = value; },
    status(code) { result.statusCode = code; return this; },
    json(payload) { result.payload = payload; return this; }
  } };
}

test('TV catalog routes require the owner device token and expose only published release metadata', async (t) => {
  const originalFetch = global.fetch;
  const keys = ['SUPABASE_URL', 'SUPABASE_ANON_KEY', 'SUPABASE_SERVICE_ROLE_KEY', 'ALIOS_OWNER_USER_ID', 'ALIOS_TV_DEVICE_TOKEN'];
  const originalEnv = Object.fromEntries(keys.map((key) => [key, process.env[key]]));
  process.env.SUPABASE_URL = 'https://audit-test.supabase.co';
  process.env.SUPABASE_ANON_KEY = 'test-anon';
  process.env.SUPABASE_SERVICE_ROLE_KEY = 'test-service';
  process.env.ALIOS_OWNER_USER_ID = 'f47ac10b-58cc-4372-a567-0e02b2c3d479';
  process.env.ALIOS_TV_DEVICE_TOKEN = 'a'.repeat(64);
  const release = {
    id: '4f47ac10-58cc-4372-a567-0e02b2c3d479', version_code: 11, version_name: '0.9.1',
    sha256: 'b'.repeat(64), size_bytes: 4096, min_api: 23, created_at: '2026-01-01T00:00:00Z'
  };
  const storedRelease = Object.assign({}, release, { storage_path: 'f47ac10b-58cc-4372-a567-0e02b2c3d479/release.apk' });
  const upstream = [];
  global.fetch = async (url, options) => {
    const target = String(url);
    upstream.push({ target, method: options.method || 'GET', body: options.body && JSON.parse(options.body) });
    if (target.endsWith('/rest/v1/rpc/alios_take_rate_limit')) return response(200, true);
    if (target.includes('/rest/v1/alios_apk_releases?')) return response(200, [target.includes('select=id,storage_path') ? storedRelease : release]);
    if (target.includes('/storage/v1/object/sign/')) return response(200, { signedURL: '/storage/v1/object/sign/alios-apks/release.apk?token=short-lived' });
    if (target.endsWith('/rest/v1/alios_audit_log')) return response(204, null);
    assert.fail(`Unexpected upstream request: ${options.method || 'GET'} ${target}`);
  };
  t.after(() => {
    global.fetch = originalFetch;
    for (const [key, value] of Object.entries(originalEnv)) {
      if (value === undefined) delete process.env[key];
      else process.env[key] = value;
    }
  });

  let call = mockResponse();
  await releases({ method: 'GET', headers: { authorization: 'Bearer wrong-token' }, query: {} }, call.res);
  assert.equal(call.result.statusCode, 401);
  assert.equal(upstream.length, 0, 'invalid device tokens must be rejected before cloud access');

  call = mockResponse();
  await releases({ method: 'GET', headers: { authorization: `Bearer ${process.env.ALIOS_TV_DEVICE_TOKEN}` }, query: {} }, call.res);
  assert.equal(call.result.statusCode, 200);
  assert.deepEqual(call.result.payload.releases, [release]);
  assert.ok(upstream.some((item) => item.target.includes('status=eq.published')));
  assert.ok(!JSON.stringify(call.result.payload).includes('storage_path'));

  call = mockResponse();
  await download({ method: 'GET', headers: { authorization: `Bearer ${process.env.ALIOS_TV_DEVICE_TOKEN}` }, query: { id: release.id } }, call.res);
  assert.equal(call.result.statusCode, 200);
  assert.equal(call.result.payload.release.sha256, release.sha256);
  assert.equal(call.result.payload.expires_in, 60);
  assert.match(call.result.payload.url, /^https:\/\/audit-test\.supabase\.co\/storage\/v1\/object\/sign\//);
  assert.equal(upstream.filter((item) => item.target.endsWith('/rest/v1/alios_audit_log')).length, 2);
});
