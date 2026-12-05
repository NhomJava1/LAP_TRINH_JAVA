import test from 'node:test';
import assert from 'node:assert/strict';
import {
  formatLatencyMs,
  formatSuiFromMist,
  formatTps,
  normalizeMonitoringOverview,
} from '../features/monitoring/contracts.mjs';

test('normalizeMonitoringOverview classifies degraded gateway and paused gas quota accurately', () => {
  const overview = normalizeMonitoringOverview({
    gateway: { windowSeconds: 60, requestCount: 1200, tps: 20, errorRatePercent: 6.5, p50Ms: 12, p95Ms: 85, p99Ms: 140 },
    settlement: { pendingCount: 4, settledCount: 99, failedCount: 0, pausedGasQuotaCount: 2, oldestPendingAgeSeconds: 45 },
    treasury: { status: 'AVAILABLE', stale: false, network: 'testnet', suiBalanceMist: 2_500_000_000, enokiConfigured: true, sponsorProvider: 'ENOKI' },
  });

  assert.equal(overview.gateway.health, 'degraded');
  assert.equal(overview.treasury.tone, 'warning');
  assert.equal(formatTps(overview.gateway.tps), '20.00 req/s');
  assert.equal(formatLatencyMs(overview.gateway.p95Ms), '85 ms');
  assert.equal(formatSuiFromMist(overview.treasury.suiBalanceMist), '2.5000 SUI');
});
