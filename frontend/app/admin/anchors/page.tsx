'use client';

import { useState } from 'react';
import { EmptyState } from '@/components/EmptyState';
import { FeedbackBanner } from '@/components/FeedbackBanner';
import { PageHeader } from '@/components/PageHeader';
import { StatusBadge } from '@/components/StatusBadge';
import { explorerTxUrl } from '@/features/credits/history.mjs';
import { useAsyncResource } from '@/hooks/useAsyncResource';
import { apiFetch } from '@/lib/api';
import { formatDateTime, formatNumber } from '@/lib/formatters';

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
  const [busy, setBusy] = useState(false);
  const [message, setMessage] = useState<string | null>(null);

  const { data: anchors, loading, error, setError, reload } = useAsyncResource<Anchor[]>(
    () => apiFetch<Anchor[]>('/api/admin/anchors'),
    {
      initialData: [],
      fallbackError: 'Không thể tải ledger anchors',
    },
  );

  const create = async () => {
    setBusy(true);
    setError(null);
    setMessage(null);
    try {
      await apiFetch('/api/admin/anchors', { method: 'POST' });
      setMessage('Đã tạo ledger anchor mới.');
      await reload();
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Neo hash thất bại');
    } finally {
      setBusy(false);
    }
  };

  return (
    <div className="max-w-6xl mx-auto space-y-6">
      <PageHeader
        title="Ledger anchors"
        subtitle="Phân biệt bản ghi, giao dịch Sui và bằng chứng lưu trữ. Digest giả lập không được tạo liên kết explorer."
        actions={
          <button
            type="button"
            onClick={() => void create()}
            disabled={busy}
            className="rounded-lg bg-slate-900 px-4 py-2 text-sm font-semibold text-white disabled:opacity-50 whitespace-nowrap"
          >
            {busy ? 'Đang neo…' : 'Neo hash mới'}
          </button>
        }
        onRefresh={() => void reload()}
        refreshing={loading}
      />

      <FeedbackBanner tone="success" message={message} onDismiss={() => setMessage(null)} />
      <FeedbackBanner tone="error" message={error} onDismiss={() => setError(null)} />

      <div className="md:hidden space-y-3">
        {anchors.length === 0 ? (
          <EmptyState title="Chưa có anchor nào." />
        ) : (
          anchors.map((a) => {
            const url = isRealDigest(a.suiTxDigest) ? explorerTxUrl(a.suiTxDigest) : null;
            return (
              <article key={a.id} className="rounded-xl border border-slate-200 bg-white p-4 shadow-sm space-y-3 min-w-0">
                <div className="flex items-start justify-between gap-2">
                  <div className="min-w-0">
                    <div className="font-mono text-xs text-slate-800 break-all">{a.id}</div>
                    <div className="mt-1 text-xs text-slate-500">
                      {formatNumber(a.entryCount)} entries · {formatDateTime(a.createdAt)}
                    </div>
                  </div>
                  <StatusBadge tone="neutral" className="shrink-0">
                    {a.status}
                  </StatusBadge>
                </div>
                <dl className="grid grid-cols-1 gap-2.5 text-xs">
                  <div className="min-w-0">
                    <dt className="text-slate-500">SHA-256</dt>
                    <dd className="mt-0.5 font-mono text-slate-800 break-all">{a.batchSha256Hash}</dd>
                  </div>
                  <div className="min-w-0">
                    <dt className="text-slate-500">Sui tx</dt>
                    <dd className="mt-0.5 font-mono break-all">
                      {url ? (
                        <a href={url} target="_blank" rel="noopener noreferrer" className="text-teal-700 underline break-all">
                          {a.suiTxDigest}
                        </a>
                      ) : (
                        <span>
                          {a.suiTxDigest}
                          {isRealDigest(a.suiTxDigest) ? '' : ' (không phải digest on-chain)'}
                        </span>
                      )}
                    </dd>
                  </div>
                  <div className="min-w-0">
                    <dt className="text-slate-500">Storage evidence</dt>
                    <dd className="mt-0.5 break-all">
                      {a.walrusBlobId ? (
                        <span className="font-mono text-slate-800">{a.walrusBlobId}</span>
                      ) : (
                        <span className="text-slate-500">Không có blob Walrus đã xác minh</span>
                      )}
                    </dd>
                  </div>
                </dl>
              </article>
            );
          })
        )}
      </div>

      <div className="hidden md:block overflow-x-auto rounded-xl border border-slate-200 bg-white shadow-sm">
        <table className="w-full min-w-[900px] text-left text-sm">
          <thead className="bg-slate-50">
            <tr>
              {['Anchor', 'Entries', 'SHA-256', 'Sui tx', 'Storage evidence', 'Thời gian'].map((h) => (
                <th key={h} className="p-4 font-semibold text-slate-600">{h}</th>
              ))}
            </tr>
          </thead>
          <tbody>
            {anchors.length === 0 ? (
              <tr>
                <td colSpan={6} className="p-8 text-center text-slate-500">
                  Chưa có anchor nào.
                </td>
              </tr>
            ) : (
              anchors.map((a) => {
                const url = isRealDigest(a.suiTxDigest) ? explorerTxUrl(a.suiTxDigest) : null;
                return (
                  <tr key={a.id} className="border-t border-slate-100">
                    <td className="p-4">
                      <div className="font-mono text-xs break-all">{a.id}</div>
                      <div className="mt-1">
                        <StatusBadge tone="neutral">{a.status}</StatusBadge>
                      </div>
                    </td>
                    <td className="p-4">{formatNumber(a.entryCount)}</td>
                    <td className="max-w-[220px] break-all p-4 font-mono text-xs">{a.batchSha256Hash}</td>
                    <td className="max-w-[260px] break-all p-4 font-mono text-xs">
                      {url ? (
                        <a href={url} target="_blank" rel="noopener noreferrer" className="text-teal-700 underline break-all">
                          {a.suiTxDigest}
                        </a>
                      ) : (
                        <span>
                          {a.suiTxDigest}
                          {isRealDigest(a.suiTxDigest) ? '' : ' (không phải digest on-chain)'}
                        </span>
                      )}
                    </td>
                    <td className="p-4 text-xs max-w-[220px] break-all">
                      {a.walrusBlobId ? (
                        <span className="font-mono">{a.walrusBlobId}</span>
                      ) : (
                        <span className="text-slate-500">Không có blob Walrus đã xác minh</span>
                      )}
                    </td>
                    <td className="p-4 text-xs text-slate-500 whitespace-nowrap">{formatDateTime(a.createdAt)}</td>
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
