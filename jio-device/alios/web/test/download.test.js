'use strict';

const test = require('node:test');
const assert = require('node:assert/strict');
const download = require('../api/download');

function response(status, body) {
  return new Response(body === null ? null : JSON.stringify(body), {
    status,
    headers: { 'Content-Type': 'application/json' }
  });
}

test('missing release returns a typed 404 instead of a ReferenceError/500', async (t) => {
  const originalFetch = global.fetch;
  const originalEnv = {
    SUPABASE_URL: process.env.SUPABASE_URL,
    SUPABASE_ANON_KEY: process.env.SUPABASE_ANON_KEY,
    SUPABASE_SERVICE_ROLE_KEY: process.env.SUPABASE_SERVICE_ROLE_KEY,
    ALIOS_OWNER_USER_ID: process.env.ALIOS_OWNER_USER_ID
  };
  process.env.SUPABASE_URL = 'https://audit-test.supabase.co';
  process.env.SUPABASE_ANON_KEY = 'test-anon';
  process.env.SUPABASE_SERVICE_ROLE_KEY = 'test-service';
  process.env.ALIOS_OWNER_USER_ID = 'f47ac10b-58cc-4372-a567-0e02b2c3d479';
  let releaseLookup = false;
  global.fetch = async (url, options) => {
    const target = String(url);
    if (target.endsWith('/auth/v1/user')) return response(200, { id: process.env.ALIOS_OWNER_USER_ID });
    if (target.endsWith('/rest/v1/rpc/alios_take_rate_limit')) return response(200, true);
    if (target.includes('/rest/v1/alios_apk_releases?')) {
      releaseLookup = true;
      return response(200, []);
    }
    assert.fail(`Unexpected upstream request: ${options.method || 'GET'} ${target}`);
  };
  t.after(() => {
    global.fetch = originalFetch;
    for (const [key, value] of Object.entries(originalEnv)) {
      if (value === undefined) delete process.env[key];
      else process.env[key] = value;
    }
  });

  const headers = {};
  const result = { statusCode: 0, payload: null };
  const res = {
    setHeader(name, value) { headers[name] = value; },
    status(code) { result.statusCode = code; return this; },
    json(payload) { result.payload = payload; return this; }
  };
  await download({
    method: 'GET',
    headers: { authorization: 'Bearer test-access-token' },
    query: { id: '4f47ac10-58cc-4372-a567-0e02b2c3d479' }
  }, res);
  assert.equal(releaseLookup, true);
  assert.equal(result.statusCode, 404);
  assert.deepEqual(result.payload, { error: 'Published APK was not found.' });
  assert.equal(headers['Cache-Control'], 'no-store');
});
