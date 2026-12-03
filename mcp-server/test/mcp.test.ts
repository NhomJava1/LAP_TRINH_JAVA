import assert from 'node:assert/strict';
import test, { type TestContext } from 'node:test';
import { Client } from '@modelcontextprotocol/sdk/client/index.js';
import { InMemoryTransport } from '@modelcontextprotocol/sdk/inMemory.js';
import { createOctaPointMcpServer, type OctaPointSdkPort } from '../src/server.js';

function firstTextContent(result: unknown): string {
  if (typeof result !== 'object' || result === null || !('content' in result)) {
    return '';
  }
  const content = (result as { content?: unknown }).content;
  if (!Array.isArray(content) || content.length === 0) {
    return '';
  }
  const first = content[0] as { text?: unknown } | undefined;
  return typeof first?.text === 'string' ? first.text : '';
}

function createStubSdk(calls: Array<{ op: string; args: unknown }>): OctaPointSdkPort {
  return {
    async balance(customerId) {
      calls.push({ op: 'balance', args: customerId });
      return { customerId, balance: 250, tier: 'SILVER' };
    },
    async history(customerId) {
      calls.push({ op: 'history', args: customerId });
      return [{ id: 'tx_1', customerId: customerId ?? 'C1', type: 'ISSUE', amount: 100 }];
    },
    async rules() {
      calls.push({ op: 'rules', args: null });
      return { earnVndPerPoint: 1000, redeemValueVndPerPoint: 1000 };
    },
    async summary() {
      calls.push({ op: 'summary', args: null });
      return { circulatingPoints: 250, totalCustomers: 1 };
    },
    async issue(params) {
      calls.push({ op: 'issue', args: params });
      return { transactionId: 'tx_bonus_1', pointsIssued: 50 };
    },
  };
}

async function connectWriteClient(t: TestContext, sdk: OctaPointSdkPort): Promise<Client> {
  const server = createOctaPointMcpServer(sdk, { writeToolsEnabled: true });
  const client = new Client({ name: 'test-confirmation-client', version: '1.0.0' });
  const [clientTransport, serverTransport] = InMemoryTransport.createLinkedPair();
  t.after(async () => {
    await client.close();
    await server.close();
  });
  await Promise.all([server.connect(serverTransport), client.connect(clientTransport)]);
  return client;
}

async function prepareGrant(client: Client): Promise<string> {
  const result = await client.callTool({
    name: 'prepare_bonus_grant',
    arguments: { customerId: 'C9', amountVnd: 50000, reason: 'Compensation for shipping delay' },
  });
  assert.notEqual(result.isError, true, firstTextContent(result));
  const proposal = JSON.parse(firstTextContent(result));
  assert.equal(proposal.status, 'AWAITING_HUMAN_CONFIRMATION');
  assert.equal(typeof proposal.confirmationToken, 'string');
  return proposal.confirmationToken;
}

function confirmGrant(client: Client, confirmationToken: string, humanApproved = true) {
  return client.callTool({
    name: 'confirm_bonus_grant',
    arguments: { confirmationToken, humanApproved },
  });
}

test('default MCP server exposes strictly the 4 read-only tools (FR-17)', async () => {
  const calls: Array<{ op: string; args: unknown }> = [];
  const server = createOctaPointMcpServer(createStubSdk(calls));
  const client = new Client({ name: 'test-client', version: '1.0.0' });
  const [clientTransport, serverTransport] = InMemoryTransport.createLinkedPair();

  await Promise.all([server.connect(serverTransport), client.connect(clientTransport)]);

  const toolsList = await client.listTools();
  const names = toolsList.tools.map((t) => t.name).sort();
  assert.deepEqual(names, [
    'get_customer_balance',
    'get_tenant_rules',
    'get_tenant_summary',
    'list_customer_transactions',
  ]);

  const balResult = await client.callTool({
    name: 'get_customer_balance',
    arguments: { customerId: 'C1' },
  });
  const text = firstTextContent(balResult);
  assert.match(text, /"balance": 250/);
  assert.equal(calls[0]?.op, 'balance');

  await client.close();
  await server.close();
});

