import assert from 'node:assert/strict';
import test from 'node:test';
import { OfflineCreditQueue } from '../src/index.js';

function gate() {
  let resolve!: () => void;
  const promise = new Promise<void>((done) => { resolve = done; });
  return { promise, resolve };
}

test('a failed ISSUE blocks later operations and retries with the original keys', async () => {
  const queue = new OfflineCreditQueue();
  const issue = queue.enqueueIssue({ customerId: 'C1', amountVnd: 10000, idempotencyKey: 'issue-1' });
  const redeem = queue.enqueueRedeem({ customerId: 'C1', pointsToRedeem: 5, idempotencyKey: 'redeem-2' });
  const sent: string[] = [];
  const first = await queue.flush({
    async issue(params) {
      sent.push(params.idempotencyKey!);
      throw 'offline';
    },
    async redeem(params) {
      sent.push(params.idempotencyKey!);
    },
  });

  assert.deepEqual(first, {
    processed: 0,
    remaining: 2,
    errors: [{ idempotencyKey: 'issue-1', message: 'offline' }],
  });
  assert.deepEqual(sent, ['issue-1']);
  assert.deepEqual(queue.peekAll(), [issue, redeem]);

  const second = await queue.flush({
    async issue(params) { sent.push(params.idempotencyKey!); },
    async redeem(params) { sent.push(params.idempotencyKey!); },
  });

  assert.deepEqual(second, { processed: 2, remaining: 0, errors: [] });
  assert.deepEqual(sent, ['issue-1', 'issue-1', 'redeem-2']);
});

test('overlapping flushes share delivery and use the first client', { timeout: 5000 }, async () => {
  const queue = new OfflineCreditQueue();
  queue.enqueueIssue({ customerId: 'C1', amountVnd: 10000, idempotencyKey: 'issue-1' });
  queue.enqueueRedeem({ customerId: 'C1', pointsToRedeem: 5, idempotencyKey: 'redeem-2' });
  const started = gate();
  const release = gate();
  const sent: string[] = [];
  const first = queue.flush({
    async issue(params) {
      sent.push(params.idempotencyKey!);
      started.resolve();
      await release.promise;
    },
    async redeem(params) { sent.push(params.idempotencyKey!); },
  });
  await started.promise;
  const overlapping = queue.flush({
    async issue() { sent.push('duplicate ISSUE'); },
    async redeem() { sent.push('duplicate REDEEM'); },
  });
  release.resolve();
  const reports = await Promise.all([first, overlapping]);

  assert.deepEqual(sent, ['issue-1', 'redeem-2']);
  assert.deepEqual(reports, [
    { processed: 2, remaining: 0, errors: [] },
    { processed: 2, remaining: 0, errors: [] },
  ]);
  assert.equal(queue.size(), 0);
});

test('a flush requested synchronously by the client shares the active delivery', async () => {
  const queue = new OfflineCreditQueue();
  queue.enqueueIssue({ customerId: 'C1', amountVnd: 10000, idempotencyKey: 'issue-1' });
  const sent: string[] = [];
  let overlapping: ReturnType<OfflineCreditQueue['flush']> | undefined;
  const first = await queue.flush({
    async issue(params) {
      sent.push(params.idempotencyKey!);
      overlapping = queue.flush({
        async issue() { sent.push('duplicate ISSUE'); },
        async redeem() { sent.push('duplicate REDEEM'); },
      });
    },
    async redeem() {},
  });

  assert.deepEqual(sent, ['issue-1']);
  assert.deepEqual(first, { processed: 1, remaining: 0, errors: [] });
  assert.deepEqual(await overlapping, first);
});

test('operations enqueued during a flush wait for the next flush', { timeout: 5000 }, async () => {
  const queue = new OfflineCreditQueue();
  queue.enqueueIssue({ customerId: 'C1', amountVnd: 10000, idempotencyKey: 'issue-1' });
  queue.enqueueRedeem({ customerId: 'C1', pointsToRedeem: 5, idempotencyKey: 'redeem-2' });
  const started = gate();
  const release = gate();
  const sent: string[] = [];
  const client = {
    async issue(params: { idempotencyKey?: string }) {
      sent.push(params.idempotencyKey!);
      started.resolve();
      await release.promise;
    },
    async redeem(params: { idempotencyKey?: string }) { sent.push(params.idempotencyKey!); },
  };
  const first = queue.flush(client);
  await started.promise;
  const added = queue.enqueueIssue({ customerId: 'C2', amountVnd: 20000, idempotencyKey: 'issue-3' });
  const overlapping = queue.flush(client);
  release.resolve();
  const reports = await Promise.all([first, overlapping]);

  assert.deepEqual(reports, [
    { processed: 2, remaining: 1, errors: [] },
    { processed: 2, remaining: 1, errors: [] },
  ]);
  assert.deepEqual(sent, ['issue-1', 'redeem-2']);
  assert.deepEqual(queue.peekAll(), [added]);

  assert.deepEqual(await queue.flush(client), { processed: 1, remaining: 0, errors: [] });
  assert.deepEqual(sent, ['issue-1', 'redeem-2', 'issue-3']);
});

