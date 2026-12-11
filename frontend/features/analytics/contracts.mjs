export async function collectAnalyticsPanels({ analytics, anomalies }) {
  const run = async (promise) => {
    try {
      const value = await promise;
      return { value, error: null };
    } catch (error) {
      return { value: null, error: error instanceof Error ? error : new Error(String(error)) };
    }
  };

  const [analyticsResult, anomaliesResult] = await Promise.all([
    run(analytics),
    run(anomalies),
  ]);

  return {
    analytics: analyticsResult,
    anomalies: anomaliesResult,
  };
}

export function redemptionRateLabel(issuedPoints, redeemedPoints) {
  if (typeof issuedPoints !== 'number' || !Number.isFinite(issuedPoints) || issuedPoints <= 0) {
    return 'Chưa có dữ liệu';
  }
  const rate = Math.round((redeemedPoints * 10000) / issuedPoints) / 100;
  return `${rate}%`;
}

export function formatDailyDate(iso) {
  if (!iso) return '—';
  const date = new Date(iso);
  if (Number.isNaN(date.getTime())) return '—';
  const yyyy = date.getUTCFullYear();
  const mm = String(date.getUTCMonth() + 1).padStart(2, '0');
  const dd = String(date.getUTCDate()).padStart(2, '0');
  return `${dd}/${mm}/${yyyy}`;
}

export function anomalySeverityStyle(severity) {
  switch (severity) {
    case 'HIGH': return 'bg-red-100 text-red-700';
    case 'MEDIUM': return 'bg-amber-100 text-amber-800';
    default: return 'bg-slate-100 text-slate-700';
  }
}

export function anomalyStatusLabel(status) {
  switch (status) {
    case 'OPEN': return 'Mở';
    case 'RELEASED': return 'Đã phát hành';
    case 'REJECTED': return 'Đã từ chối';
    default: return String(status ?? 'Chưa có trạng thái');
  }
}
