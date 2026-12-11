'use client';

import { useCallback, useEffect, useState } from 'react';
import { apiFetch } from '@/lib/api';
import { settlementStatusStyle } from '@/features/admin/contracts.mjs';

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

export default function AdminSettlementsPage() {
  const [status, setStatus] = useState('');
  const [items, setItems] = useState<Settlement[]>([]);
  const [loading, setLoading] = useState(true);
  const [busy, setBusy] = useState<string | null>(null);
  const [error, setError] = useState<string | null>(null);

  const load = useCallback(async (nextStatus: string) => {
    setLoading(true);
    setError(null);
    try {
      const query = nextStatus ? `?status=${encodeURIComponent(nextStatus)}` : '';
      setItems(await apiFetch<Settlement[]>(`/api/admin/settlements${query}`));
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Không thể tải settlement');
    } finally {
      setLoading(false);
    }
  }, []);

  useEffect(() => {
    const timer = window.setTimeout(() => void load(status), 0);
    return () => window.clearTimeout(timer);
  }, [load, status]);

  const retry = async (id: string) => {
    setBusy(id);
    setError(null);
    try {
      await apiFetch(`/api/admin/settlements/${encodeURIComponent(id)}/retry`, { method: 'POST' });
      await load(status);
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Retry settlement thất bại');
    } finally {
      setBusy(null);
    }
  };

  return (
    <div className="max-w-6xl mx-auto space-y-6">
      <div className="flex flex-wrap items-center justify-between gap-4">
        <div className="min-w-0">
          <h1 className="text-2xl font-bold text-slate-900">Settlement operations</h1>
          <p className="text-sm text-slate-500 mt-1">Theo dõi Outbox → Signer → Sui và retry đúng trạng thái được Core cho phép.</p>
        </div>
        <div className="flex flex-wrap items-center gap-2 w-full sm:w-auto max-w-full min-w-0">
          <select
            value={status}
            onChange={(e) => setStatus(e.target.value)}
            className="w-full sm:w-auto max-w-full min-w-0 rounded-lg border border-slate-300 bg-white px-3 py-2 text-sm"
          >
            <option value="">Tất cả trạng thái</option>
            <option value="PENDING">Đang chờ</option>
            <option value="SETTLED">Đã settlement</option>
            <option value="FAILED">Thất bại</option>
            <option value="PAUSED_GAS_QUOTA">Tạm dừng quota gas</option>
          </select>
          <button
            onClick={() => void load(status)}
            className="rounded-lg border border-slate-300 bg-white px-3 py-2 text-sm whitespace-nowrap"
          >
            Làm mới
          </button>
        </div>
      </div>
      {error && <div role="alert" className="rounded-lg border border-red-200 bg-red-50 p-4 text-sm text-red-800">{error}</div>}

      <div className="md:hidden space-y-3">
        {loading ? (
          <div className="rounded-xl border border-slate-200 bg-white p-6 text-center text-sm text-slate-500 shadow-sm">
            Đang tải...
          </div>
        ) : items.length === 0 ? (
          <div className="rounded-xl border border-slate-200 bg-white p-6 text-center text-sm text-slate-500 shadow-sm">
            Không có settlement trong phạm vi này.
          </div>
        ) : (
          items.map((item) => {
            const kind = settlementStatusStyle(item.status);
            const style = kind === 'success' ? 'bg-emerald-100 text-emerald-700' : kind === 'pending' || kind === 'warning' ? 'bg-amber-100 text-amber-800' : kind === 'danger' ? 'bg-red-100 text-red-700' : 'bg-slate-100 text-slate-700';
            return (
              <article key={item.id} className="rounded-xl border border-slate-200 bg-white p-4 shadow-sm space-y-3 min-w-0">
                <div className="flex items-start justify-between gap-2">
                  <div className="min-w-0">
                    <div className="font-mono text-xs text-slate-800 break-all">{item.id}</div>
                    <div className="mt-1 text-xs text-slate-500">
                      {item.createdAt ? new Date(item.createdAt).toLocaleString('vi-VN') : '—'}
                    </div>
                  </div>
                  <span className={`shrink-0 whitespace-nowrap rounded px-2 py-1 text-xs font-semibold ${style}`}>
                    {labels[item.status] ?? item.status}
                  </span>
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
                      {item.chainSeq ?? '—'} / {item.gasUsedMist ?? '—'} · Retry: {item.retryCount}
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
            );
          })
        )}
      </div>

      <div className="hidden md:block overflow-x-auto rounded-xl border border-slate-200 bg-white shadow-sm"><table className="w-full min-w-[1050px] text-left text-sm"><thead className="bg-slate-50"><tr>{['Event','Tenant / Customer','Loại','Seq / Gas','Trạng thái','Digest / lỗi','Thao tác'].map((h) => <th key={h} className="p-4 font-semibold text-slate-600">{h}</th>)}</tr></thead><tbody>
        {loading ? <tr><td colSpan={7} className="p-8 text-center text-slate-500">Đang tải...</td></tr> : items.length === 0 ? <tr><td colSpan={7} className="p-8 text-center text-slate-500">Không có settlement trong phạm vi này.</td></tr> : items.map((item) => { const kind = settlementStatusStyle(item.status); const style = kind === 'success' ? 'bg-emerald-100 text-emerald-700' : kind === 'pending' || kind === 'warning' ? 'bg-amber-100 text-amber-800' : kind === 'danger' ? 'bg-red-100 text-red-700' : 'bg-slate-100 text-slate-700'; return <tr key={item.id} className="border-t border-slate-100 align-top"><td className="p-4"><div className="font-mono text-xs">{item.id}</div><div className="mt-1 text-xs text-slate-500">{item.createdAt ? new Date(item.createdAt).toLocaleString('vi-VN') : '—'}</div></td><td className="p-4 text-xs"><div>{item.tenantId ?? '—'}</div><div className="text-slate-500">{item.customerId ?? '—'}</div></td><td className="p-4"><span className="font-medium">{item.eventType}</span><div className="text-xs text-slate-500">{item.settlementMode}</div></td><td className="p-4 font-mono text-xs"><div>Seq: {item.chainSeq ?? '—'}</div><div>Gas: {item.gasUsedMist ?? '—'}</div></td><td className="p-4"><span className={`rounded px-2 py-1 text-xs font-semibold ${style}`}>{labels[item.status] ?? item.status}</span><div className="mt-1 text-xs text-slate-500">Retry: {item.retryCount}</div></td><td className="max-w-xs p-4 text-xs break-all">{item.txDigest ? <a href={`https://suiscan.xyz/testnet/tx/${encodeURIComponent(item.txDigest)}`} target="_blank" rel="noopener noreferrer" className="font-mono text-blue-600 hover:underline">{item.txDigest}</a> : item.lastError ? <span className="text-red-700">{item.lastError}</span> : '—'}</td><td className="p-4">{(item.status === 'FAILED' || item.status === 'PAUSED_GAS_QUOTA') && <button disabled={busy === item.id} onClick={() => void retry(item.id)} className="rounded-lg bg-slate-900 px-3 py-2 text-xs font-semibold text-white disabled:opacity-50 whitespace-nowrap">{busy === item.id ? 'Đang retry…' : 'Retry'}</button>}</td></tr>; })}
      </tbody></table></div>
    </div>
  );
}
