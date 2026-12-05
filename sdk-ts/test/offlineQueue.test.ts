import assert from 'node:assert/strict';
import { mkdtemp, readFile, rm, stat, writeFile } from 'node:fs/promises';
import os from 'node:os';
import path from 'node:path';
import test from 'node:test';
import {
  DurableOfflineCreditQueue,
  EncryptedFileOfflineQueueStorage,
  OfflineCreditQueue,
  type OfflineQueueStorage,
} from '../src/index.js';

class MemoryQueueStorage implements OfflineQueueStorage {
  snapshot: unknown;
  failNextSave: Error | undefined;

  async load(): Promise<unknown> {
    return this.snapshot;
  }

  async save(snapshot: Parameters<OfflineQueueStorage['save']>[0]): Promise<void> {
    if (this.failNextSave) {
      const error = this.failNextSave;
      this.failNextSave = undefined;
      throw error;
    }
    this.snapshot = structuredClone(snapshot);
  }
}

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

test('durable queue recovers persisted ISSUE and REDEEM operations in FIFO order', async () => {
  const storage = new MemoryQueueStorage();
  const first = await DurableOfflineCreditQueue.open(storage);
  const issue = await first.enqueueIssue({ customerId: 'C1', amountVnd: 10000, idempotencyKey: 'issue-1' });
  const redeem = await first.enqueueRedeem({ customerId: 'C1', pointsToRedeem: 5, idempotencyKey: 'redeem-2' });

  const recovered = await DurableOfflineCreditQueue.open(storage);
  assert.deepEqual(recovered.peekAll(), [issue, redeem]);
  assert.equal(recovered.size(), 2);
  assert.equal('completed' in redeem, false);

  const delivered: string[] = [];
  assert.deepEqual(await recovered.flush({
    async issue(params) { delivered.push(`ISSUE:${params.idempotencyKey}`); },
    async redeem(params) { delivered.push(`REDEEM:${params.idempotencyKey}`); },
  }), { processed: 2, remaining: 0, errors: [] });
  assert.deepEqual(delivered, ['ISSUE:issue-1', 'REDEEM:redeem-2']);
  assert.deepEqual((await DurableOfflineCreditQueue.open(storage)).peekAll(), []);
});

test('durable enqueue save failure leaves the prior queue intact', async () => {
  const storage = new MemoryQueueStorage();
  const queue = await DurableOfflineCreditQueue.open(storage);
  const issue = await queue.enqueueIssue({ customerId: 'C1', amountVnd: 10000, idempotencyKey: 'issue-1' });
  storage.failNextSave = new Error('disk full');

  await assert.rejects(
    queue.enqueueRedeem({ customerId: 'C1', pointsToRedeem: 5, idempotencyKey: 'redeem-2' }),
    /disk full/,
  );
  assert.deepEqual(queue.peekAll(), [issue]);
  assert.deepEqual((await DurableOfflineCreditQueue.open(storage)).peekAll(), [issue]);
});

test('durable enqueue snapshots caller parameters before awaiting storage', async () => {
  const queue = await DurableOfflineCreditQueue.open(new MemoryQueueStorage());
  const params = { customerId: 'C1', amountVnd: 10000, idempotencyKey: 'issue-1' };
  const pending = queue.enqueueIssue(params);
  params.customerId = 'mutated after enqueue';

  assert.equal((await pending).params.customerId, 'C1');
  assert.equal(queue.peekAll()[0]?.params.customerId, 'C1');
});

test('durable overlapping flushes share one delivery and one report', { timeout: 5000 }, async () => {
  const queue = await DurableOfflineCreditQueue.open(new MemoryQueueStorage());
  await queue.enqueueIssue({ customerId: 'C1', amountVnd: 10000, idempotencyKey: 'issue-1' });
  const started = gate();
  const release = gate();
  const sent: string[] = [];
  const first = queue.flush({
    async issue(params) { sent.push(params.idempotencyKey!); started.resolve(); await release.promise; },
    async redeem() {},
  });
  await started.promise;
  const overlapping = queue.flush({
    async issue() { sent.push('duplicate'); },
    async redeem() {},
  });
  release.resolve();

  const reports = await Promise.all([first, overlapping]);
  assert.deepEqual(sent, ['issue-1']);
  assert.deepEqual(reports, [
    { processed: 1, remaining: 0, errors: [] },
    { processed: 1, remaining: 0, errors: [] },
  ]);
});

