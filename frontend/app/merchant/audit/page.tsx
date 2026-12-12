'use client';

import { useState } from 'react';
import { EmptyState } from '@/components/EmptyState';
import { FeedbackBanner } from '@/components/FeedbackBanner';
import { PageHeader } from '@/components/PageHeader';
import { StatusBadge, type StatusTone } from '@/components/StatusBadge';
import { useAsyncResource } from '@/hooks/useAsyncResource';
import { apiFetch } from '@/lib/api';
import { formatDateTime, formatNumber } from '@/lib/formatters';
import { classifyEvidenceVerification, normalizeEvidenceBundle } from '@/features/evidence/contracts.mjs';
import { useAuthStore } from '@/store/autoStore';

interface RawEvidenceBundle {
  id: string;
  tenantId: string | null;
  periodStart: string | null;
  periodEnd: string | null;
  entryCount: number;
  manifestSha256: string;
  suiTxDigest: string | null;
  walrusBlobId: string | null;
  encryptionAlgorithm: string;
  encryptionMode: string;
  sealPolicyId: string | null;
  status: string;
  createdBy: string;
  createdAt: string | null;
  expiresAt: string | null;
}

interface VerifyResponse {
  bundleId: string;
  verified: boolean;
  hashMatches: boolean;
  anchorRecorded: boolean;
  walrusBlobId: string | null;
  walrusAccessible: boolean;
  encryptionAlgorithm: string;
  encryptionMode: string;
  suiTxDigest: string | null;
  checkedAt: string;
  error?: string | null;
}

function evidenceTone(tone: string): StatusTone {
  if (tone === 'success' || tone === 'danger') return tone;
  if (tone === 'pending') return 'warning';
  return 'neutral';
}

