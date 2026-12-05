'use client';

import { useEffect, useState } from 'react';
import { apiFetch } from '@/lib/api';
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

export default function MerchantAuditEvidencePage() {
  const { role } = useAuthStore();
  const [bundles, setBundles] = useState<ReturnType<typeof normalizeEvidenceBundle>[]>([]);
  const [verifications, setVerifications] = useState<Record<string, VerifyResponse>>({});
  const [downloadedManifest, setDownloadedManifest] = useState<{ bundleId: string; manifest: unknown } | null>(null);
  const [periodStart, setPeriodStart] = useState('');
  const [periodEnd, setPeriodEnd] = useState('');
  const [loading, setLoading] = useState(true);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [message, setMessage] = useState<string | null>(null);

  const loadBundles = async () => {
    setLoading(true);
    setError(null);
    try {
      const list = await apiFetch<RawEvidenceBundle[]>('/api/portal/audit-evidence');
      setBundles(list.map(normalizeEvidenceBundle));
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Không thể tải danh sách gói bằng chứng kiểm toán.');
    } finally {
      setLoading(false);
    }
  };

  useEffect(() => {
    let active = true;
    apiFetch<RawEvidenceBundle[]>('/api/portal/audit-evidence')
      .then((list) => {
        if (active) setBundles(list.map(normalizeEvidenceBundle));
      })
      .catch((err) => {
        if (active) setError(err instanceof Error ? err.message : 'Không thể tải danh sách gói bằng chứng.');
      })
      .finally(() => {
        if (active) setLoading(false);
      });
    return () => {
      active = false;
    };
  }, []);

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
      <div className="flex flex-wrap items-center justify-between gap-3">
        <div>
          <h1 className="text-2xl font-bold text-slate-900">Bằng chứng Kiểm toán Mã hóa (Walrus & Seal/AES-GCM)</h1>
          <p className="text-sm text-slate-500 mt-1">
            Đóng gói manifest giao dịch đối soát, mã hóa AES-256-GCM trước khi lưu Walrus/local store và neo hash lên Sui.
          </p>
        </div>
        <button
          onClick={loadBundles}
          disabled={loading || busy}
          className="px-3 py-1.5 rounded-lg border border-slate-300 bg-white text-sm hover:bg-slate-50 disabled:opacity-60"
        >
          Làm mới
        </button>
      </div>

      {error && (
        <div className="p-4 rounded-lg bg-red-50 border border-red-200 text-red-700 text-sm">{error}</div>
      )}
      {message && (
        <div className="p-4 rounded-lg bg-emerald-50 border border-emerald-200 text-emerald-700 text-sm">{message}</div>
      )}

      {canCreate && (
        <form onSubmit={handleCreate} className="bg-white border border-slate-200 rounded-md p-5 space-y-4">
          <h2 className="text-base font-semibold text-slate-900">Tạo Gói Bằng chứng Mới</h2>
          <div className="grid grid-cols-1 md:grid-cols-3 gap-4 items-end">
            <div>
              <label className="block text-xs font-medium text-slate-600 mb-1">Từ thời điểm (tùy chọn)</label>
              <input
                type="datetime-local"
                value={periodStart}
                onChange={(e) => setPeriodStart(e.target.value)}
                className="w-full px-3 py-2 border border-slate-300 rounded text-sm"
              />
            </div>
            <div>
              <label className="block text-xs font-medium text-slate-600 mb-1">Đến thời điểm (tùy chọn)</label>
              <input
                type="datetime-local"
                value={periodEnd}
                onChange={(e) => setPeriodEnd(e.target.value)}
                className="w-full px-3 py-2 border border-slate-300 rounded text-sm"
              />
            </div>
            <button
              type="submit"
              disabled={busy}
              className="px-4 py-2 rounded bg-teal-700 text-white text-sm font-medium hover:bg-teal-800 disabled:opacity-60"
            >
              {busy ? 'Đang đóng gói...' : 'Tạo & Mã hóa Bằng chứng'}
            </button>
          </div>
        </form>
      )}

      {loading ? (
        <div className="text-sm text-slate-500">Đang tải danh sách gói bằng chứng...</div>
      ) : bundles.length === 0 ? (
        <div className="bg-white border border-slate-200 rounded-md p-6 text-sm text-slate-500">
          Chưa có gói bằng chứng kiểm toán nào.
        </div>
      ) : (
        <div className="bg-white border border-slate-200 rounded-md overflow-hidden">
          <div className="overflow-x-auto">
            <table className="w-full min-w-[820px] text-left border-collapse text-sm">
              <thead>
                <tr className="bg-slate-50 border-b border-slate-200 text-xs text-slate-500 uppercase">
                  <th className="py-3 px-4">Bundle ID</th>
                  <th className="py-3 px-4">Bản ghi</th>
                  <th className="py-3 px-4">Mã hóa / Walrus</th>
                  <th className="py-3 px-4">Sui Anchor & SHA-256</th>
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
                        <div className="text-slate-400">{b.createdAt ? new Date(b.createdAt).toLocaleString('vi-VN') : '-'}</div>
                      </td>
                      <td className="py-3 px-4">{b.entryCount}</td>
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
                        <span
                          className={`inline-block px-2 py-0.5 rounded font-medium ${
                            badge.tone === 'success'
                              ? 'bg-emerald-100 text-emerald-700'
                              : badge.tone === 'danger'
                                ? 'bg-red-100 text-red-700'
                                : badge.tone === 'pending'
                                  ? 'bg-amber-100 text-amber-800'
                                  : 'bg-slate-100 text-slate-600'
                          }`}
                        >
                          {badge.label}
                        </span>
                      </td>
                      <td className="py-3 px-4 text-right space-x-2 whitespace-nowrap">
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
          <pre className="bg-slate-900 text-slate-100 p-4 rounded text-xs max-w-full overflow-auto max-h-96 whitespace-pre-wrap break-words">
            {JSON.stringify(downloadedManifest.manifest, null, 2)}
          </pre>
        </div>
      )}
    </div>
  );
}
