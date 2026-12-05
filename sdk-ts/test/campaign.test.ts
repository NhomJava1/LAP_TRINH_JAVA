import assert from 'node:assert/strict';
import test from 'node:test';
import { OctaPointClient } from '../src/client.js';
import { buildStringToSign, hmacSha256Hex } from '../src/hmac.js';

test('campaign list uses the authenticated tenant HMAC read endpoint', async () => {
  const originalFetch = globalThis.fetch;
  let observedUrl = '';
  let observedMethod = '';
  let observedHeaders: Headers | undefined;
  globalThis.fetch = async (input, init) => {
    observedUrl = String(input);
    observedMethod = init?.method ?? 'GET';
    observedHeaders = new Headers(init?.headers);
    return new Response(JSON.stringify([{ id: 'cmp_1', status: 'ACTIVE' }]), {
      status: 200,
      headers: { 'Content-Type': 'application/json' },
    });
  };

  try {
    const client = new OctaPointClient({
      baseUrl: 'https://api.octapoint.test/',
      apiKey: 'ak_campaign_read',
      apiSecret: 'campaign-secret',
    });
    const result = await client.campaigns();

    assert.deepEqual(result, [{ id: 'cmp_1', status: 'ACTIVE' }]);
    assert.equal(observedUrl, 'https://api.octapoint.test/api/merchant/v1/credits/campaigns');
    assert.equal(observedMethod, 'GET');
    assert.equal(observedHeaders?.get('X-OP-Key'), 'ak_campaign_read');
    const timestamp = observedHeaders?.get('X-OP-Timestamp') ?? '';
    const nonce = observedHeaders?.get('X-OP-Nonce') ?? '';
    const expectedSignature = hmacSha256Hex('campaign-secret', buildStringToSign(
      'GET', '/api/merchant/v1/credits/campaigns', undefined, timestamp, nonce, '',
    ));
    assert.equal(observedHeaders?.get('X-OP-Signature'), expectedSignature);
  } finally {
    globalThis.fetch = originalFetch;
  }
});

test('campaign create and transition use authenticated HMAC POST endpoints', async () => {
  const originalFetch = globalThis.fetch;
  const requests: Array<{ url: string; method: string; body: string | undefined }> = [];
  globalThis.fetch = async (input, init) => {
    requests.push({
      url: String(input),
      method: init?.method ?? 'GET',
      body: typeof init?.body === 'string' ? init.body : undefined,
    });
    return new Response(JSON.stringify({ id: 'cmp_new', status: requests.length === 1 ? 'DRAFT' : 'ACTIVE' }), {
      status: requests.length === 1 ? 201 : 200,
      headers: { 'Content-Type': 'application/json' },
    });
  };

  try {
    const client = new OctaPointClient({
      baseUrl: 'https://api.octapoint.test',
      apiKey: 'ak_cmp_write',
      apiSecret: 'cmp-write-secret',
    });
    const created = await client.createCampaign({
      name: 'Weekend Double',
      startsAt: '2026-12-10T00:00:00Z',
      endsAt: '2026-12-20T00:00:00Z',
      totalBudgetPoints: 5000,
      multiplier: 2,
    });
    assert.equal((created as { id: string }).id, 'cmp_new');

    const transitioned = await client.transitionCampaign('cmp_new', 'ACTIVE');
    assert.equal((transitioned as { status: string }).status, 'ACTIVE');

    assert.equal(requests[0]?.url, 'https://api.octapoint.test/api/merchant/v1/credits/campaigns');
    assert.equal(requests[0]?.method, 'POST');
    assert.equal(requests[1]?.url, 'https://api.octapoint.test/api/merchant/v1/credits/campaigns/cmp_new/transition');
    assert.equal(requests[1]?.body, JSON.stringify({ status: 'ACTIVE' }));
  } finally {
    globalThis.fetch = originalFetch;
  }
});
