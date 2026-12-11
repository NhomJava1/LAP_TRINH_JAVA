'use client';

import { useCallback, useEffect, useMemo, useState } from 'react';
import { apiFetch } from '@/lib/api';
import { formatPoints } from '@/lib/formatters.mjs';
import { collectAnalyticsPanels, formatDailyDate, redemptionRateLabel } from '@/features/analytics/contracts.mjs';
import { formatMinorCurrency, normalizeAdminBillingOverview } from '@/features/admin/contracts.mjs';

interface AnalyticsData {
  activeMerchantsCount?: number;
  totalTransactions: number;
  issueTransactions: number;
  redeemTransactions: number;
  totalIssuedPoints: number;
  totalRedeemedPoints: number;
  totalExpiredPoints?: number;
  redemptionRatePercent: number;
  daily: Array<{
    date: string;
    issuedPoints: number;
    redeemedPoints: number;
    expiredPoints?: number;
    transactionCount: number;
    redemptionVelocityPercent?: number;
  }>;
  topCustomers: Array<{
    customerId: string;
    balance: number;
    lifetimeEarnedPoints: number;
  }>;
}

interface AnomalyItem {
  id: string;
  customerId: string | null;
  transactionId: string | null;
  ruleCode: string;
  severity: string;
  description: string;
  status: string;
  createdAt: string | null;
}