test('write-enabled MCP server enforces 2-step human confirmation before calling issue (FR-32)', async () => {
  const calls: Array<{ op: string; args: unknown }> = [];
  const server = createOctaPointMcpServer(createStubSdk(calls), { writeToolsEnabled: true });
  const client = new Client({ name: 'test-client-write', version: '1.0.0' });
  const [clientTransport, serverTransport] = InMemoryTransport.createLinkedPair();

  await Promise.all([server.connect(serverTransport), client.connect(clientTransport)]);

  const toolsList = await client.listTools();
  assert.equal(toolsList.tools.length, 6);

  const prep = await client.callTool({
    name: 'prepare_bonus_grant',
    arguments: { customerId: 'C9', amountVnd: 50000, reason: 'Compensation for shipping delay' },
  });
  const prepJson = JSON.parse(firstTextContent(prep));
  assert.equal(prepJson.status, 'AWAITING_HUMAN_CONFIRMATION');
  assert.equal(calls.length, 0);

  const confirmed = await client.callTool({
    name: 'confirm_bonus_grant',
    arguments: { confirmationToken: prepJson.confirmationToken, humanApproved: true },
  });
  const confJson = JSON.parse(firstTextContent(confirmed));
  assert.equal(confJson.status, 'EXECUTED');
  assert.equal(calls.length, 1);
  assert.equal(calls[0]?.op, 'issue');

  // Replaying same confirmationToken must fail (single-use)
  const replay = await client.callTool({
    name: 'confirm_bonus_grant',
    arguments: { confirmationToken: prepJson.confirmationToken, humanApproved: true },
  });
  assert.equal(replay.isError, true);

  await client.close();
  await server.close();
});

test('a failed confirmation retries the original grant with the same idempotency key', async (t) => {
  const attempts: Array<Parameters<OctaPointSdkPort['issue']>[0]> = [];
  const sdk = createStubSdk([]);
  sdk.issue = async (params) => {
    attempts.push(params);
    if (attempts.length === 1) {
      throw new Error('Connection closed after the grant was accepted');
    }
    return { transactionId: 'tx_original_grant', pointsIssued: 50 };
  };
  const client = await connectWriteClient(t, sdk);
  const token = await prepareGrant(client);

  const failed = await confirmGrant(client, token);
  assert.equal(failed.isError, true);

  const retried = await confirmGrant(client, token);
  assert.notEqual(retried.isError, true, firstTextContent(retried));
  assert.match(firstTextContent(failed), /retry.*same.*token/i);
  assert.deepEqual(JSON.parse(firstTextContent(retried)), {
    status: 'EXECUTED',
    reason: 'Compensation for shipping delay',
    result: { transactionId: 'tx_original_grant', pointsIssued: 50 },
  });
  assert.equal(attempts.length, 2);
  assert.deepEqual(attempts[1], attempts[0]);
  assert.equal(attempts[0]?.customerId, 'C9');
  assert.equal(attempts[0]?.amountVnd, 50000);
  assert.equal(attempts[0]?.orderId, `MCP_BONUS_${token}`);
  assert.match(attempts[0]?.idempotencyKey ?? '', /^mcp_.+/);
  assert.equal((await confirmGrant(client, token)).isError, true);
  assert.equal(attempts.length, 2);
});

test('overlapping confirmations submit once and cannot cancel an in-flight grant', async (t) => {
  const calls: Array<{ op: string; args: unknown }> = [];
  let resolveIssue!: (result: unknown) => void;
  let reportStarted!: () => void;
  const issueStarted = new Promise<void>((resolve) => { reportStarted = resolve; });
  const issueResult = new Promise<unknown>((resolve) => { resolveIssue = resolve; });
  const sdk = createStubSdk(calls);
  sdk.issue = async (params) => {
    calls.push({ op: 'issue', args: params });
    reportStarted();
    return issueResult;
  };
  const client = await connectWriteClient(t, sdk);
  const token = await prepareGrant(client);
  const confirming = confirmGrant(client, token);
  await issueStarted;
  let executed: unknown;

  try {
    const overlapping = await confirmGrant(client, token);
    assert.equal(overlapping.isError, true);
    assert.match(firstTextContent(overlapping), /in progress/i);
    const cancelled = await confirmGrant(client, token, false);
    assert.equal(cancelled.isError, true);
    assert.match(firstTextContent(cancelled), /cannot.*cancel/i);
    assert.equal(calls.length, 1);
  } finally {
    resolveIssue({ transactionId: 'tx_in_flight', pointsIssued: 50 });
    executed = await confirming;
  }

  assert.equal(JSON.parse(firstTextContent(executed)).status, 'EXECUTED');
  assert.equal((await confirmGrant(client, token)).isError, true);
  assert.equal(calls.length, 1);
});