export default function MerchantAuditEvidencePage() {
  const { role } = useAuthStore();
  const [verifications, setVerifications] = useState<Record<string, VerifyResponse>>({});
  const [downloadedManifest, setDownloadedManifest] = useState<{ bundleId: string; manifest: unknown } | null>(null);
  const [periodStart, setPeriodStart] = useState('');
  const [periodEnd, setPeriodEnd] = useState('');
  const [busy, setBusy] = useState(false);
  const [message, setMessage] = useState<string | null>(null);

  const {
    data: bundles,
    loading,
    error,
    setError,
    reload: loadBundles,
  } = useAsyncResource<ReturnType<typeof normalizeEvidenceBundle>[]>(
    async () => {
      const list = await apiFetch<RawEvidenceBundle[]>('/api/portal/audit-evidence');
      return list.map(normalizeEvidenceBundle);
    },
    {
      initialData: [],
      fallbackError: 'Không thể tải danh sách gói bằng chứng kiểm toán.',
    },
  );

  const handleCreate = async (e: React.FormEvent) => {
    e.preventDefault();
    setBusy(true);
    setError(null);
    setMessage(null);
    try {
      const body: Record<string, string> = {};
      if (periodStart.trim()) body.periodStart = new Date(periodStart).toISOString();
      if (periodEnd.trim()) body.periodEnd = new Date(periodEnd).toISOString();
      const created = await apiFetch<RawEvidenceBundle>('/api/portal/audit-evidence', {
        method: 'POST',
        body: JSON.stringify(body),
      });
      setMessage(`Đã tạo gói bằng chứng ${created.id} (thuật toán ${created.encryptionAlgorithm}).`);
      await loadBundles();
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Tạo gói bằng chứng thất bại.');
    } finally {
      setBusy(false);
    }
  };

  const handleVerify = async (bundleId: string) => {
    setBusy(true);
    setError(null);
    try {
      const res = await apiFetch<VerifyResponse>(`/api/portal/audit-evidence/${encodeURIComponent(bundleId)}/verify`, {
        method: 'POST',
      });
      setVerifications((prev) => ({ ...prev, [bundleId]: res }));
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Xác minh gói bằng chứng thất bại.');
    } finally {
      setBusy(false);
    }
  };

  const handleDownload = async (bundleId: string) => {
    setBusy(true);
    setError(null);
    try {
      const res = await apiFetch<{ id: string; manifest: unknown }>(
        `/api/portal/audit-evidence/${encodeURIComponent(bundleId)}/download`,
      );
      setDownloadedManifest({ bundleId: res.id, manifest: res.manifest });
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Giải mã & tải gói bằng chứng thất bại.');
    } finally {
      setBusy(false);
    }
  };

  const canCreate = role === 'MERCHANT';

  return (
    <div className="max-w-6xl mx-auto space-y-6">
      <PageHeader
        title="Bằng chứng Kiểm toán Mã hóa (Walrus & Seal/AES-GCM)"
        subtitle="Đóng gói manifest giao dịch đối soát, mã hóa AES-256-GCM trước khi lưu Walrus/local store và neo hash lên Sui."
        onRefresh={() => void loadBundles()}
        refreshing={loading}
        refreshDisabled={busy}
      />

      <FeedbackBanner tone="error" message={error} onDismiss={() => setError(null)} />
      <FeedbackBanner tone="success" message={message} onDismiss={() => setMessage(null)} />

      {canCreate && (
        <form onSubmit={handleCreate} className="bg-white border border-slate-200 rounded-md p-5 space-y-4">
          <h2 className="text-base font-semibold text-slate-900">Tạo Gói Bằng chứng Mới</h2>
          <div className="grid grid-cols-1 md:grid-cols-3 gap-4 items-end">
            <div className="min-w-0">
              <label className="block text-xs font-medium text-slate-600 mb-1">Từ thời điểm (tùy chọn)</label>
              <input
                type="datetime-local"
                value={periodStart}
                onChange={(e) => setPeriodStart(e.target.value)}
                className="w-full min-w-0 max-w-full px-3 py-2 border border-slate-300 rounded text-sm"
              />
            </div>
            <div className="min-w-0">
              <label className="block text-xs font-medium text-slate-600 mb-1">Đến thời điểm (tùy chọn)</label>
              <input
                type="datetime-local"
                value={periodEnd}
                onChange={(e) => setPeriodEnd(e.target.value)}
                className="w-full min-w-0 max-w-full px-3 py-2 border border-slate-300 rounded text-sm"
              />
            </div>
            <button
              type="submit"
              disabled={busy}
              className="w-full md:w-auto px-4 py-2 rounded bg-teal-700 text-white text-sm font-medium hover:bg-teal-800 disabled:opacity-60"
            >
              {busy ? 'Đang đóng gói...' : 'Tạo & Mã hóa Bằng chứng'}
            </button>
          </div>
        </form>
      )}

      {loading && bundles.length === 0 ? (
        <div className="text-sm text-slate-500">Đang tải danh sách gói bằng chứng...</div>
      ) : bundles.length === 0 ? (
        <EmptyState title="Chưa có gói bằng chứng kiểm toán nào." />
      ) : (
        <div className="bg-white border border-slate-200 rounded-md overflow-hidden">
          {/* Mobile card view */}
          <div className="md:hidden divide-y divide-slate-100">
            {bundles.map((b) => {
              const v = verifications[b.id] ?? null;
              const badge = classifyEvidenceVerification(v, b);
              return (
                <article key={b.id} className="p-4 space-y-3 text-xs">
                  <div className="flex flex-wrap items-start justify-between gap-2">
                    <div className="min-w-0">
                      <div className="font-mono font-semibold text-slate-800 break-all">{b.id}</div>
                      <div className="text-slate-400 mt-0.5">{formatDateTime(b.createdAt, '-')}</div>
                    </div>
                    <StatusBadge tone={evidenceTone(badge.tone)} className="shrink-0 rounded px-2 font-medium">
                      {badge.label}
                    </StatusBadge>
                  </div>
                  <dl className="grid grid-cols-1 gap-2">
                    <div className="flex items-center justify-between gap-2">
                      <dt className="text-slate-500">Số bản ghi</dt>
                      <dd className="font-semibold text-slate-900">{formatNumber(b.entryCount)}</dd>
                    </div>
                    <div className="min-w-0">
                      <dt className="text-slate-500">Mã hóa / Walrus</dt>
                      <dd className="mt-0.5">
                        <div className="font-medium text-slate-800">{b.encryptionAlgorithm} ({b.encryptionMode})</div>
                        <div className="text-slate-500 font-mono break-all mt-0.5">
                          {b.walrusBlobId ? `Walrus: ${b.walrusBlobId}` : 'Walrus: chưa cấu hình (encrypted DB)'}
                        </div>
                      </dd>
                    </div>
                    <div className="min-w-0">
                      <dt className="text-slate-500">Sui Anchor &amp; SHA-256</dt>
                      <dd className="font-mono mt-0.5 space-y-0.5">
                        <div className="break-all text-slate-700">SHA: {b.manifestSha256}</div>
                        <div className="break-all text-slate-500">Sui: {b.suiTxDigest ?? 'Chưa có txDigest'}</div>
                      </dd>
                    </div>
                  </dl>
                  <div className="flex flex-wrap gap-2 pt-1">
                    <button
                      type="button"
                      onClick={() => handleVerify(b.id)}
                      disabled={busy}
                      className="flex-1 min-w-[110px] min-h-[38px] px-3 py-1.5 rounded border border-teal-600 text-teal-700 font-medium hover:bg-teal-50 disabled:opacity-60"
                    >
                      Xác minh
                    </button>
                    <button
                      type="button"
                      onClick={() => handleDownload(b.id)}
                      disabled={busy}
                      className="flex-1 min-w-[110px] min-h-[38px] px-3 py-1.5 rounded border border-slate-300 text-slate-700 font-medium hover:bg-slate-50 disabled:opacity-60"
                    >
                      Giải mã JSON
                    </button>
                  </div>
                </article>
              );
            })}
          </div>

          {/* Desktop & Tablet table view */}
          <div className="hidden md:block portal-table-scroll">
            <table className="w-full min-w-[820px] text-left border-collapse text-sm">
              <thead>
                <tr className="bg-slate-50 border-b border-slate-200 text-xs text-slate-500 uppercase">
                  <th className="py-3 px-4">Bundle ID</th>
                  <th className="py-3 px-4">Bản ghi</th>
                  <th className="py-3 px-4">Mã hóa / Walrus</th>
                  <th className="py-3 px-4">Sui Anchor &amp; SHA-256</th>
                  <th className="py-3 px-4">Xác minh mật mã</th>
                  <th className="py-3 px-4 text-right">Thao tác</th>
                </tr>
              </thead>
              <tbody className="divide-y divide-slate-100">
                {bundles.map((b) => {
                  const v = verifications[b.id] ?? null;
                  const badge = classifyEvidenceVerification(v, b);
                  return (
                    <tr key={b.id} className="hover:bg-slate-50">
                      <td className="py-3 px-4 font-mono text-xs text-slate-800">
                        <div className="break-all">{b.id}</div>
                        <div className="text-slate-400">{formatDateTime(b.createdAt, '-')}</div>
                      </td>
                      <td className="py-3 px-4">{formatNumber(b.entryCount)}</td>
                      <td className="py-3 px-4 text-xs">
                        <div className="font-medium text-slate-800">{b.encryptionAlgorithm} ({b.encryptionMode})</div>
                        <div className="text-slate-500 font-mono truncate max-w-[180px]" title={b.walrusBlobId ?? ''}>
                          {b.walrusBlobId ? `Walrus: ${b.walrusBlobId}` : 'Walrus: chưa cấu hình (encrypted DB)'}
                        </div>
                      </td>
                      <td className="py-3 px-4 text-xs font-mono">
                        <div className="truncate max-w-[160px]" title={b.manifestSha256}>SHA: {b.manifestSha256}</div>
                        <div className="text-slate-500 truncate max-w-[160px]" title={b.suiTxDigest ?? ''}>
                          Sui: {b.suiTxDigest ?? 'Chưa có txDigest'}
                        </div>
                      </td>
                      <td className="py-3 px-4 text-xs">
                        <StatusBadge tone={evidenceTone(badge.tone)} className="rounded px-2 font-medium">
                          {badge.label}
                        </StatusBadge>
                      </td>
                      <td className="py-3 px-4 text-right whitespace-nowrap">
                        <div className="inline-flex items-center justify-end gap-2">
                          <button
                            type="button"
                            onClick={() => handleVerify(b.id)}
                            disabled={busy}
                            className="px-2.5 py-1 rounded border border-teal-600 text-teal-700 text-xs font-medium hover:bg-teal-50 disabled:opacity-60"
                          >
                            Xác minh
                          </button>
                          <button
                            type="button"
                            onClick={() => handleDownload(b.id)}
                            disabled={busy}
                            className="px-2.5 py-1 rounded border border-slate-300 text-slate-700 text-xs font-medium hover:bg-slate-50 disabled:opacity-60"
                          >
                            Giải mã JSON
                          </button>
                        </div>
                      </td>
                    </tr>
                  );
                })}
              </tbody>
            </table>
          </div>
        </div>
      )}

      {downloadedManifest && (
        <div className="min-w-0 bg-white border border-slate-200 rounded-md p-5 space-y-2">
          <div className="flex flex-wrap items-center justify-between gap-2">
            <h3 className="text-sm font-semibold text-slate-900 break-all">
              Nội dung Manifest đã giải mã ({downloadedManifest.bundleId})
            </h3>
            <button
              type="button"
              onClick={() => setDownloadedManifest(null)}
              className="text-xs text-slate-500 hover:text-slate-800"
            >
              Đóng
            </button>
          </div>
          <pre className="bg-slate-900 text-slate-100 p-4 rounded text-xs min-w-0 max-w-full overflow-x-auto max-h-96 whitespace-pre-wrap break-words">
            {JSON.stringify(downloadedManifest.manifest, null, 2)}
          </pre>
        </div>
      )}
    </div>
  );
}