test('durable flush retries the same idempotency key after an uncertain save outcome', async () => {
  const storage = new MemoryQueueStorage();
  const queue = await DurableOfflineCreditQueue.open(storage);
  await queue.enqueueRedeem({ customerId: 'C1', pointsToRedeem: 5, idempotencyKey: 'redeem-uncertain' });
  storage.failNextSave = new Error('ack save failed');
  const delivered: string[] = [];

  assert.deepEqual(await queue.flush({
    async issue() {},
    async redeem(params) { delivered.push(params.idempotencyKey!); },
  }), {
    processed: 0,
    remaining: 1,
    errors: [{ idempotencyKey: 'redeem-uncertain', message: 'ack save failed' }],
  });
  assert.equal(queue.size(), 1);
  assert.deepEqual((await DurableOfflineCreditQueue.open(storage)).peekAll().map((op) => op.idempotencyKey), ['redeem-uncertain']);

  assert.deepEqual(await queue.flush({
    async issue() {},
    async redeem(params) { delivered.push(params.idempotencyKey!); },
  }), { processed: 1, remaining: 0, errors: [] });
  assert.deepEqual(delivered, ['redeem-uncertain', 'redeem-uncertain']);
});

test('encrypted file storage rejects a tampered snapshot and keeps file permissions restrictive', async () => {
  const directory = await mkdtemp(path.join(os.tmpdir(), 'octapoint-offline-'));
  const file = path.join(directory, 'queue.json');
  const key = Buffer.alloc(32, 7);
  try {
    const storage = new EncryptedFileOfflineQueueStorage(file, key);
    const queue = await DurableOfflineCreditQueue.open(storage);
    await queue.enqueueIssue({ customerId: 'C1', amountVnd: 10000, idempotencyKey: 'issue-1' });
    assert.deepEqual((await DurableOfflineCreditQueue.open(storage)).peekAll().map((op) => op.idempotencyKey), ['issue-1']);
    const encoded = await readFile(file);
    const envelope = JSON.parse(encoded.toString('utf8')) as { ciphertext: string };
    const damaged = Buffer.from(envelope.ciphertext, 'base64');
    damaged[0] = damaged[0]! ^ 1;
    await writeFile(file, JSON.stringify({ ...envelope, ciphertext: damaged.toString('base64') }));

    await assert.rejects(DurableOfflineCreditQueue.open(storage), /invalid|tampered/i);
    if (process.platform !== 'win32') {
      assert.equal((await stat(file)).mode & 0o077, 0);
    }
  } finally {
    await rm(directory, { recursive: true, force: true });
  }
});

import { OfflineAuthorizationError, OfflinePosManager } from '../src/index.js';

test('OfflinePosManager enforces spend cap and expiry locally and syncs ACCEPTED/CONFLICT/REJECTED items', async () => {
  const queue = await DurableOfflineCreditQueue.open(new MemoryQueueStorage());
  const manager = new OfflinePosManager(queue);

  const now = new Date('2026-12-05T10:00:00Z');
  manager.setSnapshot({
    snapshotId: 'snap_1',
    tenantId: 'ten_1',
    customerId: 'C_POS',
    deviceId: 'POS-1',
    spendableBalance: 100,
    offlineSpendCap: 40,
    version: 1,
    asOf: '2026-12-05T09:50:00Z',
    expiresAt: '2026-12-05T11:00:00Z',
    signatureHex: 'sig',
  });

  const first = await manager.enqueueSafeRedeem(
    { customerId: 'C_POS', pointsToRedeem: 25, orderId: 'ORD-1', idempotencyKey: 'off-1', deviceId: 'POS-1' },
    now,
  );
  assert.equal(first.remainingCapAfter, 15);

  await assert.rejects(
    manager.enqueueSafeRedeem(
      { customerId: 'C_POS', pointsToRedeem: 20, orderId: 'ORD-2', idempotencyKey: 'off-2', deviceId: 'POS-1' },
      now,
    ),
    (err: unknown) => err instanceof OfflineAuthorizationError && err.code === 'OFFLINE_CAP_EXCEEDED',
  );

  await assert.rejects(
    manager.enqueueSafeRedeem(
      { customerId: 'C_POS', pointsToRedeem: 5, orderId: 'ORD-3', idempotencyKey: 'off-3', deviceId: 'POS-1' },
      new Date('2026-12-05T11:05:00Z'),
    ),
    (err: unknown) => err instanceof OfflineAuthorizationError && err.code === 'SNAPSHOT_EXPIRED',
  );

  const synced = await manager.syncBatch(
    {
      async syncOfflineBatch(payload) {
        assert.equal(payload.deviceId, 'POS-1');
        assert.equal(payload.snapshotId, 'snap_1');
        assert.equal(payload.operations.length, 1);
        return {
          batchId: 'osb_1',
          snapshotId: 'snap_1',
          deviceId: 'POS-1',
          submittedCount: 1,
          acceptedCount: 0,
          rejectedCount: 0,
          conflictCount: 1,
          results: [
            {
              operationId: 'off-1',
              idempotencyKey: 'off-1',
              status: 'CONFLICT',
              reasonCode: 'ONLINE_OFFLINE_BALANCE_CONFLICT',
            },
          ],
        };
      },
    },
    'POS-1',
    'snap_1',
  );
  assert.equal(synced.conflictCount, 1);
  assert.equal(queue.size(), 0);
});
