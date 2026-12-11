'use client';

import { useCallback, useEffect, useState } from 'react';
import { apiFetch } from '@/lib/api';
import { formatPoints } from '@/lib/formatters.mjs';
import { collectAnalyticsPanels, formatDailyDate, redemptionRateLabel } from '@/features/analytics/contracts.mjs';
import { anomalyStatusStyle, buildFraudReviewRequest } from '@/features/admin/contracts.mjs';
import { useAuthStore } from '@/store/autoStore';

interface DailyStat {
  date: string;
  issuedPoints: number;
  redeemedPoints: number;
  expiredPoints?: number;
  transactionCount: number;
  redemptionVelocityPercent?: number;
}

interface TopCustomer {
  customerId: string;
  balance: number;
  lifetimeEarnedPoints: number;
}

interface AnalyticsData {
  totalTransactions: number;
  issueTransactions: number;
  redeemTransactions: number;
  totalIssuedPoints: number;
  totalRedeemedPoints: number;
  totalExpiredPoints?: number;
  redemptionRatePercent: number;
  daily: DailyStat[];
  topCustomers: TopCustomer[];
}

interface AnomalyItem {
  id: string;
  customerId: string | null;
  transactionId: string | null;
  ruleCode: string;
  severity: string;
  description: string;
  status: string;
  version?: number;
  reviewedBy?: string | null;
  reviewReason?: string | null;
  createdAt: string | null;
}

const statusToneClass: Record<string, string> = {
  warning: 'bg-amber-100 text-amber-800',
  success: 'bg-emerald-100 text-emerald-700',
  danger: 'bg-red-100 text-red-700',
  neutral: 'bg-slate-100 text-slate-700',
};

