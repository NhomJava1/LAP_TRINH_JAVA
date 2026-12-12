'use client';

import { FeedbackBanner } from '@/components/FeedbackBanner';
import { PageHeader } from '@/components/PageHeader';
import { StatusBadge } from '@/components/StatusBadge';
import {
  formatLatencyMs,
  formatSuiFromMist,
  formatTps,
  normalizeMonitoringOverview,
} from '@/features/monitoring/contracts.mjs';
import { useAsyncResource } from '@/hooks/useAsyncResource';
import { apiFetch } from '@/lib/api';
import { formatNumber } from '@/lib/formatters';

type MonitoringOverview = ReturnType<typeof normalizeMonitoringOverview>;

export default function AdminMonitoringPage() {
  const { data, loading, error, setError, reload } = useAsyncResource<MonitoringOverview | null>(
    async () => {
      const raw = await apiFetch<Record<string, unknown>>('/api/admin/monitoring/overview');
      return normalizeMonitoringOverview(raw);
    },
    {
      initialData: null,
      fallbackError: 'Không thể tải dữ liệu giám sát hạ tầng.',
    },
  );

  return (
    <div className="max-w-6xl mx-auto space-y-6">
      <PageHeader
        title="Giám sát Hạ tầng & Enoki Gas Treasury"
        subtitle="Thông lượng API Gateway (TPS), độ trễ p50/p95/p99, hàng đợi Outbox và ngân sách gas tài trợ trên Sui."
        onRefresh={() => void reload()}
        refreshing={loading}
      />

      <FeedbackBanner tone="error" message={error} onDismiss={() => setError(null)} />

      {loading || !data ? (
        <div className="text-sm text-slate-500">Đang tải số liệu giám sát...</div>
      ) : (
        <>
          <div className="grid grid-cols-1 sm:grid-cols-2 xl:grid-cols-4 gap-4">
            <div className="min-w-0 bg-white border border-slate-200 rounded-md p-4 break-words">
              <div className="text-xs text-slate-500 uppercase">API Gateway TPS ({data.gateway.windowSeconds}s)</div>
              <div className="text-2xl font-bold text-slate-900 mt-1">{formatTps(data.gateway.tps)}</div>
              <div className="text-xs text-slate-500 mt-1">{formatNumber(data.gateway.requestCount)} requests</div>
            </div>
            <div className="min-w-0 bg-white border border-slate-200 rounded-md p-4 break-words">
              <div className="text-xs text-slate-500 uppercase">Độ trễ p50 / p95 / p99</div>
              <div className="text-xl font-bold text-slate-900 mt-1">
                {formatLatencyMs(data.gateway.p50Ms)} / {formatLatencyMs(data.gateway.p95Ms)} / {formatLatencyMs(data.gateway.p99Ms)}
              </div>
              <div className="text-xs text-slate-500 mt-1">Lỗi 5xx: {data.gateway.errorRatePercent}%</div>
            </div>
            <div className="min-w-0 bg-white border border-slate-200 rounded-md p-4 break-words">
              <div className="text-xs text-slate-500 uppercase">Outbox Settlement</div>
              <div className="text-xl font-bold text-slate-900 mt-1">
                {formatNumber(data.settlement.pendingCount)} chờ · {formatNumber(data.settlement.settledCount)} xong
              </div>
              <div className="text-xs text-slate-500 mt-1">
                Tuổi chờ lâu nhất: {data.settlement.oldestPendingAgeSeconds}s · Failed: {formatNumber(data.settlement.failedCount)}
              </div>
            </div>
            <div className="min-w-0 bg-white border border-slate-200 rounded-md p-4 break-words">
              <div className="text-xs text-slate-500 uppercase">Enoki & Sui Treasury</div>
              <div className="text-xl font-bold text-slate-900 mt-1">
                {data.treasury.status === 'AVAILABLE'
                  ? formatSuiFromMist(data.treasury.suiBalanceMist)
                  : 'Không kết nối Signer'}
              </div>
              <div className="text-xs text-slate-500 mt-1">
                Provider: {data.treasury.sponsorProvider} · Network: {data.treasury.network}
              </div>
            </div>
          </div>

          <div className="grid grid-cols-1 lg:grid-cols-2 gap-6">
            <div className="min-w-0 bg-white border border-slate-200 rounded-md p-5 space-y-2 text-sm">
              <h2 className="font-semibold text-slate-900">Chi tiết Signer & Enoki Gas Sponsorship</h2>
              <div className="flex flex-wrap justify-between gap-2 border-b border-slate-100 py-1.5">
                <span className="text-slate-500">Trạng thái kết nối Signer</span>
                <StatusBadge tone={data.treasury.status === 'AVAILABLE' ? 'success' : 'warning'}>
                  {data.treasury.status}
                </StatusBadge>
              </div>
              <div className="flex flex-wrap justify-between gap-2 border-b border-slate-100 py-1.5">
                <span className="text-slate-500">Enoki API Configured</span>
                <span className="font-medium break-words">
                  {data.treasury.enokiConfigured ? 'Có (ENOKI)' : 'Chưa cấu hình (Local Sponsor)'}
                </span>
              </div>
              <div className="flex flex-wrap justify-between gap-2 border-b border-slate-100 py-1.5">
                <span className="text-slate-500">Paused Gas Quota Outbox</span>
                <span className="font-medium">{formatNumber(data.settlement.pausedGasQuotaCount)}</span>
              </div>
              <div className="flex flex-wrap justify-between gap-2 py-1.5 min-w-0">
                <span className="text-slate-500">Signer / Package</span>
                <span className="font-mono text-xs break-all text-left sm:text-right min-w-0 max-w-full" title={String(data.treasury.packageId ?? '')}>
                  {data.treasury.packageId ?? 'Chưa deploy package'}
                </span>
              </div>
              {data.treasury.error && (
                <div className="p-2.5 rounded bg-amber-50 border border-amber-200 text-amber-800 text-xs break-words">
                  {data.treasury.error}
                </div>
              )}
            </div>

            <div className="min-w-0 bg-white border border-slate-200 rounded-md p-5 space-y-3 text-sm">
              <h2 className="font-semibold text-slate-900">Bộ đếm Hệ thống &amp; Bộ nhớ đệm</h2>
              {(() => {
                const counters = (data.counters ?? {}) as Record<string, unknown>;
                const num = (key: string) => {
                  const val = Number(counters[key] ?? 0);
                  return Number.isFinite(val) ? val : 0;
                };
                const issued = num('creditsIssuedCount');
                const redeemed = num('creditsRedeemedCount');
                const settled = num('settlementSettledCount');
                const failed = num('settlementFailedCount');
                const avgMs = num('settlementAvgDurationMs');
                const hmacRejected = num('hmacRejectedCount');
                const anomalies = num('anomaliesDetectedCount');
                const cacheHits = num('balanceCacheHitsCount');
                const cacheMisses = num('balanceCacheMissesCount');
                const cacheTotal = cacheHits + cacheMisses;
                const cacheValue =
                  cacheTotal > 0
                    ? `${formatNumber(cacheHits)} / ${formatNumber(cacheMisses)} (${Math.round((cacheHits * 100) / cacheTotal)}%)`
                    : `${formatNumber(cacheHits)} / ${formatNumber(cacheMisses)}`;

                const counterCards = [
                  { label: 'Cấp điểm (Issue)', value: formatNumber(issued), tone: 'text-slate-900' },
                  { label: 'Đổi điểm (Redeem)', value: formatNumber(redeemed), tone: 'text-slate-900' },
                  { label: 'Đồng bộ Sui thành công', value: formatNumber(settled), tone: 'text-emerald-700' },
                  {
                    label: 'Đồng bộ thất bại (tích lũy)',
                    value: formatNumber(failed),
                    tone: failed > 0 ? 'text-red-700' : 'text-slate-700',
                  },
                  {
                    label: 'Thời gian đồng bộ TB',
                    value: `${avgMs.toLocaleString('en-US', { maximumFractionDigits: 1 })} ms`,
                    tone: 'text-slate-900',
                  },
                  {
                    label: 'Request HMAC bị từ chối',
                    value: formatNumber(hmacRejected),
                    tone: hmacRejected > 0 ? 'text-amber-700' : 'text-slate-700',
                  },
                  {
                    label: 'Cảnh báo bất thường',
                    value: formatNumber(anomalies),
                    tone: anomalies > 0 ? 'text-amber-700' : 'text-slate-700',
                  },
                  { label: 'Cache số dư (Hit / Miss)', value: cacheValue, tone: 'text-slate-900' },
                ];

                return (
                  <div className="grid grid-cols-2 sm:grid-cols-3 gap-2.5">
                    {counterCards.map((card) => (
                      <div
                        key={card.label}
                        className="min-w-0 rounded-lg border border-slate-200 bg-slate-50/70 p-3"
                      >
                        <div className="text-[11px] font-medium text-slate-500 break-words">{card.label}</div>
                        <div className={`mt-1 text-base font-bold break-words ${card.tone}`}>{card.value}</div>
                      </div>
                    ))}
                  </div>
                );
              })()}
              <details className="pt-2 border-t border-slate-100">
                <summary className="cursor-pointer text-xs font-medium text-slate-500 hover:text-slate-700">
                  Xem JSON kỹ thuật
                </summary>
                <pre className="mt-2 bg-slate-50 border border-slate-200 rounded p-3 text-xs min-w-0 max-w-full overflow-x-auto overflow-y-auto max-h-60 whitespace-pre-wrap break-words">
                  {JSON.stringify(data.counters, null, 2)}
                </pre>
              </details>
            </div>
          </div>
        </>
      )}
    </div>
  );
}
