'use client';

import { useRef, useState } from 'react';
import { EmptyState } from '@/components/EmptyState';
import { FeedbackBanner } from '@/components/FeedbackBanner';
import { PageHeader } from '@/components/PageHeader';
import { StatusBadge, type StatusTone } from '@/components/StatusBadge';
import { settlementStatusStyle } from '@/features/admin/contracts.mjs';
import { useAsyncResource } from '@/hooks/useAsyncResource';
import { apiFetch } from '@/lib/api';
import { formatDateTime, formatNumber } from '@/lib/formatters';

type Settlement = {
  id: string;
  tenantId: string | null;
  customerId: string | null;
  transactionId: string;
  eventType: string;
  status: string;
  settlementMode: string;
  chainSeq: number | null;
  gasUsedMist: number | null;
  txDigest: string | null;
  retryCount: number;
  lastError: string | null;
  createdAt: string | null;
  settledAt: string | null;
};

const labels: Record<string, string> = {
  SETTLED: 'Đã settlement',
  PENDING: 'Đang chờ',
  FAILED: 'Thất bại',
  PAUSED_GAS_QUOTA: 'Tạm dừng do quota gas',
};

function mapSettlementTone(status: string): StatusTone {
  const kind = settlementStatusStyle(status);
  if (kind === 'success') return 'success';
  if (kind === 'pending' || kind === 'warning') return 'warning';
  if (kind === 'danger') return 'danger';
  return 'neutral';
}

