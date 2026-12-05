import assert from 'node:assert/strict';
import test from 'node:test';
import { collectAnalyticsPanels, redemptionRateLabel } from '../features/analytics/contracts.mjs';

test('analytics and anomaly panels preserve successful data when the other endpoint fails', async () => {
  const result = await collectAnalyticsPanels({
    analytics: Promise.resolve({ totalIssuedPoints: 120, totalExpiredPoints: 7 }),
    anomalies: Promise.reject(new Error('anomaly endpoint unavailable')),
  });
  assert.equal(result.analytics.value.totalExpiredPoints, 7);
  assert.equal(result.anomalies.error.message, 'anomaly endpoint unavailable');
});

test('redemption rate is unavailable with zero issued denominator', () => {
  assert.equal(redemptionRateLabel(0, 0), 'Chưa có dữ liệu');
  assert.equal(redemptionRateLabel(100, 20), '20%');
});
