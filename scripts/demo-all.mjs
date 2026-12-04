import assert from 'node:assert/strict';
import { createHmac, randomUUID } from 'node:crypto';
import { writeFileSync, mkdirSync } from 'node:fs';
import { readDemoConfig } from './demo-config.mjs';
import { createServer } from 'node:http';
import { setTimeout as delay } from 'node:timers/promises';
import { OctaPointClient, OctaPointApiError } from '../sdk-ts/dist/index.js';
import { waitForSettlement } from '../sdk-ts/dist/settlement.js';

const env = readDemoConfig(process.argv[2] ?? '.env');
const base = process.env.OCTAPOINT_BASE_URL ?? 'http://localhost:8080';
const suffix = Date.now();
const password = `Demo@${randomUUID().slice(0, 12)}`;
const accounts = { owner: `owner-${suffix}@demo.octapoint.io`, staff: `staff-${suffix}@demo.octapoint.io`, password };
const checks = [];
let ownerToken;
let adminToken;
let tenantId;
let sdk;
const controller = new AbortController();
const receipts = [];
const webhookSecret = randomUUID();
let rejectWebhook = false;
const receiver = createServer(async (request, response) => {
  let raw = '';
  for await (const chunk of request) raw += chunk;
  const expected = createHmac('sha256', webhookSecret)
    .update(`${request.headers['x-op-webhook-timestamp']}.${raw}`).digest('hex');
  const valid = expected === request.headers['x-op-webhook-signature'];
  receipts.push({ payload: JSON.parse(raw), valid });
  response.writeHead(valid && !rejectWebhook ? 204 : 503).end();
});
async function api(method, path, body, token, status = 200, headers = {}) {
  const response = await fetch(`${base}${path}`, {
    method, signal: AbortSignal.timeout(60000),
    headers: { 'Content-Type': 'application/json', ...(token ? { Authorization: `Bearer ${token}` } : {}), ...headers },
    body: body === undefined ? undefined : JSON.stringify(body),
  });
  const data = await response.json();
  assert.equal(response.status, status, `${method} ${path}: ${data.error ?? response.status} ${data.message ?? ''}`);
  return data;
}
const get = (path, token = ownerToken) => api('GET', path, undefined, token);
const post = (path, body, token = ownerToken, status = 200, headers) => api('POST', path, body, token, status, headers);
const patch = (path, body) => api('PATCH', path, body, adminToken);
const put = (path, body) => api('PUT', path, body, ownerToken);
async function poll(read, predicate, label, timeout = 180000) {
  const deadline = Date.now() + timeout;
  do {
    const result = await read();
    if (predicate(result)) return result;
    await delay(2000);
  } while (Date.now() < deadline);
  throw new Error(`Timed out: ${label}`);
}
async function check(name, run) {
  await run();
  checks.push({ name, status: 'PASS' });
  console.log(`PASS ${name}`);
}
const portalIssue = (customerId, amountVnd) => post('/api/portal/transactions/issue',
  { customerId, amountVnd, orderId: randomUUID() }, ownerToken, 200, { 'Idempotency-Key': randomUUID() });
