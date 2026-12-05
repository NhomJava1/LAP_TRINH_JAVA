import test from 'node:test';
import assert from 'node:assert/strict';
import {
  anomalyStatusStyle,
  buildFraudReviewRequest,
  formatMinorCurrency,
  normalizeAdminBillingOverview,
} from '../features/admin/contracts.mjs';

test('fraud review and admin billing helpers validate inputs and format metrics', () => {
  assert.deepEqual(
    buildFraudReviewRequest({ action: 'release', reason: 'Verified POS invoice', expectedVersion: 2 }),
    { action: 'RELEASE', reason: 'Verified POS invoice', expectedVersion: 2 },
  );
  assert.throws(() => buildFraudReviewRequest({ action: 'INVALID', reason: 'test' }));
  assert.throws(() => buildFraudReviewRequest({ action: 'REJECT', reason: 'no' }));
  assert.equal(anomalyStatusStyle('OPEN'), 'warning');
  assert.equal(anomalyStatusStyle('REJECTED'), 'danger');

  assert.equal(formatMinorCurrency(19900, 'usd'), '199.00 USD');
  const overview = normalizeAdminBillingOverview({ provider: 'STRIPE', succeededPaymentsCount: 4 });
  assert.equal(overview.provider, 'STRIPE');
  assert.equal(overview.succeededPaymentsCount, 4);
});
