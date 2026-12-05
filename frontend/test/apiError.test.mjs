import assert from 'node:assert/strict';
import test from 'node:test';
import { ApiError, parseApiResponse } from '../lib/apiError.mjs';

test('parseApiResponse preserves status, server code, correlation id and non-JSON text', async () => {
  const error = await parseApiResponse(new Response('upstream unavailable', {
    status: 503,
    headers: { 'X-Correlation-Id': 'cid-1' },
  }));

  assert.ok(error instanceof ApiError);
  assert.equal(error.status, 503);
  assert.equal(error.code, 'HTTP_503');
  assert.equal(error.correlationId, 'cid-1');
  assert.equal(error.message, 'upstream unavailable');
});

test('parseApiResponse uses structured JSON errors without losing HTTP status', async () => {
  const error = await parseApiResponse(new Response(JSON.stringify({
    code: 'TENANT_SUSPENDED',
    message: 'Tenant is suspended',
    correlationId: 'cid-2',
  }), {
    status: 403,
    headers: { 'Content-Type': 'application/json' },
  }));

  assert.equal(error.status, 403);
  assert.equal(error.code, 'TENANT_SUSPENDED');
  assert.equal(error.correlationId, 'cid-2');
});
