import test from 'node:test';
import assert from 'node:assert/strict';
import { normalizeOfflineBatch, normalizeOfflineSnapshot, offlineResultTone } from '../features/offline/contracts.mjs';

test('offline contracts format result tones and snapshot expiry', () => {
  assert.equal(offlineResultTone('ACCEPTED'), 'success');
  assert.equal(offlineResultTone('CONFLICT'), 'warning');
  assert.equal(offlineResultTone('REJECTED'), 'danger');

  const futureSnap = normalizeOfflineSnapshot({
    snapshotId: 'snap_1',
    spendableBalance: 100,
    offlineSpendCap: 40,
    expiresAt: new Date(Date.now() + 60_000).toISOString(),
  });
  assert.equal(futureSnap.expired, false);

  const batch = normalizeOfflineBatch({ batchId: 'osb_1', submittedCount: 3, acceptedCount: 1, conflictCount: 1, rejectedCount: 1 });
  assert.equal(batch.submittedCount, 3);
  assert.equal(batch.conflictCount, 1);
});