test('cancelling an unsubmitted proposal consumes it without issuing credit', async (t) => {
  const calls: Array<{ op: string; args: unknown }> = [];
  const client = await connectWriteClient(t, createStubSdk(calls));
  const token = await prepareGrant(client);

  const cancelled = await confirmGrant(client, token, false);
  assert.equal(JSON.parse(firstTextContent(cancelled)).status, 'CANCELLED');
  assert.equal((await confirmGrant(client, token)).isError, true);
  assert.equal(calls.length, 0);
});

test('an unsubmitted proposal expires at its five-minute deadline', async (t) => {
  let now = Date.parse('2026-12-02T00:00:00Z');
  t.mock.method(Date, 'now', () => now);
  const calls: Array<{ op: string; args: unknown }> = [];
  const client = await connectWriteClient(t, createStubSdk(calls));
  const token = await prepareGrant(client);
  now += 5 * 60 * 1000;

  const expired = await confirmGrant(client, token);
  assert.equal(expired.isError, true);
  assert.match(firstTextContent(expired), /expired/i);
  assert.equal((await confirmGrant(client, token)).isError, true);
  assert.equal(calls.length, 0);
});

test('cancellation and expiry preserve a failed submission for a retry with the original key', async (t) => {
  let now = Date.parse('2026-12-02T00:00:00Z');
  t.mock.method(Date, 'now', () => now);
  const attempts: Array<Parameters<OctaPointSdkPort['issue']>[0]> = [];
  const sdk = createStubSdk([]);
  sdk.issue = async (params) => {
    attempts.push(params);
    if (attempts.length === 1) {
      throw new Error('Request timed out after submission');
    }
    return { transactionId: 'tx_retry_after_expiry', pointsIssued: 50 };
  };
  const client = await connectWriteClient(t, sdk);
  const token = await prepareGrant(client);
  assert.equal((await confirmGrant(client, token)).isError, true);

  const cancelled = await confirmGrant(client, token, false);
  assert.equal(cancelled.isError, true);
  assert.match(firstTextContent(cancelled), /cannot.*cancel/i);
  now += 6 * 60 * 1000;
  await prepareGrant(client);

  const retried = await confirmGrant(client, token);
  assert.notEqual(retried.isError, true, firstTextContent(retried));
  assert.equal(JSON.parse(firstTextContent(retried)).status, 'EXECUTED');
  assert.equal(attempts.length, 2);
  assert.deepEqual(attempts[1], attempts[0]);
});

test('proposal capacity recovers by pruning expired unsubmitted grants while retaining uncertain submissions', async (t) => {
  let now = Date.parse('2026-12-02T00:00:00Z');
  t.mock.method(Date, 'now', () => now);
  const attempts: Array<Parameters<OctaPointSdkPort['issue']>[0]> = [];
  const sdk = createStubSdk([]);
  sdk.issue = async (params) => {
    attempts.push(params);
    if (attempts.length === 1) {
      throw new Error('Response lost after submission');
    }
    return { transactionId: 'tx_retained_grant', pointsIssued: 50 };
  };
  const client = await connectWriteClient(t, sdk);
  const retryToken = await prepareGrant(client);
  assert.equal((await confirmGrant(client, retryToken)).isError, true);
  const neverSubmittedToken = await prepareGrant(client);

  let reachedCapacity = false;
  for (let index = 0; index < 1100; index += 1) {
    const result = await client.callTool({
      name: 'prepare_bonus_grant',
      arguments: { customerId: 'C9', amountVnd: 50000, reason: 'Shipping delay compensation' },
    });
    if (result.isError) {
      reachedCapacity = true;
      assert.match(firstTextContent(result), /pending.*limit|too many.*proposal/i);
      break;
    }
  }
  assert.equal(reachedCapacity, true, 'Unconfirmed proposals must have a finite capacity');
  assert.equal(attempts.length, 1);

  now += 6 * 60 * 1000;
  await prepareGrant(client);
  assert.equal((await confirmGrant(client, neverSubmittedToken)).isError, true);
  const retried = await confirmGrant(client, retryToken);
  assert.notEqual(retried.isError, true, firstTextContent(retried));
  assert.equal(JSON.parse(firstTextContent(retried)).status, 'EXECUTED');
  assert.equal(attempts.length, 2);
  assert.deepEqual(attempts[1], attempts[0]);
});