async function main() {
  await new Promise(resolve => receiver.listen(3901, '127.0.0.1', resolve));
  await check('Registration, pending approval and tenant administration', async () => {
    adminToken = (await post('/api/portal/auth/login', {
      email: env.DEFAULT_ADMIN_EMAIL, password: env.DEFAULT_ADMIN_PASSWORD,
    }, null)).token;
    const registration = await post('/api/portal/auth/register', {
      businessName: `OctaMart Demo ${suffix}`, name: 'Demo Owner', email: accounts.owner,
      phone: '0900000000', password,
    }, null, 201);
    tenantId = registration.tenantId;
    ownerToken = (await post('/api/portal/auth/login', { email: accounts.owner, password }, null)).token;
    await post('/api/portal/api-keys', { name: 'pending' }, ownerToken, 403);
    for (const status of ['REJECTED', 'APPROVED', 'SUSPENDED', 'APPROVED']) {
      assert.equal((await patch(`/api/admin/tenants/${tenantId}/status`, { status })).status, status);
    }
  });
  await check('Rules, key scopes, rotation, revocation and HMAC protection', async () => {
    await put('/api/portal/rules', { earnVndPerPoint: 1000, redeemValueVndPerPoint: 10,
      silverThresholdPoints: 100, goldThresholdPoints: 200, silverMultiplier: 1.2, goldMultiplier: 1.5, pointExpiryDays: 365 });
    const makeClient = key => new OctaPointClient({ baseUrl: base, apiKey: key.apiKey, apiSecret: key.apiSecret });
    const original = await post('/api/portal/api-keys', { name: 'POS', scopes: 'ISSUE,REDEEM,READ' }, ownerToken, 201);
    const rotated = await post(`/api/portal/api-keys/${original.id}/rotate`);
    await assert.rejects(() => makeClient(original).rules(), error => error instanceof OctaPointApiError && error.status === 401);
    sdk = makeClient(rotated);
    assert.equal((await sdk.rules()).earnVndPerPoint, 1000);
    const readonly = await post('/api/portal/api-keys', { name: 'AI read only', scopes: 'READ' }, ownerToken, 201);
    await assert.rejects(() => makeClient(readonly).issue({ customerId: 'C1', amountVnd: 1000 }), error => error.status === 403);
    await post(`/api/portal/api-keys/${readonly.id}/revoke`);
    await assert.rejects(() => makeClient(readonly).rules(), error => error.status === 401);
    const path = '/api/merchant/v1/credits/rules';
    const headers = sdk.buildSignedHeaders('GET', path);
    assert.equal((await sdk.rawSignedFetch('GET', path, { headers })).status, 200);
    assert.equal((await sdk.rawSignedFetch('GET', path, { headers })).data.error, 'AUTH_NONCE_REUSED');
    const bad = { ...sdk.buildSignedHeaders('GET', path), 'X-OP-Signature': '0'.repeat(64) };
    assert.equal((await sdk.rawSignedFetch('GET', path, { headers: bad })).data.error, 'AUTH_INVALID_SIGNATURE');
  });
  await check('STAFF read access, owner-only writes and tenant isolation', async () => {
    await post('/api/portal/staff', { name: 'Demo Staff', email: accounts.staff, password }, ownerToken, 201);
    const staff = await post('/api/portal/auth/login', { email: accounts.staff, password }, null);
    assert.equal(staff.role, 'STAFF');
    for (const path of ['dashboard', 'analytics', 'transactions', 'customers']) await get(`/api/portal/${path}`, staff.token);
    await post('/api/portal/api-keys', {}, staff.token, 403);
    await post('/api/portal/transactions/issue', { customerId: 'C1', orderId: randomUUID(), amountVnd: 1000 }, staff.token, 403,
      { 'Idempotency-Key': randomUUID() });
    await api('GET', '/api/admin/tenants', undefined, ownerToken, 403);
    const otherEmail = `other-${suffix}@demo.octapoint.io`;
    await post('/api/portal/auth/register', { businessName: 'Other tenant', name: 'Other', email: otherEmail, password }, null, 201);
    const other = await post('/api/portal/auth/login', { email: otherEmail, password }, null);
    assert.equal((await get('/api/portal/transactions', other.token)).length, 0);
    const key = (await get('/api/portal/api-keys'))[0];
    await post(`/api/portal/api-keys/${key.id}/revoke`, {}, other.token, 404);
  });
  await check('Signed webhook delivery, failure reporting and retry', async () => {
    await put('/api/portal/webhook', { webhookUrl: 'http://localhost:3901/events', webhookSecret });
    rejectWebhook = true;
    assert.equal((await post('/api/portal/webhook/test')).status, 'FAILED');
    rejectWebhook = false;
    assert.equal((await post('/api/portal/webhook/test')).status, 'DELIVERED');
    assert(receipts.length >= 4 && receipts.every(receipt => receipt.valid));
  });
  let history;
  const sseEvents = [];
  await check('SDK and portal transactions, idempotency, tiers, SSE and live settlement', async () => {
    const response = await fetch(`${base}/api/portal/events/stream`, {
      headers: { Authorization: `Bearer ${ownerToken}` }, signal: controller.signal,
    });
    assert.equal(response.status, 200);
    const reader = response.body.getReader();
    void (async () => { try { while (true) {
      const result = await reader.read(); if (result.done) break;
      sseEvents.push(new TextDecoder().decode(result.value));
    } } catch (error) { if (!controller.signal.aborted) sseEvents.push(`ERROR:${error.message}`); } })();
    const input = { customerId: 'C1', orderId: randomUUID(), amountVnd: 100000, idempotencyKey: randomUUID() };
    const issue = await sdk.issue(input);
    assert.equal(issue.pointsIssued, 100);
    assert.equal((await sdk.issue(input)).transactionId, issue.transactionId);
    const silver = await portalIssue('C1', 100000);
    assert.equal(silver.pointsIssued, 120);
    assert.equal(silver.tier, 'SILVER');
    const gold = await portalIssue('C1', 10000);
    assert.equal(gold.pointsIssued, 15);
    assert.equal(gold.tier, 'GOLD');
    const redeem = await post('/api/portal/transactions/redeem', { customerId: 'C1', orderId: randomUUID(), pointsToRedeem: 30 },
      ownerToken, 200, { 'Idempotency-Key': randomUUID() });
    await assert.rejects(() => sdk.redeem({ customerId: 'C1', pointsToRedeem: 99999 }), error => error.errorCode === 'INSUFFICIENT_BALANCE');
    history = await waitForSettlement(() => sdk.history('C1'), [issue, silver, gold, redeem].map(tx => tx.transactionId), { timeoutMs: 240000 });
    assert.equal((await sdk.balance('C1')).balance, 205);
    await poll(async () => sseEvents.join(''), text => text.includes('settlement-update'), 'SSE settlement event');
    await poll(async () => receipts, items => items.some(item => item.payload.event === 'settlement.settled'), 'settlement webhook');
  });
  await check('Gas quota pause, admin retry and quota resume', async () => {
    await patch(`/api/admin/tenants/${tenantId}/gas-quota`, { gasQuotaMist: 0 });
    const issue = await portalIssue('C2', 10000);
    const read = () => get('/api/portal/transactions?customerId=C2');
    await poll(read, rows => rows.some(row => row.settlementStatus === 'PAUSED_GAS_QUOTA'), 'quota pause');
    await post(`/api/admin/settlements/${issue.eventId}/retry`, {}, adminToken);
    await poll(read, rows => rows.some(row => row.settlementStatus === 'PAUSED_GAS_QUOTA'), 'quota pause after manual retry');
    const resumed = await patch(`/api/admin/tenants/${tenantId}/gas-quota`, { gasQuotaMist: 500000000 });
    assert(resumed.resumedEvents >= 1);
    await waitForSettlement(read, [issue.transactionId]);
    await api('POST', `/api/admin/settlements/${issue.eventId}/retry`, {}, adminToken, 400);
  });
  await check('Analytics, anomaly alerts, billing plans, audit and admin metrics', async () => {
    const anomaly = await portalIssue('C3', 5000000);
    await waitForSettlement(() => sdk.history('C3'), [anomaly.transactionId]);
    assert((await get('/api/portal/anomalies')).some(alert => alert.ruleCode === 'HIGH_SINGLE_ISSUE'));
    assert((await get('/api/portal/analytics')).totalTransactions >= 6);
    for (const plan of ['GROWTH', 'ENTERPRISE', 'STARTER']) {
      assert.equal((await put('/api/portal/billing/plan', { plan })).plan, plan);
      const bill = await get('/api/portal/billing');
      assert.equal(bill.plan, plan); assert.equal(bill.billingMode, 'SIMULATED');
    }
    for (const path of ['dashboard', 'analytics', 'metrics-summary', 'anomalies', 'audit-logs', 'settlements']) {
      await get(`/api/admin/${path}`, adminToken);
    }
    assert((await get('/api/admin/audit-logs', adminToken)).length > 0);
  });
  await check('MCP read tools and explicit confirmation flow against the live backend', async () => {
    const { Client } = await import('../mcp-server/node_modules/@modelcontextprotocol/sdk/dist/esm/client/index.js');
    const { InMemoryTransport } = await import('../mcp-server/node_modules/@modelcontextprotocol/sdk/dist/esm/inMemory.js');
    const { createOctaPointMcpServer } = await import('../mcp-server/dist/server.js');
    const server = createOctaPointMcpServer(sdk, { writeToolsEnabled: false });
    const client = new Client({ name: 'demo-acceptance', version: '1.0.0' });
    const [a, b] = InMemoryTransport.createLinkedPair();
    try {
      await Promise.all([server.connect(b), client.connect(a)]);
      assert.equal((await client.listTools()).tools.length, 4);
      for (const [name, args] of [['get_tenant_rules', {}], ['get_tenant_summary', {}], ['get_customer_balance', { customerId: 'C1' }],
        ['list_customer_transactions', { customerId: 'C1' }]]) {
        const result = await client.callTool({ name, arguments: args }); assert(!result.isError, name);
      }
    } finally { await client.close(); await server.close(); }
    const writer = createOctaPointMcpServer(sdk, { writeToolsEnabled: true });
    const operator = new Client({ name: 'demo-confirmation-test', version: '1.0.0' });
    const [c, d] = InMemoryTransport.createLinkedPair();
    const content = result => {
      assert(!result.isError);
      return JSON.parse(result.content.find(item => item.type === 'text').text);
    };
    try {
      await Promise.all([writer.connect(d), operator.connect(c)]);
      const prepare = async () => content(await operator.callTool({ name: 'prepare_bonus_grant',
        arguments: { customerId: 'MCP-C1', amountVnd: 1000, reason: 'Demo acceptance bonus' } }));
      const cancelled = await prepare();
      assert.equal(content(await operator.callTool({ name: 'confirm_bonus_grant', arguments: {
        confirmationToken: cancelled.confirmationToken, humanApproved: false,
      } })).status, 'CANCELLED');
      assert.equal((await sdk.balance('MCP-C1')).balance, 0);
      const proposal = await prepare();
      assert.equal((await sdk.balance('MCP-C1')).balance, 0);
      // Explicit approval is simulated by this acceptance harness, never inferred by a deployed assistant.
      const confirmed = content(await operator.callTool({ name: 'confirm_bonus_grant', arguments: {
        confirmationToken: proposal.confirmationToken, humanApproved: true,
      } }));
      assert.equal(confirmed.status, 'EXECUTED');
      await waitForSettlement(() => sdk.history('MCP-C1'), [confirmed.result.transactionId]);
      assert.equal((await sdk.balance('MCP-C1')).balance, 1);
      assert((await operator.callTool({ name: 'confirm_bonus_grant', arguments: {
        confirmationToken: proposal.confirmationToken, humanApproved: true,
      } })).isError);
    } finally { await operator.close(); await writer.close(); }
  });
  await check('Ledger hash anchored on Sui and reconciliation report', async () => {
    const anchor = await post('/api/admin/anchors', {}, adminToken);
    assert(anchor.suiTxDigest && anchor.entryCount >= 6);
    const report = await post('/api/admin/reconcile', {}, adminToken);
    assert(['MATCHED', 'MISMATCH_ALERT'].includes(report.status));
    // A reused Signer also owns accounts from prior demo databases: preserve the honest alert.
    checks.push({ name: 'Reconciliation outcome', status: report.status, deltaPoints: report.deltaPoints });
    await get('/api/admin/reconcile/reports', adminToken);
    await get('/api/admin/anchors', adminToken);
  });
  mkdirSync('.demo', { recursive: true });
  writeFileSync('.demo/accounts.local.json', JSON.stringify({ ...accounts, tenantId }, null, 2));
  writeFileSync('.demo/acceptance.json', JSON.stringify({ at: new Date().toISOString(), checks, tenantId, history }, null, 2));
  console.log(`\nAll feature checks passed. Login details: .demo/accounts.local.json; report: .demo/acceptance.json`);
}
try { await main(); } catch (error) {
  console.error('Demo acceptance FAILED:', error.message);
  mkdirSync('.demo', { recursive: true });
  writeFileSync('.demo/acceptance.json', JSON.stringify({ checks, error: error.message }, null, 2));
  process.exitCode = 1;
} finally {
  controller.abort();
  if (ownerToken) {
    // The test receiver is temporary; do not leave the demo merchant pointing to a closed listener.
    try { await put('/api/portal/webhook', { webhookUrl: '' }); } catch { process.exitCode = 1; }
  }
  receiver.closeAllConnections();
  await new Promise(resolve => receiver.close(resolve));
}
