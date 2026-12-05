import test from 'node:test';
import assert from 'node:assert/strict';
import { classifyEvidenceVerification, normalizeEvidenceBundle } from '../features/evidence/contracts.mjs';

test('evidence helpers distinguish Walrus presence from full cryptographic verification', () => {
  const bundle = normalizeEvidenceBundle({
    id: 'aev_1',
    walrusBlobId: 'blob_123',
    suiTxDigest: '0xdigest',
    encryptionAlgorithm: 'AES-256-GCM',
    encryptionMode: 'LOCAL_AES_GCM',
  });
  assert.equal(bundle.hasWalrusBlob, true);

  const unverified = classifyEvidenceVerification(null, bundle);
  assert.equal(unverified.verified, false);
  assert.equal(unverified.tone, 'pending');

  const ok = classifyEvidenceVerification({ verified: true, hashMatches: true, anchorRecorded: true, walrusAccessible: false }, bundle);
  assert.equal(ok.verified, true);
  assert.equal(ok.tone, 'success');

  const tampered = classifyEvidenceVerification({ verified: false, hashMatches: false, anchorRecorded: true, error: 'SHA-256 mismatch' }, bundle);
  assert.equal(tampered.verified, false);
  assert.equal(tampered.tone, 'danger');
});