export default function MerchantAnalyticsPage() {
  const role = useAuthStore((state) => state.role);
  const [analytics, setAnalytics] = useState<AnalyticsData | null>(null);
  const [anomalies, setAnomalies] = useState<AnomalyItem[]>([]);
  const [reasons, setReasons] = useState<Record<string, string>>({});
  const [loading, setLoading] = useState(true);
  const [busyId, setBusyId] = useState<string | null>(null);
  const [message, setMessage] = useState<string | null>(null);
  const [error, setError] = useState<string | null>(null);

  const loadPanels = useCallback(async () => {
    setLoading(true);
    setError(null);
    try {
      const { analytics: anaPanel, anomalies: anomPanel } = await collectAnalyticsPanels({
        analytics: apiFetch<AnalyticsData>('/api/portal/analytics'),
        anomalies: apiFetch<AnomalyItem[]>('/api/portal/anomalies'),
      });
      setAnalytics(anaPanel.value ?? null);
      setAnomalies(anomPanel.value ?? []);
      if (anaPanel.error && anomPanel.error) {
        setError(anaPanel.error.message);
      } else if (anaPanel.error) {
        setError(`Lỗi tải Analytics: ${anaPanel.error.message}`);
      } else if (anomPanel.error) {
        setError(`Lỗi tải Cảnh báo: ${anomPanel.error.message}`);
      }
    } finally {
      setLoading(false);
    }
  }, []);

  useEffect(() => {
    let active = true;
    collectAnalyticsPanels({
      analytics: apiFetch<AnalyticsData>('/api/portal/analytics'),
      anomalies: apiFetch<AnomalyItem[]>('/api/portal/anomalies'),
    })
      .then(({ analytics: anaPanel, anomalies: anomPanel }) => {
        if (!active) return;
        setAnalytics(anaPanel.value ?? null);
        setAnomalies(anomPanel.value ?? []);
        if (anaPanel.error) setError(anaPanel.error.message);
        else if (anomPanel.error) setError(anomPanel.error.message);
      })
      .finally(() => {
        if (active) setLoading(false);
      });
    return () => {
      active = false;
    };
  }, []);

  const handleReview = async (alert: AnomalyItem, action: 'RELEASE' | 'REJECT' | 'DISMISS') => {
    setBusyId(alert.id);
    setError(null);
    setMessage(null);
    try {
      const payload = buildFraudReviewRequest({
        action,
        reason: reasons[alert.id] ?? `Merchant ${action.toLowerCase()} review`,
        expectedVersion: alert.version,
      });
      const res = await apiFetch<{ status: string }>(`/api/portal/anomalies/${encodeURIComponent(alert.id)}/review`, {
        method: 'POST',
        body: JSON.stringify(payload),
      });
      setMessage(`Đã xử lý cảnh báo ${alert.id} -> ${res.status}.`);
      await loadPanels();
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Xử lý cảnh báo thất bại.');
    } finally {
      setBusyId(null);
    }
  };

  if (loading) return <div className="text-slate-500">Đang tải Analytics &amp; Anomaly Alerts...</div>;

  const maxDaily = Math.max(
    1,
    ...(analytics?.daily.map((d) => Math.max(d.issuedPoints, d.redeemedPoints, Number(d.expiredPoints ?? 0))) ?? [1]),
  );
  const canReview = role === 'MERCHANT';

  return (
    <div className="max-w-6xl mx-auto space-y-6">
      <div className="flex flex-wrap items-center justify-between gap-4">
        <div>
          <h1 className="text-2xl font-bold text-slate-900">Phân tích Điểm &amp; Cảnh báo Gian lận (FR-19 &amp; FR-22)</h1>
          <p className="text-sm text-slate-500 mt-1">
            Theo dõi xu hướng phát hành / đổi điểm theo ngày, khách hàng nổi bật và xử lý giao dịch bất thường.
          </p>
        </div>
        <button
          type="button"
          onClick={() => void loadPanels()}
          className="px-3 py-1.5 rounded-lg border border-slate-300 bg-white text-sm hover:bg-slate-50"
        >
          Làm mới
        </button>
      </div>

      {message && (
        <div role="status" className="p-4 rounded-lg bg-emerald-50 border border-emerald-200 text-emerald-800 text-sm">
          {message}
        </div>
      )}
      {error && (
        <div role="alert" className="p-4 rounded-lg bg-red-50 border border-red-200 text-red-700 text-sm">
          {error}
        </div>
      )}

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
              <div className="text-2xl xl:text-3xl font-bold text-emerald-600 mt-2 break-words">
                {formatPoints(analytics.totalIssuedPoints)}
              </div>
            </div>
            <div className="min-w-0 bg-white p-5 rounded-xl border border-slate-200 shadow-sm">
              <div className="text-xs font-medium text-slate-500 uppercase">Tổng điểm đã đổi</div>
              <div className="text-2xl xl:text-3xl font-bold text-purple-600 mt-2 break-words">
                {formatPoints(analytics.totalRedeemedPoints)}
              </div>
            </div>
            <div className="min-w-0 bg-white p-5 rounded-xl border border-slate-200 shadow-sm">
              <div className="text-xs font-medium text-slate-500 uppercase">Tổng điểm hết hạn</div>
              <div className="text-2xl xl:text-3xl font-bold text-red-600 mt-2 break-words">
                {formatPoints(analytics.totalExpiredPoints ?? 0)}
              </div>
            </div>
            <div className="min-w-0 bg-white p-5 rounded-xl border border-slate-200 shadow-sm">
              <div className="text-xs font-medium text-slate-500 uppercase">Tỷ lệ Redeem</div>
              <div className="text-2xl xl:text-3xl font-bold text-blue-600 mt-2 break-words">
                {redemptionRateLabel(analytics.totalIssuedPoints, analytics.totalRedeemedPoints)}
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
                          {' '}({d.transactionCount} tx)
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
              <h2 className="font-semibold text-slate-800">Top Khách hàng theo Số dư</h2>
              {analytics.topCustomers.length === 0 ? (
                <p className="text-sm text-slate-500">Chưa có khách hàng.</p>
              ) : (
                <div className="portal-table-scroll">
                  <table className="w-full min-w-0 text-left text-sm">
                    <thead className="border-b border-slate-200 text-slate-600">
                      <tr>
                        <th className="py-2 pr-3 font-semibold">Customer ID</th>
                        <th className="py-2 px-2 font-semibold text-right">Số dư hiện tại</th>
                        <th className="py-2 pl-2 font-semibold text-right">Tổng tích lũy</th>
                      </tr>
                    </thead>
                    <tbody>
                      {analytics.topCustomers.map((c, idx) => (
                        <tr key={`${c.customerId}-${idx}`} className="border-b border-slate-100">
                          <td className="py-2 pr-3 font-mono text-xs break-all min-w-0">{c.customerId}</td>
                          <td className="py-2 px-2 text-right font-semibold whitespace-nowrap">{formatPoints(c.balance)}</td>
                          <td className="py-2 pl-2 text-right text-slate-500 whitespace-nowrap">
                            {formatPoints(c.lifetimeEarnedPoints)}
                          </td>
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

      <section className="bg-white border border-slate-200 rounded-xl overflow-hidden shadow-sm">
        <div className="px-5 py-3 border-b border-slate-200 bg-slate-50 font-semibold text-sm text-slate-700">
          Cảnh báo Giao dịch Bất thường &amp; Held Transactions (FR-22 / BE-08)
        </div>

        {/* Mobile card view */}
        <div className="md:hidden divide-y divide-slate-100">
          {anomalies.length === 0 ? (
            <div className="p-6 text-center text-sm text-slate-500">
              Không có cảnh báo bất thường nào được ghi nhận.
            </div>
          ) : (
            anomalies.map((a) => {
              const tone = anomalyStatusStyle(a.status);
              return (
                <article key={a.id} className="p-4 space-y-3 text-xs">
                  <div className="flex flex-wrap items-start justify-between gap-2">
                    <div className="min-w-0">
                      <div className="font-mono font-semibold text-slate-800 break-all">{a.ruleCode}</div>
                      <div className="text-slate-400">v{a.version ?? 0} · {a.createdAt ? new Date(a.createdAt).toLocaleString('vi-VN') : '-'}</div>
                    </div>
                    <div className="flex flex-wrap items-center gap-1.5 shrink-0">
                      <span
                        className={`px-2 py-0.5 rounded font-semibold ${
                          a.severity === 'HIGH'
                            ? 'bg-red-100 text-red-700'
                            : 'bg-amber-100 text-amber-800'
                        }`}
                      >
                        {a.severity}
                      </span>
                      <span className={`px-2 py-0.5 rounded font-semibold ${statusToneClass[tone] ?? statusToneClass.neutral}`}>
                        {a.status}
                      </span>
                    </div>
                  </div>
                  <dl className="grid grid-cols-1 gap-2">
                    <div className="min-w-0">
                      <dt className="text-slate-500">Khách hàng</dt>
                      <dd className="font-mono text-slate-800 break-all mt-0.5">{a.customerId || '-'}</dd>
                    </div>
                    <div className="min-w-0">
                      <dt className="text-slate-500">Mô tả</dt>
                      <dd className="text-slate-700 break-words mt-0.5">{a.description}</dd>
                      {a.reviewReason && (
                        <dd className="mt-1 text-slate-500 break-words">
                          Lý do: {a.reviewReason} ({a.reviewedBy ?? '-'})
                        </dd>
                      )}
                    </div>
                  </dl>
                  {canReview && a.status === 'OPEN' ? (
                    <div className="space-y-2 pt-1">
                      <input
                        type="text"
                        value={reasons[a.id] ?? ''}
                        onChange={(e) => setReasons((prev) => ({ ...prev, [a.id]: e.target.value }))}
                        placeholder="Lý do xử lý (>=3 ký tự)..."
                        className="w-full min-w-0 px-3 py-2 border border-slate-300 rounded text-xs"
                      />
                      <div className="flex flex-wrap gap-2">
                        <button
                          type="button"
                          disabled={busyId === a.id}
                          onClick={() => void handleReview(a, 'RELEASE')}
                          className="flex-1 min-w-[84px] min-h-[38px] px-3 py-1.5 rounded bg-emerald-700 text-white font-medium hover:bg-emerald-800 disabled:opacity-50"
                        >
                          Release
                        </button>
                        <button
                          type="button"
                          disabled={busyId === a.id}
                          onClick={() => void handleReview(a, 'REJECT')}
                          className="flex-1 min-w-[84px] min-h-[38px] px-3 py-1.5 rounded bg-red-700 text-white font-medium hover:bg-red-800 disabled:opacity-50"
                        >
                          Reject
                        </button>
                        <button
                          type="button"
                          disabled={busyId === a.id}
                          onClick={() => void handleReview(a, 'DISMISS')}
                          className="flex-1 min-w-[84px] min-h-[38px] px-3 py-1.5 rounded border border-slate-300 text-slate-700 font-medium hover:bg-slate-50 disabled:opacity-50"
                        >
                          Dismiss
                        </button>
                      </div>
                    </div>
                  ) : (
                    <div className="text-slate-400">
                      {a.status === 'OPEN' ? 'Chỉ Merchant Owner xử lý' : 'Đã xử lý'}
                    </div>
                  )}
                </article>
              );
            })
          )}
        </div>

        {/* Desktop & Tablet table view */}
        <div className="hidden md:block portal-table-scroll">
          <table className="w-full min-w-[900px] text-left text-sm">
            <thead className="border-b border-slate-200 text-slate-600">
              <tr>
                <th className="p-4 font-semibold">Rule</th>
                <th className="p-4 font-semibold">Mức độ</th>
                <th className="p-4 font-semibold">Khách hàng</th>
                <th className="p-4 font-semibold">Mô tả</th>
                <th className="p-4 font-semibold">Trạng thái</th>
                <th className="p-4 font-semibold">Thao tác</th>
              </tr>
            </thead>
            <tbody>
              {anomalies.length === 0 ? (
                <tr>
                  <td colSpan={6} className="p-6 text-center text-slate-500">
                    Không có cảnh báo bất thường nào được ghi nhận.
                  </td>
                </tr>
              ) : (
                anomalies.map((a) => {
                  const tone = anomalyStatusStyle(a.status);
                  return (
                    <tr key={a.id} className="border-b border-slate-100 align-top">
                      <td className="p-4 font-mono text-xs font-semibold text-slate-800">
                        <div>{a.ruleCode}</div>
                        <div className="text-slate-400">v{a.version ?? 0}</div>
                      </td>
                      <td className="p-4">
                        <span
                          className={`px-2 py-0.5 rounded text-xs font-semibold ${
                            a.severity === 'HIGH'
                              ? 'bg-red-100 text-red-700'
                              : 'bg-amber-100 text-amber-800'
                          }`}
                        >
                          {a.severity}
                        </span>
                      </td>
                      <td className="p-4 font-mono text-xs break-all">{a.customerId || '-'}</td>
                      <td className="p-4 text-slate-700 text-xs max-w-md break-words">
                        <div>{a.description}</div>
                        {a.reviewReason && (
                          <div className="mt-1 text-slate-500">
                            Lý do: {a.reviewReason} ({a.reviewedBy ?? '-'})
                          </div>
                        )}
                      </td>
                      <td className="p-4 text-xs">
                        <span className={`px-2 py-0.5 rounded font-semibold ${statusToneClass[tone] ?? statusToneClass.neutral}`}>
                          {a.status}
                        </span>
                        <div className="text-slate-400 mt-1">
                          {a.createdAt ? new Date(a.createdAt).toLocaleString('vi-VN') : '-'}
                        </div>
                      </td>
                      <td className="p-4 text-xs min-w-[220px] space-y-1.5">
                        {canReview && a.status === 'OPEN' ? (
                          <>
                            <input
                              type="text"
                              value={reasons[a.id] ?? ''}
                              onChange={(e) => setReasons((prev) => ({ ...prev, [a.id]: e.target.value }))}
                              placeholder="Lý do xử lý (>=3 ký tự)..."
                              className="w-full min-w-0 px-2 py-1 border border-slate-300 rounded text-xs"
                            />
                            <div className="flex flex-wrap gap-1.5">
                              <button
                                type="button"
                                disabled={busyId === a.id}
                                onClick={() => void handleReview(a, 'RELEASE')}
                                className="px-2 py-1 rounded bg-emerald-700 text-white hover:bg-emerald-800 disabled:opacity-50"
                              >
                                Release
                              </button>
                              <button
                                type="button"
                                disabled={busyId === a.id}
                                onClick={() => void handleReview(a, 'REJECT')}
                                className="px-2 py-1 rounded bg-red-700 text-white hover:bg-red-800 disabled:opacity-50"
                              >
                                Reject
                              </button>
                              <button
                                type="button"
                                disabled={busyId === a.id}
                                onClick={() => void handleReview(a, 'DISMISS')}
                                className="px-2 py-1 rounded border border-slate-300 text-slate-700 hover:bg-slate-50 disabled:opacity-50"
                              >
                                Dismiss
                              </button>
                            </div>
                          </>
                        ) : (
                          <span className="text-slate-400">
                            {a.status === 'OPEN' ? 'Chỉ Merchant Owner xử lý' : 'Đã xử lý'}
                          </span>
                        )}
                      </td>
                    </tr>
                  );
                })
              )}
            </tbody>
          </table>
        </div>
      </section>
    </div>
  );
}
