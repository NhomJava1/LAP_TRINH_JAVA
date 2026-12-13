import { spawnSync } from 'node:child_process';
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
    async campaigns() {
      calls.push({ op: 'campaigns', args: null });
      return [{ id: 'cmp_1', name: 'Summer', status: 'ACTIVE', remainingBudgetPoints: 900 }];
    },
    async issue(params) {
      calls.push({ op: 'issue', args: params });
      return { transactionId: 'tx_bonus_1', pointsIssued: 50 };
    },
    async createCampaign(params) {
      calls.push({ op: 'createCampaign', args: params });
      return { id: 'cmp_mcp_1', name: params.name, status: 'DRAFT' };
    },
    async transitionCampaign(campaignId, status) {
      calls.push({ op: 'transitionCampaign', args: { campaignId, status } });
      return { id: campaignId, status };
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

test('default MCP server exposes strictly the 5 read-only tools (FR-17)', async () => {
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
    'list_loyalty_campaigns',
  ]);

  const balResult = await client.callTool({
    name: 'get_customer_balance',
    arguments: { customerId: 'C1' },
  });
  const text = firstTextContent(balResult);
  assert.match(text, /"balance": 250/);
  assert.equal(calls[0]?.op, 'balance');

  const campaignResult = await client.callTool({ name: 'list_loyalty_campaigns', arguments: {} });
  assert.match(firstTextContent(campaignResult), /"status": "ACTIVE"/);
  assert.equal(calls[1]?.op, 'campaigns');

  await client.close();
  await server.close();
});

test('MCP prompts provide bounded customer insights and a human-reviewed campaign draft', async (t) => {
  const calls: Array<{ op: string; args: unknown }> = [];
  const server = createOctaPointMcpServer(createStubSdk(calls));
  const client = new Client({ name: 'test-prompts-client', version: '1.0.0' });
  const [clientTransport, serverTransport] = InMemoryTransport.createLinkedPair();
  t.after(async () => {
    await client.close();
    await server.close();
  });
  await Promise.all([server.connect(serverTransport), client.connect(clientTransport)]);

  const [toolsList, promptsList] = await Promise.all([client.listTools(), client.listPrompts()]);
  assert.equal(toolsList.tools.length, 5, 'prompts must not add or enable tools');
  assert.deepEqual(promptsList.prompts.map((prompt) => prompt.name).sort(), [
    'campaign_proposal_review',
    'loyalty_customer_insights',
  ]);

  const customerPrompt = promptsList.prompts.find((prompt) => prompt.name === 'loyalty_customer_insights');
  assert.deepEqual(customerPrompt?.arguments?.map((argument) => argument.name), ['customerId']);
  assert.equal(customerPrompt?.arguments?.[0]?.required, true);
  const customerResult = await client.getPrompt({
    name: 'loyalty_customer_insights',
    arguments: { customerId: 'C-123' },
  });
  const customerText = customerResult.messages.map((message) => message.content.type === 'text' ? message.content.text : '').join('\n');
  assert.match(customerText, /get_customer_balance/);
  assert.match(customerText, /list_customer_transactions/);
  assert.match(customerText, /customerId/i);
  assert.match(customerText, /evidence|observed/i);
  assert.equal(calls.length, 0, 'rendering a prompt must not execute an SDK operation');

  const campaignPrompt = promptsList.prompts.find((prompt) => prompt.name === 'campaign_proposal_review');
  assert.deepEqual(campaignPrompt?.arguments?.map(({ name, required }) => ({ name, required })), [
    { name: 'campaignGoal', required: true },
    { name: 'audienceDescription', required: true },
    { name: 'maxBudgetVnd', required: false },
    { name: 'customerIdsCsv', required: false },
  ]);
  assert.match(campaignPrompt?.arguments?.[2]?.description ?? '', /positive maximum budget in VND/i);
  assert.match(campaignPrompt?.arguments?.[3]?.description ?? '', /up to 20 customer IDs/i);
  const campaignResult = await client.getPrompt({
    name: 'campaign_proposal_review',
    arguments: {
      campaignGoal: 'Encourage a second purchase',
      audienceDescription: 'Customers who have not purchased recently',
      maxBudgetVnd: '1000000',
      customerIdsCsv: 'C-123,C-456',
    },
  });
  const campaignText = campaignResult.messages.map((message) => message.content.type === 'text' ? message.content.text : '').join('\n');
  assert.match(campaignText, /get_tenant_summary/);
  assert.match(campaignText, /get_tenant_rules/);
  assert.match(campaignText, /list_loyalty_campaigns/);
  assert.match(campaignText, /get_customer_balance/);
  assert.match(campaignText, /prepare_bonus_grant/);
  assert.match(campaignText, /confirm_bonus_grant/);
  assert.match(campaignText, /human.*approv/i);
  assert.match(campaignText, /draft/i);
  assert.match(campaignText, /active|persist/i);
  assert.equal(calls.length, 0, 'rendering a campaign prompt must not write or read tenant data');
});