export default function AdminAnalyticsPage() {
  const [analytics, setAnalytics] = useState<AnalyticsData | null>(null);
  const [anomalies, setAnomalies] = useState<AnomalyItem[]>([]);
  const [billing, setBilling] = useState<ReturnType<typeof normalizeAdminBillingOverview> | null>(null);
  const [, setLoading] = useState(true);
  const [error, setError] = useState<string | null>(null);

  const loadData = useCallback(() => {
    setLoading(true);
    setError(null);
    Promise.all([
      collectAnalyticsPanels({
        analytics: apiFetch<AnalyticsData>('/api/admin/analytics'),
        anomalies: apiFetch<AnomalyItem[]>('/api/admin/anomalies'),
      }),
      apiFetch<Record<string, unknown>>('/api/admin/billing/overview').catch(() => null),
    ])
      .then(([{ analytics: panel, anomalies: panelAnomalies }, billingRaw]) => {
        setAnalytics(panel.value ?? null);
        setAnomalies(panelAnomalies.value ?? []);
        setBilling(billingRaw ? normalizeAdminBillingOverview(billingRaw) : null);
        if (panel.error) setError(panel.error.message);
      })
      .catch((err) => {
        setError(err instanceof Error ? err.message : 'Không thể tải dữ liệu phân tích Admin');
      })
      .finally(() => {
        setLoading(false);
      });
  }, []);

  useEffect(() => {
    const timer = window.setTimeout(() => void loadData(), 0);
    return () => window.clearTimeout(timer);
  }, [loadData]);

  const maxDaily = useMemo(() => {
    const values = analytics?.daily?.flatMap((d) =>
      [d.issuedPoints, d.redeemedPoints, Number(d.expiredPoints ?? 0)]
    ) ?? [];
    return Math.max(1, ...values);
  }, [analytics]);

  return (
    <div className="max-w-6xl mx-auto space-y-6">
      <div className="flex flex-wrap items-center justify-between gap-4">
        <div className="min-w-0">
          <h1 className="text-2xl font-bold text-slate-900">Analytics &amp; Cảnh báo hệ thống (Admin)</h1>
          <p className="text-sm text-slate-500 mt-1">
            Lưu lượng điểm toàn hệ thống, tỷ lệ quy đổi và các giao dịch bất thường.
          </p>
        </div>
        <button
          onClick={loadData}
          className="px-3 py-1.5 rounded-lg border border-slate-300 bg-white text-sm hover:bg-slate-50 whitespace-nowrap"
        >
          Làm mới
        </button>
      </div>

      {error && <div className="p-4 rounded-lg bg-amber-50 border border-amber-200 text-amber-900 text-sm">{error}</div>}

      {analytics && (
        <>
          <div className="grid grid-cols-1 sm:grid-cols-2 lg:grid-cols-3 xl:grid-cols-5 gap-4">
            <div className="min-w-0 bg-white p-5 rounded-xl border border-slate-200 shadow-sm">
              <div className="text-xs font-medium text-slate-500 uppercase">Tổng giao dịch</div>
              <div className="text-2xl xl:text-3xl font-bold text-slate-900 mt-2 break-words">{analytics.totalTransactions}</div>
              <div className="text-xs text-slate-500 mt-1 break-words">
                {analytics.issueTransactions} Issue • {analytics.redeemTransactions} Redeem
              </div>
            </div>
            <div className="min-w-0 bg-white p-5 rounded-xl border border-slate-200 shadow-sm">
              <div className="text-xs font-medium text-slate-500 uppercase">Tổng điểm đã cấp</div>
              <div className="text-2xl xl:text-3xl font-bold text-emerald-600 mt-2 break-words">{formatPoints(analytics.totalIssuedPoints)}</div>
            </div>
            <div className="min-w-0 bg-white p-5 rounded-xl border border-slate-200 shadow-sm">
              <div className="text-xs font-medium text-slate-500 uppercase">Tổng điểm đã đổi</div>
              <div className="text-2xl xl:text-3xl font-bold text-purple-600 mt-2 break-words">{formatPoints(analytics.totalRedeemedPoints)}</div>
            </div>
            <div className="min-w-0 bg-white p-5 rounded-xl border border-slate-200 shadow-sm">
              <div className="text-xs font-medium text-slate-500 uppercase">Tổng điểm hết hạn</div>
              <div className="text-2xl xl:text-3xl font-bold text-red-600 mt-2 break-words">
                {formatPoints(analytics.totalExpiredPoints ?? 0)}
              </div>
            </div>
            <div className="min-w-0 bg-white p-5 rounded-xl border border-slate-200 shadow-sm">
              <div className="text-xs font-medium text-slate-500 uppercase">Tỷ lệ Redeem / Merchants</div>
              <div className="text-2xl xl:text-3xl font-bold text-blue-600 mt-2 break-words">{redemptionRateLabel(analytics.totalIssuedPoints, analytics.totalRedeemedPoints)}</div>
              <div className="text-xs text-slate-500 mt-1 break-words">
                Active Merchants: <strong>{analytics.activeMerchantsCount ?? 0}</strong>
                {billing && Object.keys(billing.collectedRevenueByCurrencyMinor).length > 0 && (
                  <> · Thu: {Object.entries(billing.collectedRevenueByCurrencyMinor).map(([c, v]) => formatMinorCurrency(v, c)).join(' / ')}</>
                )}
              </div>
            </div>
          </div>

          <div className="grid grid-cols-1 lg:grid-cols-2 gap-6">
            <div className="min-w-0 bg-white p-5 rounded-xl border border-slate-200 shadow-sm space-y-4">
              <h2 className="font-semibold text-slate-800">Lưu lượng điểm theo ngày</h2>
              {analytics.daily.length === 0 ? (
                <p className="text-sm text-slate-500">Chưa có dữ liệu theo ngày.</p>
              ) : (
                <div className="space-y-3">
                  {analytics.daily.map((d) => (
                    <div key={d.date} className="space-y-1 text-xs">
                      <div className="flex flex-wrap items-baseline justify-between gap-x-2 gap-y-0.5 text-slate-600 font-medium">
                        <span>{formatDailyDate(d.date)}</span>
                        <span className="break-words">
                          +{d.issuedPoints} / -{d.redeemedPoints}
                          {d.expiredPoints != null ? ` / -${d.expiredPoints} hết hạn` : ''}
                          {d.redemptionVelocityPercent != null ? ` · velocity ${d.redemptionVelocityPercent}%` : ''}
                          ({d.transactionCount} tx)
                        </span>
                      </div>
                      <div className="h-2.5 w-full bg-slate-100 rounded-full overflow-hidden flex gap-0.5">
                        {(d.issuedPoints ?? 0) > 0 && (
                          <div
                            className="bg-emerald-500 h-full rounded-l-full"
                            style={{ width: `${Math.min(100, ((d.issuedPoints ?? 0) / maxDaily) * 100)}%` }}
                          />
                        )}
                        {(d.redeemedPoints ?? 0) > 0 && (
                          <div
                            className="bg-purple-500 h-full rounded-r-full"
                            style={{ width: `${Math.min(100, ((d.redeemedPoints ?? 0) / maxDaily) * 100)}%` }}
                          />
                        )}
                        {(d.expiredPoints ?? 0) > 0 && (
                          <div
                            className="bg-red-500 h-full rounded-r-full"
                            style={{ width: `${Math.min(100, ((d.expiredPoints ?? 0) / maxDaily) * 100)}%` }}
                          />
                        )}
                      </div>
                    </div>
                  ))}
                </div>
              )}
            </div>

            <div className="min-w-0 bg-white p-5 rounded-xl border border-slate-200 shadow-sm space-y-4">
              <h2 className="font-semibold text-slate-800">Top Khách hàng toàn hệ thống</h2>
              {analytics.topCustomers.length === 0 ? (
                <p className="text-sm text-slate-500">Chưa có khách hàng.</p>
              ) : (
                <div className="overflow-x-auto min-w-0">
                  <table className="w-full min-w-0 text-left text-sm">
                    <thead className="border-b border-slate-200 text-slate-600">
                      <tr>
                        <th className="py-2 pr-2 font-semibold">Customer ID</th>
                        <th className="py-2 px-2 font-semibold text-right">Số dư hiện tại</th>
                        <th className="py-2 pl-2 font-semibold text-right">Tổng tích lũy</th>
                      </tr>
                    </thead>
                    <tbody>
                      {analytics.topCustomers.map((c, idx) => (
                        <tr key={`${c.customerId}-${idx}`} className="border-b border-slate-100">
                          <td className="py-2 pr-2 font-mono text-xs break-all min-w-0">{c.customerId}</td>
                          <td className="py-2 px-2 text-right font-semibold whitespace-nowrap">{formatPoints(c.balance)}</td>
                          <td className="py-2 pl-2 text-right text-slate-500 whitespace-nowrap">{formatPoints(c.lifetimeEarnedPoints)}</td>
                        </tr>
                      ))}
                    </tbody>
                  </table>
                </div>
              )}
            </div>
          </div>
        </>
      )}

      <div className="bg-white border border-slate-200 rounded-xl overflow-hidden shadow-sm">
        <div className="px-5 py-3 border-b border-slate-200 bg-slate-50 font-semibold text-sm text-slate-700">
          Cảnh báo Giao dịch Bất thường (Toàn hệ thống)
        </div>
        <div className="md:hidden divide-y divide-slate-100">
          {anomalies.length === 0 ? (
            <div className="p-6 text-center text-sm text-slate-500">
              Không có cảnh báo bất thường nào được ghi nhận.
            </div>
          ) : (
            anomalies.map((a) => (
              <article key={a.id} className="p-4 space-y-2 min-w-0">
                <div className="flex items-start justify-between gap-2">
                  <span className="font-mono text-xs font-semibold text-slate-800 break-all">{a.ruleCode}</span>
                  <span
                    className={`shrink-0 whitespace-nowrap px-2 py-0.5 rounded text-xs font-semibold ${auditResultStyleClass(a.severity)}`}
                  >
                    {a.severity}
                  </span>
                </div>
                <div className="font-mono text-xs text-slate-500 break-all">
                  Khách hàng: {a.customerId || '-'}
                </div>
                <p className="text-sm text-slate-700 break-words">{a.description}</p>
                <div className="text-xs text-slate-500">{formatDailyDate(a.createdAt)}</div>
              </article>
            ))
          )}
        </div>
        <div className="hidden md:block overflow-x-auto">
          <table className="w-full min-w-[720px] text-left text-sm">
            <thead className="border-b border-slate-200 text-slate-600">
              <tr>
                <th className="p-4 font-semibold">Rule</th>
                <th className="p-4 font-semibold">Mức độ</th>
                <th className="p-4 font-semibold">Khách hàng</th>
                <th className="p-4 font-semibold">Mô tả</th>
                <th className="p-4 font-semibold">Thời gian</th>
              </tr>
            </thead>
            <tbody>
              {anomalies.length === 0 ? (
                <tr>
                  <td colSpan={5} className="p-6 text-center text-slate-500">
                    Không có cảnh báo bất thường nào được ghi nhận.
                  </td>
                </tr>
              ) : (
                anomalies.map((a) => (
                  <tr key={a.id} className="border-b border-slate-100">
                    <td className="p-4 font-mono text-xs font-semibold text-slate-800 break-all">{a.ruleCode}</td>
                    <td className="p-4">
                      <span
                        className={`px-2 py-0.5 rounded text-xs font-semibold whitespace-nowrap ${auditResultStyleClass(a.severity)}`}
                      >
                        {a.severity}
                      </span>
                    </td>
                    <td className="p-4 font-mono text-xs break-all">{a.customerId || '-'}</td>
                    <td className="p-4 text-slate-700 max-w-md break-words">{a.description}</td>
                    <td className="p-4 text-xs text-slate-500 whitespace-nowrap">{formatDailyDate(a.createdAt)}</td>
                  </tr>
                ))
              )}
            </tbody>
          </table>
        </div>
      </div>
    </div>
  );
}

function auditResultStyleClass(severity: string) {
  switch (severity) {
    case 'HIGH': return 'bg-red-100 text-red-700';
    case 'MEDIUM': return 'bg-amber-100 text-amber-800';
    default: return 'bg-slate-100 text-slate-700';
  }
}
