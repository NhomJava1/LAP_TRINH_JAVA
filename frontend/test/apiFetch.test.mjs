import assert from 'node:assert/strict';
import test from 'node:test';
import { createApiFetcher } from '../lib/apiCore.mjs';
import { ApiError } from '../lib/apiError.mjs';

test('apiFetch attaches Bearer token from getToken and preserves custom headers', async () => {
  const originalFetch = globalThis.fetch;
  let capturedHeaders;
  try {
    globalThis.fetch = async (input, init) => {
      capturedHeaders = new Headers(init?.headers);
      return new Response(JSON.stringify({ ok: true }), { status: 200, headers: { 'Content-Type': 'application/json' } });
    };
    const apiFetch = createApiFetcher({
      baseUrl: 'https://core.example.test',
      getToken: () => 'jwt-123',
      onUnauthorized: () => {},
    });
    const res = await apiFetch('/api/test', { headers: { 'X-Custom': '1' } });
    assert.deepEqual(res, { ok: true });
    assert.equal(capturedHeaders.get('Authorization'), 'Bearer jwt-123');
    assert.equal(capturedHeaders.get('X-Custom'), '1');
  } finally {
    globalThis.fetch = originalFetch;
  }
});

test('apiFetch passes Idempotency-Key header and forwards AbortSignal', async () => {
  const originalFetch = globalThis.fetch;
  let capturedInit;
  try {
    globalThis.fetch = async (input, init) => {
      capturedInit = init;
      return new Response(null, { status: 204 });
    };
    const apiFetch = createApiFetcher({
      baseUrl: 'https://core.example.test',
      getToken: () => 'jwt-123',
      onUnauthorized: () => {},
    });
    const controller = new AbortController();
    await apiFetch('/api/portal/transactions/issue', {
      method: 'POST',
      headers: { 'Idempotency-Key': 'idem-test-1' },
      signal: controller.signal,
      body: JSON.stringify({ customerId: 'C1' }),
    });
    assert.equal(capturedInit.headers.get('Idempotency-Key'), 'idem-test-1');
    assert.equal(capturedInit.signal, controller.signal);
  } finally {
    globalThis.fetch = originalFetch;
  }
});

test('apiFetch throws ApiError for 403 JSON error and does not trigger onUnauthorized', async () => {
  const originalFetch = globalThis.fetch;
  let unauthorizedCalls = 0;
  try {
    globalThis.fetch = async () => new Response(
      JSON.stringify({ code: 'FORBIDDEN_MERCHANT_OWNER_ONLY', message: 'owner required', correlationId: 'cid-9' }),
      { status: 403, headers: { 'Content-Type': 'application/json', 'X-Correlation-Id': 'cid-9' } },
    );
    const apiFetch = createApiFetcher({
      baseUrl: 'https://core.example.test',
      getToken: () => 'jwt-123',
      onUnauthorized: () => { unauthorizedCalls += 1; },
    });
    let thrown;
    try { await apiFetch('/api/portal/transactions/redeem', { method: 'POST' }); }
    catch (error) { thrown = error; }
    assert.ok(thrown instanceof ApiError);
    assert.equal(thrown.status, 403);
    assert.equal(thrown.code, 'FORBIDDEN_MERCHANT_OWNER_ONLY');
    assert.equal(thrown.correlationId, 'cid-9');
    assert.equal(thrown.message, 'owner required');
    assert.equal(unauthorizedCalls, 0);
  } finally {
    globalThis.fetch = originalFetch;
  }
});

test('apiFetch calls onUnauthorized only when active token matches the 401 request token', async () => {
  const originalFetch = globalThis.fetch;
  let activeToken = 'token-A';
  const clearedTokens = [];
  try {
    globalThis.fetch = async () => {
      // Simulate user switching account while request A is in flight
      activeToken = 'token-B';
      return new Response(JSON.stringify({ message: 'Expired' }), { status: 401 });
    };
    const apiFetch = createApiFetcher({
      baseUrl: 'https://core.example.test',
      getToken: () => activeToken,
      onUnauthorized: (token) => clearedTokens.push(token),
    });
    await assert.rejects(() => apiFetch('/api/portal/dashboard'), (err) => err instanceof ApiError && err.status === 401);
    assert.deepEqual(clearedTokens, []);
  } finally {
    globalThis.fetch = originalFetch;
  }
});

test('apiFetch throws ApiError with HTTP code for non-JSON error body', async () => {
  const originalFetch = globalThis.fetch;
  try {
    globalThis.fetch = async () => new Response('upstream unavailable', { status: 503 });
    const apiFetch = createApiFetcher({
      baseUrl: 'https://core.example.test',
      getToken: () => null,
      onUnauthorized: () => {},
    });
    let thrown;
    try { await apiFetch('/api/portal/billing'); }
    catch (error) { thrown = error; }
    assert.ok(thrown instanceof ApiError);
    assert.equal(thrown.status, 503);
    assert.equal(thrown.code, 'HTTP_503');
    assert.equal(thrown.message, 'upstream unavailable');
  } finally {
    globalThis.fetch = originalFetch;
  }
});

test('apiFetch deduplicates concurrent identical GETs without caching across sequential calls or POSTs', async () => {
  const originalFetch = globalThis.fetch;
  let fetchCount = 0;
  try {
    globalThis.fetch = async (input, init) => {
      fetchCount += 1;
      await new Promise((r) => setTimeout(r, 15));
      return new Response(JSON.stringify({ n: fetchCount, method: init?.method ?? 'GET' }), {
        status: 200,
        headers: { 'Content-Type': 'application/json' },
      });
    };
    const apiFetch = createApiFetcher({
      baseUrl: 'https://core.example.test',
      getToken: () => 'jwt-123',
      onUnauthorized: () => {},
    });

    // Two concurrent identical GET requests share 1 network call
    const [a, b] = await Promise.all([apiFetch('/api/portal/dashboard'), apiFetch('/api/portal/dashboard')]);
    assert.equal(fetchCount, 1);
    assert.equal(a.n, 1);
    assert.equal(b.n, 1);

    // Sequential GET after completion issues a fresh call (no stale cache)
    const c = await apiFetch('/api/portal/dashboard');
    assert.equal(fetchCount, 2);
    assert.equal(c.n, 2);

    // Concurrent POSTs are never deduplicated
    await Promise.all([
      apiFetch('/api/portal/transactions/issue', { method: 'POST', body: '{}' }),
      apiFetch('/api/portal/transactions/issue', { method: 'POST', body: '{}' }),
    ]);
    assert.equal(fetchCount, 4);
  } finally {
    globalThis.fetch = originalFetch;
  }
});