test('overlapping failures retain the failed batch before newly enqueued operations', { timeout: 5000 }, async () => {
  const queue = new OfflineCreditQueue();
  const failed = queue.enqueueRedeem({ customerId: 'C1', pointsToRedeem: 5, idempotencyKey: 'redeem-1' });
  const unprocessed = queue.enqueueIssue({ customerId: 'C2', amountVnd: 20000, idempotencyKey: 'issue-2' });
  const started = gate();
  const release = gate();
  const sent: string[] = [];
  const client = {
    async issue(params: { idempotencyKey?: string }) { sent.push(params.idempotencyKey!); },
    async redeem(params: { idempotencyKey?: string }) {
      sent.push(params.idempotencyKey!);
      started.resolve();
      await release.promise;
      throw new Error('offline');
    },
  };
  const first = queue.flush(client);
  await started.promise;
  const added = queue.enqueueRedeem({ customerId: 'C2', pointsToRedeem: 1, idempotencyKey: 'redeem-3' });
  const overlapping = queue.flush(client);
  release.resolve();
  const reports = await Promise.all([first, overlapping]);

  assert.deepEqual(sent, ['redeem-1']);
  assert.deepEqual(reports, [
    { processed: 0, remaining: 3, errors: [{ idempotencyKey: 'redeem-1', message: 'offline' }] },
    { processed: 0, remaining: 3, errors: [{ idempotencyKey: 'redeem-1', message: 'offline' }] },
  ]);
  assert.deepEqual(queue.peekAll(), [failed, unprocessed, added]);

  const retried: string[] = [];
  assert.deepEqual(await queue.flush({
    async issue(params) { retried.push(params.idempotencyKey!); },
    async redeem(params) { retried.push(params.idempotencyKey!); },
  }), { processed: 3, remaining: 0, errors: [] });
  assert.deepEqual(retried, ['redeem-1', 'issue-2', 'redeem-3']);
});

test('enqueue results and peek snapshots cannot mutate stored payloads or idempotency keys', async () => {
  const queue = new OfflineCreditQueue();
  const params = { customerId: 'C1', amountVnd: 10000, idempotencyKey: 'issue-1' };
  const issue = queue.enqueueIssue(params);
  const redeem = queue.enqueueRedeem({ customerId: 'C1', pointsToRedeem: 5, idempotencyKey: 'redeem-2' });
  params.customerId = 'changed input';
  issue.idempotencyKey = 'changed return key';
  issue.params.customerId = 'changed return payload';
  redeem.params.idempotencyKey = 'changed redeem key';
  const snapshot = queue.peekAll();
  snapshot[0]!.type = 'REDEEM';
  snapshot[1]!.params.customerId = 'changed snapshot';
  const sent: unknown[] = [];

  assert.deepEqual(await queue.flush({
    async issue(request) { sent.push({ type: 'ISSUE', ...request }); },
    async redeem(request) { sent.push({ type: 'REDEEM', ...request }); },
  }), { processed: 2, remaining: 0, errors: [] });
  assert.deepEqual(sent, [
    { type: 'ISSUE', customerId: 'C1', amountVnd: 10000, idempotencyKey: 'issue-1' },
    { type: 'REDEEM', customerId: 'C1', pointsToRedeem: 5, idempotencyKey: 'redeem-2' },
  ]);
});

test('client mutation on failure cannot alter the original operation retried', async () => {
  const queue = new OfflineCreditQueue();
  queue.enqueueIssue({ customerId: 'C1', amountVnd: 10000, idempotencyKey: 'issue-1' });
  assert.deepEqual(await queue.flush({
    async issue(params) {
      params.customerId = 'changed by client';
      params.idempotencyKey = 'changed by client';
      throw new Error('offline');
    },
    async redeem() {},
  }), {
    processed: 0,
    remaining: 1,
    errors: [{ idempotencyKey: 'issue-1', message: 'offline' }],
  });
  const sent: unknown[] = [];

  assert.deepEqual(await queue.flush({
    async issue(params) { sent.push(params); },
    async redeem() {},
  }), { processed: 1, remaining: 0, errors: [] });
  assert.deepEqual(sent, [{ customerId: 'C1', amountVnd: 10000, idempotencyKey: 'issue-1' }]);
});
