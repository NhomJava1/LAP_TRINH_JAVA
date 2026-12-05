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

  const load = useCallback(async (nextStatus = status) => {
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
  }, [status]);

  useEffect(() => {
    const timer = window.setTimeout(() => void load(''), 0);
    return () => window.clearTimeout(timer);
  }, [load]);

  const retry = async (id: string) => {
    setBusy(id);
    setError(null);
    try {
      await apiFetch(`/api/admin/settlements/${encodeURIComponent(id)}/retry`, { method: 'POST' });
      await load();
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Retry settlement thất bại');
    } finally {
      setBusy(null);
    }
  };

  return (
    <div className="max-w-6xl mx-auto space-y-6">
      <div className="flex flex-wrap items-center justify-between gap-4">
        <div><h1 className="text-2xl font-bold text-slate-900">Settlement operations</h1><p className="text-sm text-slate-500 mt-1">Theo dõi Outbox → Signer → Sui và retry đúng trạng thái được Core cho phép.</p></div>
        <div className="flex gap-2">
          <select value={status} onChange={(e) => { setStatus(e.target.value); void load(e.target.value); }} className="rounded-lg border border-slate-300 bg-white px-3 py-2 text-sm">
            <option value="">Tất cả trạng thái</option><option value="PENDING">Đang chờ</option><option value="SETTLED">Đã settlement</option><option value="FAILED">Thất bại</option><option value="PAUSED_GAS_QUOTA">Tạm dừng quota gas</option>
          </select>
          <button onClick={() => void load()} className="rounded-lg border border-slate-300 bg-white px-3 py-2 text-sm">Làm mới</button>
        </div>
      </div>
      {error && <div role="alert" className="rounded-lg border border-red-200 bg-red-50 p-4 text-sm text-red-800">{error}</div>}
      <div className="overflow-x-auto rounded-xl border border-slate-200 bg-white shadow-sm"><table className="w-full min-w-[1050px] text-left text-sm"><thead className="bg-slate-50"><tr>{['Event','Tenant / Customer','Loại','Seq / Gas','Trạng thái','Digest / lỗi','Thao tác'].map((h) => <th key={h} className="p-4 font-semibold text-slate-600">{h}</th>)}</tr></thead><tbody>
        {loading ? <tr><td colSpan={7} className="p-8 text-center text-slate-500">Đang tải...</td></tr> : items.length === 0 ? <tr><td colSpan={7} className="p-8 text-center text-slate-500">Không có settlement trong phạm vi này.</td></tr> : items.map((item) => { const kind = settlementStatusStyle(item.status); const style = kind === 'success' ? 'bg-emerald-100 text-emerald-700' : kind === 'pending' || kind === 'warning' ? 'bg-amber-100 text-amber-800' : kind === 'danger' ? 'bg-red-100 text-red-700' : 'bg-slate-100 text-slate-700'; return <tr key={item.id} className="border-t border-slate-100 align-top"><td className="p-4"><div className="font-mono text-xs">{item.id}</div><div className="mt-1 text-xs text-slate-500">{item.createdAt ? new Date(item.createdAt).toLocaleString('vi-VN') : '—'}</div></td><td className="p-4 text-xs"><div>{item.tenantId ?? '—'}</div><div className="text-slate-500">{item.customerId ?? '—'}</div></td><td className="p-4"><span className="font-medium">{item.eventType}</span><div className="text-xs text-slate-500">{item.settlementMode}</div></td><td className="p-4 font-mono text-xs"><div>Seq: {item.chainSeq ?? '—'}</div><div>Gas: {item.gasUsedMist ?? '—'}</div></td><td className="p-4"><span className={`rounded px-2 py-1 text-xs font-semibold ${style}`}>{labels[item.status] ?? item.status}</span><div className="mt-1 text-xs text-slate-500">Retry: {item.retryCount}</div></td><td className="max-w-xs p-4 text-xs break-all">{item.txDigest ? <span className="font-mono">{item.txDigest}</span> : item.lastError ? <span className="text-red-700">{item.lastError}</span> : '—'}</td><td className="p-4">{(item.status === 'FAILED' || item.status === 'PAUSED_GAS_QUOTA') && <button disabled={busy === item.id} onClick={() => void retry(item.id)} className="rounded-lg bg-slate-900 px-3 py-2 text-xs font-semibold text-white disabled:opacity-50">{busy === item.id ? 'Đang retry…' : 'Retry'}</button>}</td></tr>; })}
      </tbody></table></div>
    </div>
  );
}