test('campaign prompt rejects customer lists larger than its review bound', async (t) => {
  const server = createOctaPointMcpServer(createStubSdk([]));
  const client = new Client({ name: 'test-campaign-bound-client', version: '1.0.0' });
  const [clientTransport, serverTransport] = InMemoryTransport.createLinkedPair();
  t.after(async () => {
    await client.close();
    await server.close();
  });
  await Promise.all([server.connect(serverTransport), client.connect(clientTransport)]);

  await assert.rejects(
    client.getPrompt({
      name: 'campaign_proposal_review',
      arguments: {
        campaignGoal: 'Encourage a second purchase',
        audienceDescription: 'Customers who have not purchased recently',
        customerIdsCsv: Array.from({ length: 21 }, (_, index) => `C-${index + 1}`).join(','),
      },
    }),
    /at most 20 customer IDs/i,
  );
});

test('write-enabled MCP server enforces 2-step human confirmation before calling issue (FR-32)', async () => {
  const calls: Array<{ op: string; args: unknown }> = [];
  const server = createOctaPointMcpServer(createStubSdk(calls), { writeToolsEnabled: true });
  const client = new Client({ name: 'test-client-write', version: '1.0.0' });
  const [clientTransport, serverTransport] = InMemoryTransport.createLinkedPair();

  await Promise.all([server.connect(serverTransport), client.connect(clientTransport)]);

  const toolsList = await client.listTools();
  assert.equal(toolsList.tools.length, 11);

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

test('loyalty campaign creation and transition tools require human confirmation and block replays', async (t) => {
  const calls: Array<{ op: string; args: unknown }> = [];
  const client = await connectWriteClient(t, createStubSdk(calls));
  const nowMs = Date.now();
  const startsAt = new Date(nowMs + 24 * 60 * 60 * 1000).toISOString();
  const endsAt = new Date(nowMs + 3 * 24 * 60 * 60 * 1000).toISOString();

  const prepCampaign = await client.callTool({
    name: 'prepare_loyalty_campaign',
    arguments: {
      name: 'Flash Weekend Multiplier',
      startsAt,
      endsAt,
      totalBudgetPoints: 2000,
      multiplier: 2,
    },
  });
  assert.notEqual(prepCampaign.isError, true, firstTextContent(prepCampaign));
  const prepJson = JSON.parse(firstTextContent(prepCampaign));
  assert.equal(prepJson.status, 'AWAITING_HUMAN_CONFIRMATION');
  assert.equal(prepJson.perCustomerCapPoints, 500);
  assert.equal(prepJson.perTransactionCapPoints, 100);
  assert.equal(prepJson.multiplier, 2);
  assert.equal(calls.length, 0);

  const confirmCampaign = await client.callTool({
    name: 'confirm_loyalty_campaign',
    arguments: { confirmationToken: prepJson.confirmationToken, humanApproved: true },
  });
  const confJson = JSON.parse(firstTextContent(confirmCampaign));
  assert.equal(confJson.status, 'EXECUTED');
  assert.equal(calls.length, 1);
  assert.equal(calls[0]?.op, 'createCampaign');
  assert.deepEqual(calls[0]?.args, {
    name: 'Flash Weekend Multiplier',
    startsAt,
    endsAt,
    totalBudgetPoints: 2000,
    perCustomerCapPoints: 500,
    perTransactionCapPoints: 100,
    multiplier: 2,
    audienceCustomerIds: undefined,
  });

  const replayCampaign = await client.callTool({
    name: 'confirm_loyalty_campaign',
    arguments: { confirmationToken: prepJson.confirmationToken, humanApproved: true },
  });
  assert.equal(replayCampaign.isError, true);

  const prepTransition = await client.callTool({
    name: 'prepare_campaign_transition',
    arguments: {
      campaignId: 'cmp_mcp_1',
      status: 'SCHEDULED',
      reason: 'Merchant owner approved scheduling',
    },
  });
  const prepTransJson = JSON.parse(firstTextContent(prepTransition));
  assert.equal(prepTransJson.status, 'AWAITING_HUMAN_CONFIRMATION');

  const cancelled = await client.callTool({
    name: 'confirm_campaign_transition',
    arguments: { confirmationToken: prepTransJson.confirmationToken, humanApproved: false },
  });
  assert.equal(JSON.parse(firstTextContent(cancelled)).status, 'CANCELLED');
  assert.equal(calls.length, 1);

  const prepTransition2 = await client.callTool({
    name: 'prepare_campaign_transition',
    arguments: {
      campaignId: 'cmp_mcp_1',
      status: 'ACTIVE',
      reason: 'Activate campaign now',
    },
  });
  const token2 = JSON.parse(firstTextContent(prepTransition2)).confirmationToken as string;
  const execTransition = await client.callTool({
    name: 'confirm_campaign_transition',
    arguments: { confirmationToken: token2, humanApproved: true },
  });
  assert.equal(JSON.parse(firstTextContent(execTransition)).status, 'EXECUTED');
  assert.equal(calls.length, 2);
  assert.equal(calls[1]?.op, 'transitionCampaign');
});

test('prepare_loyalty_campaign persists CampaignService-aligned defaults when omitted', async (t) => {
  const calls: Array<{ op: string; args: unknown }> = [];
  const client = await connectWriteClient(t, createStubSdk(calls));
  const nowMs = Date.now();
  const startsAt = new Date(nowMs + 60 * 60 * 1000).toISOString();
  const endsAt = new Date(nowMs + 25 * 60 * 60 * 1000).toISOString();

  const prep = await client.callTool({
    name: 'prepare_loyalty_campaign',
    arguments: {
      name: 'Default Caps Campaign',
      startsAt,
      endsAt,
      totalBudgetPoints: 10000,
    },
  });
  assert.notEqual(prep.isError, true, firstTextContent(prep));
  const prepJson = JSON.parse(firstTextContent(prep));
  assert.equal(prepJson.perCustomerCapPoints, 500);
  assert.equal(prepJson.perTransactionCapPoints, 100);
  assert.equal(prepJson.multiplier, 1.5);

  const confirmed = await client.callTool({
    name: 'confirm_loyalty_campaign',
    arguments: { confirmationToken: prepJson.confirmationToken, humanApproved: true },
  });
  assert.notEqual(confirmed.isError, true, firstTextContent(confirmed));
  assert.equal(calls.length, 1);
  assert.deepEqual(calls[0], {
    op: 'createCampaign',
    args: {
      name: 'Default Caps Campaign',
      startsAt,
      endsAt,
      totalBudgetPoints: 10000,
      perCustomerCapPoints: 500,
      perTransactionCapPoints: 100,
      multiplier: 1.5,
      audienceCustomerIds: undefined,
    },
  });
});

test('prepare_loyalty_campaign rejects invalid caps, multipliers, and schedules matching CampaignService', async (t) => {
  const calls: Array<{ op: string; args: unknown }> = [];
  const client = await connectWriteClient(t, createStubSdk(calls));
  const nowMs = Date.now();
  const futureStart = new Date(nowMs + 2 * 60 * 60 * 1000).toISOString();
  const futureEnd = new Date(nowMs + 26 * 60 * 60 * 1000).toISOString();
  const pastStart = new Date(nowMs - 60 * 1000).toISOString();

  const invalidCases: Array<{ label: string; args: Record<string, unknown> }> = [
    {
      label: 'zero perCustomerCapPoints',
      args: { name: 'Bad Cap', startsAt: futureStart, endsAt: futureEnd, totalBudgetPoints: 1000, perCustomerCapPoints: 0 },
    },
    {
      label: 'negative perCustomerCapPoints',
      args: { name: 'Bad Cap', startsAt: futureStart, endsAt: futureEnd, totalBudgetPoints: 1000, perCustomerCapPoints: -10 },
    },
    {
      label: 'zero perTransactionCapPoints',
      args: { name: 'Bad Tx Cap', startsAt: futureStart, endsAt: futureEnd, totalBudgetPoints: 1000, perTransactionCapPoints: 0 },
    },
    {
      label: 'negative perTransactionCapPoints',
      args: { name: 'Bad Tx Cap', startsAt: futureStart, endsAt: futureEnd, totalBudgetPoints: 1000, perTransactionCapPoints: -5 },
    },
    {
      label: 'multiplier equal to 1',
      args: { name: 'Bad Mult 1', startsAt: futureStart, endsAt: futureEnd, totalBudgetPoints: 1000, multiplier: 1 },
    },
    {
      label: 'multiplier below 1',
      args: { name: 'Bad Mult 0.5', startsAt: futureStart, endsAt: futureEnd, totalBudgetPoints: 1000, multiplier: 0.5 },
    },
    {
      label: 'multiplier rounding to 1.0000 (1.00001)',
      args: { name: 'Bad Mult 1.00001', startsAt: futureStart, endsAt: futureEnd, totalBudgetPoints: 1000, multiplier: 1.00001 },
    },
    {
      label: 'multiplier above 100 (100.01)',
      args: { name: 'Bad Mult 100.01', startsAt: futureStart, endsAt: futureEnd, totalBudgetPoints: 1000, multiplier: 100.01 },
    },
    {
      label: 'multiplier above 100 (101)',
      args: { name: 'Bad Mult 101', startsAt: futureStart, endsAt: futureEnd, totalBudgetPoints: 1000, multiplier: 101 },
    },
    {
      label: 'past startsAt',
      args: { name: 'Past Start', startsAt: pastStart, endsAt: futureEnd, totalBudgetPoints: 1000 },
    },
    {
      label: 'endsAt equal to startsAt',
      args: { name: 'Zero Duration', startsAt: futureStart, endsAt: futureStart, totalBudgetPoints: 1000 },
    },
    {
      label: 'endsAt before startsAt',
      args: { name: 'Reversed Dates', startsAt: futureEnd, endsAt: futureStart, totalBudgetPoints: 1000 },
    },
    {
      label: 'invalid date string',
      args: { name: 'Invalid Date', startsAt: 'not-a-valid-date', endsAt: futureEnd, totalBudgetPoints: 1000 },
    },
    {
      label: 'timezone-less startsAt',
      args: { name: 'No Tz Date', startsAt: '2099-12-31T10:00:00', endsAt: '2099-12-31T12:00:00Z', totalBudgetPoints: 1000 },
    },
    {
      label: 'date-only startsAt',
      args: { name: 'Date Only', startsAt: '2099-12-31', endsAt: '2099-12-31T12:00:00Z', totalBudgetPoints: 1000 },
    },
    {
      label: 'whitespace-only audienceCustomerIds',
      args: { name: 'Blank Audience', startsAt: futureStart, endsAt: futureEnd, totalBudgetPoints: 1000, audienceCustomerIds: ['   '] },
    },
  ];

  for (const testCase of invalidCases) {
    const result = await client.callTool({
      name: 'prepare_loyalty_campaign',
      arguments: testCase.args,
    });
    assert.equal(result.isError, true, `Expected rejection for ${testCase.label}`);
  }

  // Multiplier 1.0001 (smallest valid scale-4 value > 1) and 100 are accepted by CampaignService
  const validMinMult = await client.callTool({
    name: 'prepare_loyalty_campaign',
    arguments: {
      name: 'Min Multiplier Campaign',
      startsAt: futureStart,
      endsAt: futureEnd,
      totalBudgetPoints: 1000,
      multiplier: 1.0001,
    },
  });
  assert.notEqual(validMinMult.isError, true, firstTextContent(validMinMult));
  assert.equal(JSON.parse(firstTextContent(validMinMult)).multiplier, 1.0001);

  const validMaxMult = await client.callTool({
    name: 'prepare_loyalty_campaign',
    arguments: {
      name: 'Max Multiplier Campaign',
      startsAt: futureStart,
      endsAt: futureEnd,
      totalBudgetPoints: 1000,
      multiplier: 100,
    },
  });
  assert.notEqual(validMaxMult.isError, true, firstTextContent(validMaxMult));
  assert.equal(JSON.parse(firstTextContent(validMaxMult)).multiplier, 100);
  assert.equal(calls.length, 0);
});

test('prepare_loyalty_campaign rejects startsAt equal to current time (startsAt == now)', async (t) => {
  const frozenNow = Date.parse('2030-01-15T12:00:00.000Z');
  t.mock.method(Date, 'now', () => frozenNow);
  const calls: Array<{ op: string; args: unknown }> = [];
  const client = await connectWriteClient(t, createStubSdk(calls));

  const equalNowResult = await client.callTool({
    name: 'prepare_loyalty_campaign',
    arguments: {
      name: 'Exact Now Start',
      startsAt: '2030-01-15T12:00:00.000Z',
      endsAt: '2030-01-16T12:00:00.000Z',
      totalBudgetPoints: 1000,
    },
  });
  assert.equal(equalNowResult.isError, true, 'startsAt == now must be rejected');

  const offsetFutureResult = await client.callTool({
    name: 'prepare_loyalty_campaign',
    arguments: {
      name: 'Offset ISO Future Start',
      startsAt: '2030-01-15T19:00:01+07:00',
      endsAt: '2030-01-16T19:00:01+07:00',
      totalBudgetPoints: 1000,
    },
  });
  assert.notEqual(offsetFutureResult.isError, true, firstTextContent(offsetFutureResult));
  assert.equal(calls.length, 0);
});

test('MCP resources expose tenant rules, summary, and campaigns over octapoint:// URIs', async (t) => {
  const calls: Array<{ op: string; args: unknown }> = [];
  const server = createOctaPointMcpServer(createStubSdk(calls), { writeToolsEnabled: false });
  const client = new Client({ name: 'test-resources-client', version: '1.0.0' });
  const [clientTransport, serverTransport] = InMemoryTransport.createLinkedPair();
  t.after(async () => {
    await client.close();
    await server.close();
  });
  await Promise.all([server.connect(serverTransport), client.connect(clientTransport)]);

  const listed = await client.listResources();
  const uris = listed.resources.map((r) => r.uri).sort();
  assert.deepEqual(uris, [
    'octapoint://tenant/campaigns',
    'octapoint://tenant/rules',
    'octapoint://tenant/summary',
  ]);

  const rulesRes = await client.readResource({ uri: 'octapoint://tenant/rules' });
  assert.equal(rulesRes.contents[0]?.mimeType, 'application/json');
  assert.equal(JSON.parse(String((rulesRes.contents[0] as { text?: string })?.text)).earnVndPerPoint, 1000);

  const summaryRes = await client.readResource({ uri: 'octapoint://tenant/summary' });
  assert.equal(JSON.parse(String((summaryRes.contents[0] as { text?: string })?.text)).circulatingPoints, 250);

  const campaignsRes = await client.readResource({ uri: 'octapoint://tenant/campaigns' });
  assert.equal(JSON.parse(String((campaignsRes.contents[0] as { text?: string })?.text))[0].id, 'cmp_1');

  assert.deepEqual(
    calls.map((c) => c.op),
    ['rules', 'summary', 'campaigns'],
  );
});

test('all 5 read-only tools declare consistent MCP readOnlyHint annotations', async (t) => {
  const server = createOctaPointMcpServer(createStubSdk([]), { writeToolsEnabled: false });
  const client = new Client({ name: 'test-annotations-client', version: '1.0.0' });
  const [clientTransport, serverTransport] = InMemoryTransport.createLinkedPair();
  t.after(async () => {
    await client.close();
    await server.close();
  });
  await Promise.all([server.connect(serverTransport), client.connect(clientTransport)]);

  const listed = await client.listTools();
  assert.equal(listed.tools.length, 5);
  for (const tool of listed.tools) {
    assert.equal(tool.annotations?.readOnlyHint, true, `${tool.name} must declare readOnlyHint=true`);
    assert.equal(tool.annotations?.destructiveHint, false, `${tool.name} must declare destructiveHint=false`);
    assert.equal(tool.annotations?.idempotentHint, true, `${tool.name} must declare idempotentHint=true`);
  }
});

test('CLI --help and --version flags exit cleanly without requiring credentials', () => {
  const helpRes = spawnSync(process.execPath, ['--import', 'tsx', 'src/index.ts', '--help'], {
    cwd: process.cwd(),
    encoding: 'utf8',
    env: { ...process.env, OCTAPOINT_API_KEY: '', OCTAPOINT_API_SECRET: '' },
  });
  assert.equal(helpRes.status, 0, helpRes.stderr);
  assert.match(helpRes.stdout, /octapoint-mcp v1\.0\.0/);
  assert.match(helpRes.stdout, /OCTAPOINT_API_KEY/);

  const verRes = spawnSync(process.execPath, ['--import', 'tsx', 'src/index.ts', '--version'], {
    cwd: process.cwd(),
    encoding: 'utf8',
    env: { ...process.env, OCTAPOINT_API_KEY: '', OCTAPOINT_API_SECRET: '' },
  });
  assert.equal(verRes.status, 0, verRes.stderr);
  assert.equal(verRes.stdout.trim(), '1.0.0');
});
