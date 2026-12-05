import assert from 'node:assert/strict';
import test from 'node:test';
import { AddressInfo } from 'node:net';
import { createEnokiClient, EnokiUnconfiguredError } from '../src/enoki.js';
import { buildTlsServerOptions, createSignerApp } from '../src/server.js';
import { config } from '../src/config.js';

test('Enoki client fails closed when unconfigured and calls Mysten Enoki REST API when configured', async () => {
  const unconfigured = createEnokiClient({
    enokiApiKey: '',
    enokiBaseUrl: 'https://api.enoki.mystenlabs.com',
    network: 'testnet',
  });
  assert.equal(unconfigured.isConfigured(), false);
  assert.equal(unconfigured.getStatus().provider, 'SIGNER_DIRECT');
  await assert.rejects(
    () => unconfigured.sponsorTransaction({ transactionBlockKindBytes: 'AQID', sender: '0x' + '1'.repeat(64) }),
    EnokiUnconfiguredError,
  );

  const requests: Array<{ url: string; auth: string | null; body: unknown }> = [];
  const configured = createEnokiClient(
    {
      enokiApiKey: 'enoki_test_key_123',
      enokiBaseUrl: 'https://api.enoki.mystenlabs.com/',
      network: 'testnet',
    },
    (async (url: string | URL | Request, init?: RequestInit) => {
      const headers = new Headers(init?.headers);
      requests.push({
        url: String(url),
        auth: headers.get('authorization'),
        body: init?.body ? JSON.parse(String(init.body)) : null,
      });
      return new Response(JSON.stringify({ data: { digest: 'dig_123', bytes: 'AQIDBA==' } }), {
        status: 200,
        headers: { 'content-type': 'application/json' },
      });
    }) as typeof fetch,
  );

  assert.equal(configured.isConfigured(), true);
  assert.equal(configured.getStatus().provider, 'ENOKI');
  const sponsored = await configured.sponsorTransaction({
    transactionBlockKindBytes: 'AQID',
    sender: '0x' + 'a'.repeat(64),
  });
  assert.equal(sponsored.digest, 'dig_123');
  assert.equal(sponsored.bytes, 'AQIDBA==');
  assert.equal(requests[0].url, 'https://api.enoki.mystenlabs.com/v1/transaction-blocks/sponsor');
  assert.equal(requests[0].auth, 'Bearer enoki_test_key_123');
});

test('buildTlsServerOptions enforces mutual TLS (requestCert and rejectUnauthorized)', () => {
  assert.equal(
    buildTlsServerOptions({ mtlsEnabled: false, mtlsCertPath: '', mtlsKeyPath: '', mtlsCaPath: '' }),
    null,
  );
  assert.throws(
    () => buildTlsServerOptions({ mtlsEnabled: true, mtlsCertPath: '', mtlsKeyPath: '/k', mtlsCaPath: '/ca' }),
    /MTLS_CERT_PATH/,
  );

  const opts = buildTlsServerOptions(
    { mtlsEnabled: true, mtlsCertPath: '/cert.pem', mtlsKeyPath: '/key.pem', mtlsCaPath: '/ca.pem' },
    (p) => Buffer.from(`content:${p}`),
  );
  assert.ok(opts);
  assert.equal(opts.requestCert, true);
  assert.equal(opts.rejectUnauthorized, true);
  assert.equal(opts.cert?.toString(), 'content:/cert.pem');
  assert.equal(opts.key?.toString(), 'content:/key.pem');
  assert.equal(opts.ca?.toString(), 'content:/ca.pem');
});

test('Signer HTTP server exposes batch, treasury, accounts, and fail-closed Enoki routes', async () => {
  const testCfg = {
    ...config,
    serviceToken: 'secret-token-for-test',
    enokiApiKey: '',
  };
  const app = createSignerApp({
    cfg: testCfg,
    readTreasury: async (enokiConfigured) => ({
      network: 'testnet',
      packageId: '0xaa',
      signerAddress: '0xbb',
      suiBalanceMist: '5000000000',
      enokiConfigured,
      sponsorProvider: enokiConfigured ? 'ENOKI' : 'SIGNER_DIRECT',
      lastUpdatedAt: '2026-12-05T00:00:00.000Z',
    }),
    runBatchSettlement: async (ops) => ({
      digest: 'batch_dig_1',
      status: 'SETTLED',
      gasMist: 1500000,
      operationCount: ops.length,
      results: ops.map((op) => ({ eventId: op.eventId, accountObjectId: op.accountObjectId, digest: 'batch_dig_1', status: 'SETTLED' })),
    }),
  });

  const server = app.listen(0);
  const { port } = server.address() as AddressInfo;
  try {
    const base = `http://127.0.0.1:${port}`;
    const unauth = await fetch(`${base}/internal/treasury`);
    assert.equal(unauth.status, 401);

    const treasuryRes = await fetch(`${base}/internal/treasury`, {
      headers: { 'X-Service-Token': 'secret-token-for-test' },
    });
    assert.equal(treasuryRes.status, 200);
    const treasury = await treasuryRes.json() as { suiBalanceMist: string; sponsorProvider: string };
    assert.equal(treasury.suiBalanceMist, '5000000000');
    assert.equal(treasury.sponsorProvider, 'SIGNER_DIRECT');

    const batchRes = await fetch(`${base}/internal/settlements/batch`, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json', 'X-Service-Token': 'secret-token-for-test' },
      body: JSON.stringify({
        operations: [
          { accountObjectId: '0x' + '1'.repeat(64), action: 'ISSUE', amount: '100', expectedSeq: '0', eventId: 'evt_1' },
        ],
      }),
    });
    assert.equal(batchRes.status, 200);
    const batch = await batchRes.json() as { digest: string; operationCount: number };
    assert.equal(batch.digest, 'batch_dig_1');
    assert.equal(batch.operationCount, 1);

    const enokiRes = await fetch(`${base}/internal/enoki/sponsor`, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json', 'X-Service-Token': 'secret-token-for-test' },
      body: JSON.stringify({ transactionBlockKindBytes: 'AQID', sender: '0x' + '2'.repeat(64) }),
    });
    assert.equal(enokiRes.status, 503);
  } finally {
    await new Promise<void>((resolve) => server.close(() => resolve()));
  }
});
