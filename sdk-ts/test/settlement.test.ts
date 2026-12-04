import assert from 'node:assert/strict';
import test from 'node:test';
import { waitForSettlement } from '../src/settlement.js';

test('rejects failed settlement immediately', async () => {
  await assert.rejects(waitForSettlement(async () => [
    { transactionId: 'issue', settlementStatus: 'FAILED' },
  ], ['issue'], { timeoutMs: 20, intervalMs: 1 }), /FAILED/);
});

test('does not accept missing transactions or empty digests', async () => {
  for (const history of [[], [{ transactionId: 'issue', settlementStatus: 'SETTLED', txDigest: '' }]]) {
    await assert.rejects(waitForSettlement(async () => history, ['issue'], {
      timeoutMs: 5, intervalMs: 1,
    }), /Timed out/);
  }
});

test('waits for both requested transactions and their digests', async () => {
  let calls = 0;
  const settled = ['issue', 'redeem'].map(transactionId => ({
    transactionId, settlementStatus: 'SETTLED', txDigest: `digest-${transactionId}`,
  }));
  const result = await waitForSettlement(async () => ++calls === 1 ? settled.slice(0, 1) : settled,
    ['issue', 'redeem'], { timeoutMs: 100, intervalMs: 1 });
  assert.equal(result.length, 2);
  assert.equal(calls, 2);
});
