export function formatLatencyMs(value) {
  const num = Number(value);
  if (!Number.isFinite(num) || num < 0) return '0 ms';
  return `${Math.round(num)} ms`;
}

export function formatTps(value) {
  const num = Number(value);
  if (!Number.isFinite(num) || num < 0) return '0.00 req/s';
  return `${num.toFixed(2)} req/s`;
}

export function formatSuiFromMist(mist) {
  const num = Number(mist);
  if (!Number.isFinite(num) || num < 0) return '0.0000 SUI';
  return `${(num / 1_000_000_000).toFixed(4)} SUI`;
}

export function normalizeMonitoringOverview(raw = {}) {
  const gateway = raw?.gateway ?? {};
  const settlement = raw?.settlement ?? {};
  const treasury = raw?.treasury ?? {};
  const counters = raw?.counters ?? {};

  const errorRatePercent = Number(gateway.errorRatePercent ?? 0);
  const oldestPendingAgeSeconds = Number(settlement.oldestPendingAgeSeconds ?? 0);
  const pausedGasQuotaCount = Number(settlement.pausedGasQuotaCount ?? 0);
  const treasuryAvailable = treasury.status === 'AVAILABLE' && treasury.stale !== true;

  let gatewayHealth = 'healthy';
  if (errorRatePercent >= 5 || Number(gateway.p95Ms ?? 0) >= 500) {
    gatewayHealth = 'degraded';
  } else if (errorRatePercent >= 1 || Number(gateway.p95Ms ?? 0) >= 150) {
    gatewayHealth = 'elevated';
  }

  let treasuryTone = 'unavailable';
  if (treasuryAvailable && pausedGasQuotaCount === 0) {
    treasuryTone = 'healthy';
  } else if (treasuryAvailable && pausedGasQuotaCount > 0) {
    treasuryTone = 'warning';
  }

  return {
    gateway: {
      windowSeconds: Number(gateway.windowSeconds ?? 60),
      requestCount: Number(gateway.requestCount ?? 0),
      tps: Number(gateway.tps ?? 0),
      errorRatePercent,
      p50Ms: Number(gateway.p50Ms ?? 0),
      p95Ms: Number(gateway.p95Ms ?? 0),
      p99Ms: Number(gateway.p99Ms ?? 0),
      health: gatewayHealth,
    },
    settlement: {
      pendingCount: Number(settlement.pendingCount ?? 0),
      settledCount: Number(settlement.settledCount ?? 0),
      failedCount: Number(settlement.failedCount ?? 0),
      pausedGasQuotaCount,
      oldestPendingAgeSeconds,
    },
    treasury: {
      status: treasury.status ?? 'UNAVAILABLE',
      stale: Boolean(treasury.stale),
      network: treasury.network ?? 'unknown',
      packageId: treasury.packageId ?? null,
      signerAddress: treasury.signerAddress ?? null,
      suiBalanceMist: treasury.suiBalanceMist ?? 0,
      enokiConfigured: Boolean(treasury.enokiConfigured),
      sponsorProvider: treasury.sponsorProvider ?? 'UNAVAILABLE',
      error: treasury.error ?? null,
      tone: treasuryTone,
    },
    counters,
    lastUpdatedAt: raw?.lastUpdatedAt ?? null,
  };
}
