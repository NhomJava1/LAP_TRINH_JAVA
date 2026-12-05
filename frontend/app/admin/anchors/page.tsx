'use client';

import { useCallback, useEffect, useState } from 'react';
import { apiFetch } from '@/lib/api';
import { explorerTxUrl } from '@/features/credits/history.mjs';

type Anchor = {
  id: string;
  entryCount: number;
  batchSha256Hash: string;
  suiTxDigest: string;
  walrusBlobId: string | null;
  status: string;
  createdAt: string | null;
};

function isRealDigest(digest: string | null | undefined) {
  return Boolean(digest) && !/^(mock|anchor)_/i.test(digest!);
}

export default function AdminAnchorsPage() {
  const [anchors, setAnchors] = useState<Anchor[]>([]);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [message, setMessage] = useState<string | null>(null);

  const load = useCallback(async () => {
    setError(null);
    try {
      setAnchors(await apiFetch<Anchor[]>('/api/admin/anchors'));
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Không thể tải ledger anchors');
    }
  }, []);

  useEffect(() => {
    const timer = window.setTimeout(() => void load(), 0);
    return () => window.clearTimeout(timer);
  }, [load]);

  const create = async () => {
    setBusy(true);
    setError(null);
    setMessage(null);
    try {
      await apiFetch('/api/admin/anchors', { method: 'POST' });
      setMessage('Đã tạo ledger anchor mới.');
      await load();
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Neo hash thất bại');
    } finally {
      setBusy(false);
    }
  };

  return (
    <div className="max-w-6xl mx-auto space-y-6">
      <div className="flex flex-wrap items-center justify-between gap-4"><div><h1 className="text-2xl font-bold text-slate-900">Ledger anchors</h1><p className="text-sm text-slate-500 mt-1">Phân biệt bản ghi, giao dịch Sui và bằng chứng lưu trữ. Digest giả lập không được tạo liên kết explorer.</p></div><button onClick={() => void create()} disabled={busy} className="rounded-lg bg-slate-900 px-4 py-2 text-sm font-semibold text-white disabled:opacity-50">{busy ? 'Đang neo…' : 'Neo hash mới'}</button></div>
      {message && <div role="status" className="rounded-lg border border-emerald-200 bg-emerald-50 p-4 text-sm text-emerald-800">{message}</div>}
      {error && <div role="alert" className="rounded-lg border border-red-200 bg-red-50 p-4 text-sm text-red-800">{error}</div>}
      <div className="overflow-x-auto rounded-xl border border-slate-200 bg-white shadow-sm"><table className="w-full min-w-[900px] text-left text-sm"><thead className="bg-slate-50"><tr>{['Anchor','Entries','SHA-256','Sui tx','Storage evidence','Thời gian'].map((h) => <th key={h} className="p-4 font-semibold text-slate-600">{h}</th>)}</tr></thead><tbody>
        {anchors.length === 0 ? <tr><td colSpan={6} className="p-8 text-center text-slate-500">Chưa có anchor nào.</td></tr> : anchors.map((a) => { const url = isRealDigest(a.suiTxDigest) ? explorerTxUrl(a.suiTxDigest) : null; return <tr key={a.id} className="border-t border-slate-100"><td className="p-4"><div className="font-mono text-xs">{a.id}</div><div className="text-xs text-slate-500">{a.status}</div></td><td className="p-4">{a.entryCount}</td><td className="max-w-[220px] break-all p-4 font-mono text-xs">{a.batchSha256Hash}</td><td className="max-w-[260px] break-all p-4 font-mono text-xs">{url ? <a href={url} target="_blank" rel="noopener noreferrer" className="text-teal-700 underline">{a.suiTxDigest}</a> : <span>{a.suiTxDigest}{isRealDigest(a.suiTxDigest) ? '' : ' (không phải digest on-chain)'}</span>}</td><td className="p-4 text-xs max-w-[220px] break-all">{a.walrusBlobId ? <span className="font-mono">{a.walrusBlobId}</span> : <span className="text-slate-500">Không có blob Walrus đã xác minh</span>}</td><td className="p-4 text-xs text-slate-500">{a.createdAt ? new Date(a.createdAt).toLocaleString('vi-VN') : '—'}</td></tr>; })}
      </tbody></table></div>
    </div>
  );
}
