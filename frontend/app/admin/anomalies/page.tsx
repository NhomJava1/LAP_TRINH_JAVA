'use client';

import { useState } from 'react';
import { EmptyState } from '@/components/EmptyState';
import { FeedbackBanner } from '@/components/FeedbackBanner';
import { PageHeader } from '@/components/PageHeader';
import { StatusBadge, type StatusTone } from '@/components/StatusBadge';
import { anomalyStatusStyle, buildFraudReviewRequest } from '@/features/admin/contracts.mjs';
import { useAsyncResource } from '@/hooks/useAsyncResource';
import { apiFetch } from '@/lib/api';
import { formatDateTime } from '@/lib/formatters';

type Anomaly = {
  id: string;
  tenantId: string | null;
  customerId: string | null;
  transactionId: string | null;
  ruleCode: string;
  severity: string;
  description: string;
  status: string;
  version?: number;
  reviewedBy?: string | null;
  reviewedAt?: string | null;
  reviewReason?: string | null;
  createdAt: string | null;
};

function severityTone(severity: string): StatusTone {
  switch (severity) {
    case 'HIGH':
      return 'danger';
    case 'MEDIUM':
      return 'warning';
    default:
      return 'neutral';
  }
}

export default function AdminAnomaliesPage() {
  const [reasons, setReasons] = useState<Record<string, string>>({});
  const [busyId, setBusyId] = useState<string | null>(null);
  const [message, setMessage] = useState<string | null>(null);

  const { data: items, loading, error, setError, reload } = useAsyncResource<Anomaly[]>(
    () => apiFetch<Anomaly[]>('/api/admin/anomalies'),
    {
      initialData: [],
      fallbackError: 'Không thể tải cảnh báo bất thường',
    },
  );

  const handleReview = async (alert: Anomaly, action: 'RELEASE' | 'REJECT' | 'DISMISS') => {
    setBusyId(alert.id);
    setError(null);
    setMessage(null);
    try {
      const payload = buildFraudReviewRequest({
        action,
        reason: reasons[alert.id] ?? `Admin ${action.toLowerCase()} decision`,
        expectedVersion: alert.version,
      });
      const res = await apiFetch<{ status: string }>(`/api/admin/anomalies/${encodeURIComponent(alert.id)}/review`, {
        method: 'POST',
        body: JSON.stringify(payload),
      });
      setMessage(`Đã xử lý cảnh báo ${alert.id} -> ${res.status}.`);
      await reload();
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Xử lý cảnh báo thất bại.');
    } finally {
      setBusyId(null);
    }
  };

  return (
    <div className="max-w-6xl mx-auto space-y-6">
      <PageHeader
        title="Cảnh báo bất thường & Held Transactions"
        subtitle="Xử lý cảnh báo với khóa lạc quan (optimistic locking): Giải phóng (Release), Từ chối (Reject) hoặc Bỏ qua (Dismiss)."
        onRefresh={() => void reload()}
        refreshing={loading}
      />

      <FeedbackBanner tone="success" message={message} onDismiss={() => setMessage(null)} />
      <FeedbackBanner tone="error" message={error} onDismiss={() => setError(null)} />

      <div className="md:hidden space-y-3">
        {loading ? (
          <div className="rounded-xl border border-slate-200 bg-white p-6 text-center text-sm text-slate-500 shadow-sm">
            Đang tải…
          </div>
        ) : items.length === 0 ? (
          <EmptyState title="Không có cảnh báo bất thường." />
        ) : (
          items.map((a) => {
            const badgeTone = anomalyStatusStyle(a.status) as StatusTone;
            const isOpen = a.status === 'OPEN';
            return (
              <article key={a.id} className="rounded-xl border border-slate-200 bg-white p-4 shadow-sm space-y-3 min-w-0">
                <div className="flex items-start justify-between gap-2">
                  <div className="min-w-0">
                    <div className="font-mono text-xs font-semibold text-slate-900 break-all">
                      {a.ruleCode} <span className="text-slate-400 font-normal">v{a.version ?? 0}</span>
                    </div>
                    <div className="mt-1 text-xs text-slate-400">{formatDateTime(a.createdAt)}</div>
                  </div>
                  <div className="flex flex-wrap justify-end gap-1.5 shrink-0">
                    <StatusBadge tone={severityTone(a.severity)}>{a.severity}</StatusBadge>
                    <StatusBadge tone={badgeTone}>{a.status}</StatusBadge>
                  </div>
                </div>
                <dl className="grid grid-cols-1 gap-2 text-xs">
                  <div className="min-w-0">
                    <dt className="text-slate-500">Tenant / Khách hàng</dt>
                    <dd className="mt-0.5 font-mono text-slate-800 break-all">
                      {a.tenantId ?? '—'} · {a.customerId ?? '—'}
                    </dd>
                  </div>
                  <div className="min-w-0">
                    <dt className="text-slate-500">Mô tả</dt>
                    <dd className="mt-0.5 text-slate-700 break-words">{a.description}</dd>
                    {a.reviewReason && (
                      <dd className="mt-1 text-slate-500 break-words">Lý do: {a.reviewReason} ({a.reviewedBy})</dd>
                    )}
                  </div>
                </dl>
                {isOpen ? (
                  <div className="space-y-2 pt-2 border-t border-slate-100">
                    <input
                      type="text"
                      value={reasons[a.id] ?? ''}
                      onChange={(e) => setReasons((prev) => ({ ...prev, [a.id]: e.target.value }))}
                      placeholder="Nhập lý do xử lý (>=3 ký tự)..."
                      className="w-full min-w-0 px-3 py-2 border border-slate-300 rounded-lg text-xs"
                    />
                    <div className="flex flex-wrap gap-2">
                      <button
                        type="button"
                        disabled={busyId === a.id}
                        onClick={() => void handleReview(a, 'RELEASE')}
                        className="flex-1 min-h-[38px] px-3 py-1.5 rounded bg-emerald-700 text-white text-xs font-medium hover:bg-emerald-800 disabled:opacity-50 whitespace-nowrap"
                      >
                        Release
                      </button>
                      <button
                        type="button"
                        disabled={busyId === a.id}
                        onClick={() => void handleReview(a, 'REJECT')}
                        className="flex-1 min-h-[38px] px-3 py-1.5 rounded bg-red-700 text-white text-xs font-medium hover:bg-red-800 disabled:opacity-50 whitespace-nowrap"
                      >
                        Reject
                      </button>
                      <button
                        type="button"
                        disabled={busyId === a.id}
                        onClick={() => void handleReview(a, 'DISMISS')}
                        className="flex-1 min-h-[38px] px-3 py-1.5 rounded border border-slate-300 text-slate-700 text-xs font-medium hover:bg-slate-50 disabled:opacity-50 whitespace-nowrap"
                      >
                        Dismiss
                      </button>
                    </div>
                  </div>
                ) : (
                  <div className="pt-2 border-t border-slate-100 text-xs text-slate-400">Đã xử lý</div>
                )}
              </article>
            );
          })
        )}
      </div>

      <div className="hidden md:block overflow-x-auto rounded-xl border border-slate-200 bg-white shadow-sm">
        <table className="w-full min-w-[980px] text-left text-sm">
          <thead className="bg-slate-50">
            <tr>
              {['Rule', 'Mức độ', 'Tenant / Khách hàng', 'Mô tả', 'Trạng thái', 'Quyết định (BE-08)'].map((h) => (
                <th key={h} className="p-4 font-semibold text-slate-600">{h}</th>
              ))}
            </tr>
          </thead>
          <tbody>
            {loading ? (
              <tr><td colSpan={6} className="p-8 text-center text-slate-500">Đang tải…</td></tr>
            ) : items.length === 0 ? (
              <tr><td colSpan={6} className="p-8 text-center text-slate-500">Không có cảnh báo bất thường.</td></tr>
            ) : (
              items.map((a) => {
                const badgeTone = anomalyStatusStyle(a.status) as StatusTone;
                const isOpen = a.status === 'OPEN';
                return (
                  <tr key={a.id} className="border-t border-slate-100 align-top">
                    <td className="p-4 font-mono text-xs font-semibold">
                      <div>{a.ruleCode}</div>
                      <div className="text-slate-400">v{a.version ?? 0}</div>
                    </td>
                    <td className="p-4">
                      <StatusBadge tone={severityTone(a.severity)}>{a.severity}</StatusBadge>
                    </td>
                    <td className="p-4 text-xs">
                      <div className="break-all">{a.tenantId ?? '—'}</div>
                      <div className="text-slate-500 break-all">{a.customerId ?? '—'}</div>
                    </td>
                    <td className="max-w-md p-4 text-slate-700 text-xs break-words">
                      <div>{a.description}</div>
                      {a.reviewReason && (
                        <div className="mt-1 text-slate-500 break-words">Lý do: {a.reviewReason} ({a.reviewedBy})</div>
                      )}
                    </td>
                    <td className="p-4 text-xs">
                      <StatusBadge tone={badgeTone}>{a.status}</StatusBadge>
                      <div className="mt-1 text-slate-400 whitespace-nowrap">
                        {formatDateTime(a.createdAt)}
                      </div>
                    </td>
                    <td className="p-4 text-xs space-y-2 min-w-[230px]">
                      {isOpen ? (
                        <>
                          <input
                            type="text"
                            value={reasons[a.id] ?? ''}
                            onChange={(e) => setReasons((prev) => ({ ...prev, [a.id]: e.target.value }))}
                            placeholder="Nhập lý do xử lý (>=3 ký tự)..."
                            className="w-full min-w-0 px-2 py-1 border border-slate-300 rounded text-xs"
                          />
                          <div className="flex flex-wrap gap-1.5">
                            <button
                              type="button"
                              disabled={busyId === a.id}
                              onClick={() => void handleReview(a, 'RELEASE')}
                              className="px-2 py-1 rounded bg-emerald-700 text-white hover:bg-emerald-800 disabled:opacity-50 whitespace-nowrap"
                            >
                              Release
                            </button>
                            <button
                              type="button"
                              disabled={busyId === a.id}
                              onClick={() => void handleReview(a, 'REJECT')}
                              className="px-2 py-1 rounded bg-red-700 text-white hover:bg-red-800 disabled:opacity-50 whitespace-nowrap"
                            >
                              Reject
                            </button>
                            <button
                              type="button"
                              disabled={busyId === a.id}
                              onClick={() => void handleReview(a, 'DISMISS')}
                              className="px-2 py-1 rounded border border-slate-300 text-slate-700 hover:bg-slate-50 disabled:opacity-50 whitespace-nowrap"
                            >
                              Dismiss
                            </button>
                          </div>
                        </>
                      ) : (
                        <span className="text-slate-400">Đã xử lý</span>
                      )}
                    </td>
                  </tr>
                );
              })
            )}
          </tbody>
        </table>
      </div>
    </div>
  );
}