export default function AdminSettlementsPage() {
  const [status, setStatus] = useState('');
  const statusRef = useRef('');
  const [busy, setBusy] = useState<string | null>(null);

  const { data: items, loading, error, setError, reload } = useAsyncResource<Settlement[]>(
    () => {
      const nextStatus = statusRef.current;
      const query = nextStatus ? `?status=${encodeURIComponent(nextStatus)}` : '';
      return apiFetch<Settlement[]>(`/api/admin/settlements${query}`);
    },
    {
      initialData: [],
      fallbackError: 'Không thể tải settlement',
    },
  );

  const retry = async (id: string) => {
    setBusy(id);
    setError(null);
    try {
      await apiFetch(`/api/admin/settlements/${encodeURIComponent(id)}/retry`, { method: 'POST' });
      await reload();
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Retry settlement thất bại');
    } finally {
      setBusy(null);
    }
  };

  return (
    <div className="max-w-6xl mx-auto space-y-6">
      <PageHeader
        title="Settlement operations"
        subtitle="Theo dõi Outbox → Signer → Sui và retry đúng trạng thái được Core cho phép."
        actions={
          <select
            value={status}
            onChange={(e) => {
              const next = e.target.value;
              statusRef.current = next;
              setStatus(next);
              void reload();
            }}
            aria-label="Lọc trạng thái settlement"
            className="w-auto min-w-[160px] flex-1 sm:flex-none rounded-lg border border-slate-300 bg-white px-3 py-2 text-sm"
          >
            <option value="">Tất cả trạng thái</option>
            <option value="PENDING">Đang chờ</option>
            <option value="SETTLED">Đã settlement</option>
            <option value="FAILED">Thất bại</option>
            <option value="PAUSED_GAS_QUOTA">Tạm dừng quota gas</option>
          </select>
        }
        onRefresh={() => void reload()}
        refreshing={loading}
      />
      <FeedbackBanner tone="error" message={error} onDismiss={() => setError(null)} />

      <div className="md:hidden space-y-3">
        {loading ? (
          <div className="rounded-xl border border-slate-200 bg-white p-6 text-center text-sm text-slate-500 shadow-sm">
            Đang tải...
          </div>
        ) : items.length === 0 ? (
          <EmptyState title="Không có settlement trong phạm vi này." />
        ) : (
          items.map((item) => (
            <article key={item.id} className="rounded-xl border border-slate-200 bg-white p-4 shadow-sm space-y-3 min-w-0">
              <div className="flex items-start justify-between gap-2">
                <div className="min-w-0">
                  <div className="font-mono text-xs text-slate-800 break-all">{item.id}</div>
                  <div className="mt-1 text-xs text-slate-500">{formatDateTime(item.createdAt)}</div>
                </div>
                <StatusBadge tone={mapSettlementTone(item.status)} className="shrink-0">
                  {labels[item.status] ?? item.status}
                </StatusBadge>
              </div>
              <dl className="grid grid-cols-2 gap-3 text-xs">
                <div className="min-w-0">
                  <dt className="text-slate-500">Tenant</dt>
                  <dd className="mt-0.5 font-mono text-slate-800 break-all">{item.tenantId ?? '—'}</dd>
                </div>
                <div className="min-w-0">
                  <dt className="text-slate-500">Customer</dt>
                  <dd className="mt-0.5 font-mono text-slate-800 break-all">{item.customerId ?? '—'}</dd>
                </div>
                <div className="min-w-0">
                  <dt className="text-slate-500">Loại / Mode</dt>
                  <dd className="mt-0.5 font-medium text-slate-800 break-words">
                    {item.eventType} · {item.settlementMode}
                  </dd>
                </div>
                <div className="min-w-0">
                  <dt className="text-slate-500">Seq / Gas · Retry</dt>
                  <dd className="mt-0.5 font-mono text-slate-800 break-words">
                    {item.chainSeq ?? '—'} / {item.gasUsedMist != null ? formatNumber(item.gasUsedMist) : '—'} · Retry: {formatNumber(item.retryCount)}
                  </dd>
                </div>
                <div className="col-span-2 min-w-0">
                  <dt className="text-slate-500">Digest / Lỗi</dt>
                  <dd className="mt-0.5 break-all">
                    {item.txDigest ? (
                      <a
                        href={`https://suiscan.xyz/testnet/tx/${encodeURIComponent(item.txDigest)}`}
                        target="_blank"
                        rel="noopener noreferrer"
                        className="font-mono text-blue-600 hover:underline"
                      >
                        {item.txDigest}
                      </a>
                    ) : item.lastError ? (
                      <span className="text-red-700">{item.lastError}</span>
                    ) : (
                      '—'
                    )}
                  </dd>
                </div>
              </dl>
              {(item.status === 'FAILED' || item.status === 'PAUSED_GAS_QUOTA') && (
                <button
                  disabled={busy === item.id}
                  onClick={() => void retry(item.id)}
                  className="w-full min-h-[40px] rounded-lg bg-slate-900 px-3 py-2 text-xs font-semibold text-white disabled:opacity-50"
                >
                  {busy === item.id ? 'Đang retry…' : 'Retry'}
                </button>
              )}
            </article>
          ))
        )}
      </div>

      <div className="hidden md:block overflow-x-auto rounded-xl border border-slate-200 bg-white shadow-sm">
        <table className="w-full min-w-[1050px] text-left text-sm">
          <thead className="bg-slate-50">
            <tr>
              {['Event', 'Tenant / Customer', 'Loại', 'Seq / Gas', 'Trạng thái', 'Digest / lỗi', 'Thao tác'].map((h) => (
                <th key={h} className="p-4 font-semibold text-slate-600">{h}</th>
              ))}
            </tr>
          </thead>
          <tbody>
            {loading ? (
              <tr>
                <td colSpan={7} className="p-8 text-center text-slate-500">Đang tải...</td>
              </tr>
            ) : items.length === 0 ? (
              <tr>
                <td colSpan={7} className="p-8 text-center text-slate-500">Không có settlement trong phạm vi này.</td>
              </tr>
            ) : (
              items.map((item) => (
                <tr key={item.id} className="border-t border-slate-100 align-top">
                  <td className="p-4">
                    <div className="font-mono text-xs">{item.id}</div>
                    <div className="mt-1 text-xs text-slate-500">{formatDateTime(item.createdAt)}</div>
                  </td>
                  <td className="p-4 text-xs">
                    <div>{item.tenantId ?? '—'}</div>
                    <div className="text-slate-500">{item.customerId ?? '—'}</div>
                  </td>
                  <td className="p-4">
                    <span className="font-medium">{item.eventType}</span>
                    <div className="text-xs text-slate-500">{item.settlementMode}</div>
                  </td>
                  <td className="p-4 font-mono text-xs">
                    <div>Seq: {item.chainSeq ?? '—'}</div>
                    <div>Gas: {item.gasUsedMist != null ? formatNumber(item.gasUsedMist) : '—'}</div>
                  </td>
                  <td className="p-4">
                    <StatusBadge tone={mapSettlementTone(item.status)}>
                      {labels[item.status] ?? item.status}
                    </StatusBadge>
                    <div className="mt-1 text-xs text-slate-500">Retry: {formatNumber(item.retryCount)}</div>
                  </td>
                  <td className="max-w-xs p-4 text-xs break-all">
                    {item.txDigest ? (
                      <a
                        href={`https://suiscan.xyz/testnet/tx/${encodeURIComponent(item.txDigest)}`}
                        target="_blank"
                        rel="noopener noreferrer"
                        className="font-mono text-blue-600 hover:underline"
                      >
                        {item.txDigest}
                      </a>
                    ) : item.lastError ? (
                      <span className="text-red-700">{item.lastError}</span>
                    ) : (
                      '—'
                    )}
                  </td>
                  <td className="p-4">
                    {(item.status === 'FAILED' || item.status === 'PAUSED_GAS_QUOTA') && (
                      <button
                        disabled={busy === item.id}
                        onClick={() => void retry(item.id)}
                        className="rounded-lg bg-slate-900 px-3 py-2 text-xs font-semibold text-white disabled:opacity-50 whitespace-nowrap"
                      >
                        {busy === item.id ? 'Đang retry…' : 'Retry'}
                      </button>
                    )}
                  </td>
                </tr>
              ))
            )}
          </tbody>
        </table>
      </div>
    </div>
  );
}
