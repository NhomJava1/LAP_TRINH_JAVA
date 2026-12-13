'use client';

import { useRef, useState } from 'react';
import { EmptyState } from '@/components/EmptyState';
import { FeedbackBanner } from '@/components/FeedbackBanner';
import { PageHeader } from '@/components/PageHeader';
import { StatusBadge, type StatusTone } from '@/components/StatusBadge';
import { useAsyncResource } from '@/hooks/useAsyncResource';
import { apiFetch } from '@/lib/api';
import { formatDateTime, formatNumber } from '@/lib/formatters';

type RawAccountDiff = {
  accountKey?: string;
  tenantId?: string;
  customerId?: string;
  objectId?: string;
  dbBalance?: number | string;
  chainBalance?: number | string;
  dbSeq?: number;
  dbExpectedSeq?: number;
  expectedSeq?: number;
  chainSeq?: number;
  chainSequence?: number;
  status?: string;
  reason?: string;
};

type AccountDiff = {
  tenantId?: string;
  customerId?: string;
  objectId?: string;
  dbBalance?: number | string;
  chainBalance?: number | string;
  dbSeq?: number;
  chainSeq?: number;
  status?: string;
};

type Report = {
  id: string;
  scopeTenantId?: string | null;
  packageId?: string | null;
  network?: string | null;
  matchedAccounts?: number | null;
  mismatchedAccounts?: number | null;
  accountDiffs?: string | null;
  dbSettledIssuePoints: number;
  dbSettledRedeemPoints: number;
  dbSettledExpiredPoints?: number | null;
  chainBalanceValue: number;
  deltaPoints: number;
  status: string;
  details: string;
  createdAt: string | null;
};

type TenantItem = {
  id: string;
  name: string;
};

function parseDiffs(raw?: string | null): AccountDiff[] {
  if (!raw) return [];
  try {
    const parsed = JSON.parse(raw) as unknown;
    if (!Array.isArray(parsed)) return [];
    return (parsed as RawAccountDiff[]).map((item) => {
      let tenantId = item.tenantId;
      let customerId = item.customerId;
      if ((!tenantId || !customerId) && typeof item.accountKey === 'string') {
        const sep = item.accountKey.indexOf(':');
        if (sep !== -1) {
          tenantId = tenantId || item.accountKey.slice(0, sep) || undefined;
          customerId = customerId || item.accountKey.slice(sep + 1) || undefined;
        } else if (!customerId && item.accountKey) {
          customerId = item.accountKey;
        }
      }
      return {
        tenantId,
        customerId,
        objectId: item.objectId,
        dbBalance: item.dbBalance,
        chainBalance: item.chainBalance,
        dbSeq: item.dbSeq ?? item.dbExpectedSeq ?? item.expectedSeq,
        chainSeq: item.chainSeq ?? item.chainSequence,
        status: item.status ?? item.reason ?? 'MISMATCH',
      };
    });
  } catch {
    return [];
  }
}

function reportTone(status: string): StatusTone {
  if (status === 'MATCHED') return 'success';
  if (status === 'MISMATCH_ALERT') return 'danger';
  return 'neutral';
}

export default function AdminReconciliationPage() {
  const [tenants, setTenants] = useState<TenantItem[]>([]);
  const tenantsLoadedRef = useRef(false);
  const [selectedTenantId, setSelectedTenantId] = useState('');
  const [busy, setBusy] = useState(false);
  const [message, setMessage] = useState<string | null>(null);

  const { data: reports, loading, error, setError, reload } = useAsyncResource<Report[]>(
    async () => {
      if (!tenantsLoadedRef.current) {
        const [reportList, tenantList] = await Promise.all([
          apiFetch<Report[]>('/api/admin/reconcile/reports'),
          apiFetch<TenantItem[]>('/api/admin/tenants').catch(() => [] as TenantItem[]),
        ]);
        tenantsLoadedRef.current = true;
        setTenants(tenantList);
        return reportList;
      }
      return apiFetch<Report[]>('/api/admin/reconcile/reports');
    },
    {
      initialData: [],
      fallbackError: 'Không thể tải báo cáo đối soát',
    },
  );

  const run = async () => {
    setBusy(true);
    setError(null);
    setMessage(null);
    try {
      const qs = selectedTenantId ? `?tenantId=${encodeURIComponent(selectedTenantId)}` : '';
      const report = await apiFetch<Report>(`/api/admin/reconcile${qs}`, { method: 'POST' });
      setMessage(
        `Đã chạy đối soát (${report.scopeTenantId ?? 'Toàn hệ thống'}): ${report.status}.`,
      );
      await reload();
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Chạy đối soát thất bại');
    } finally {
      setBusy(false);
    }
  };

  return (
    <div className="max-w-6xl mx-auto space-y-6">
      <PageHeader
        title="Đối soát DB ↔ Sui (Scoped & Per-Account Diff)"
        subtitle="Đối chiếu từng tài khoản CreditAccount trên Sui (balance & seq) với PostgreSQL ledger; delta khác 0 luôn bật cảnh báo."
        actions={
          <>
            <select
              value={selectedTenantId}
              onChange={(e) => setSelectedTenantId(e.target.value)}
              className="w-full sm:w-auto max-w-full min-w-0 rounded-lg border border-slate-300 bg-white px-3 py-2 text-sm"
            >
              <option value="">Toàn hệ thống</option>
              {tenants.map((t) => (
                <option key={t.id} value={t.id}>
                  {t.name} ({t.id})
                </option>
              ))}
            </select>
            <button
              type="button"
              onClick={() => void run()}
              disabled={busy}
              className="w-full sm:w-auto rounded-lg bg-slate-900 px-4 py-2 text-sm font-semibold text-white disabled:opacity-50 whitespace-nowrap"
            >
              {busy ? 'Đang đối soát…' : 'Chạy đối soát'}
            </button>
          </>
        }
        onRefresh={() => void reload()}
        refreshing={loading}
      />

      <FeedbackBanner tone="success" message={message} onDismiss={() => setMessage(null)} />
      <FeedbackBanner tone="error" message={error} onDismiss={() => setError(null)} />

      <div className="space-y-3">
        {reports.length === 0 ? (
          <EmptyState title="Chưa có báo cáo đối soát." />
        ) : (
          reports.map((r) => {
            const diffs = parseDiffs(r.accountDiffs);
            return (
              <article key={r.id} className="min-w-0 overflow-hidden rounded-xl border border-slate-200 bg-white p-5 shadow-sm space-y-3">
                <div className="flex flex-wrap items-center justify-between gap-2">
                  <div className="min-w-0 flex-1">
                    <div className="font-mono text-xs text-slate-500 break-all">
                      {r.id} · Phạm vi: {r.scopeTenantId ?? 'GLOBAL'} · {r.network ?? 'local'}
                    </div>
                    <div className="mt-1 text-sm text-slate-800 break-words">{r.details}</div>
                  </div>
                  <StatusBadge tone={reportTone(r.status)}>{r.status}</StatusBadge>
                </div>
                <dl className="grid grid-cols-2 sm:grid-cols-3 lg:grid-cols-5 gap-3 text-sm">
                  <div className="min-w-0">
                    <dt className="text-xs text-slate-500">DB Issue</dt>
                    <dd className="font-semibold">{formatNumber(r.dbSettledIssuePoints)}</dd>
                  </div>
                  <div className="min-w-0">
                    <dt className="text-xs text-slate-500">DB Redeem</dt>
                    <dd className="font-semibold">{formatNumber(r.dbSettledRedeemPoints)}</dd>
                  </div>
                  <div className="min-w-0">
                    <dt className="text-xs text-slate-500">DB Expired</dt>
                    <dd className="font-semibold">{formatNumber(r.dbSettledExpiredPoints ?? 0)}</dd>
                  </div>
                  <div className="min-w-0">
                    <dt className="text-xs text-slate-500">Chain / Delta</dt>
                    <dd className={`font-semibold ${r.deltaPoints !== 0 ? 'text-red-700' : 'text-slate-800'}`}>
                      {formatNumber(r.chainBalanceValue)} / {formatNumber(r.deltaPoints)}
                    </dd>
                  </div>
                  <div className="min-w-0">
                    <dt className="text-xs text-slate-500">Accounts Khớp / Lệch</dt>
                    <dd className="font-semibold">
                      {formatNumber(r.matchedAccounts ?? 0)} / {formatNumber(r.mismatchedAccounts ?? 0)}
                    </dd>
                  </div>
                </dl>
                {diffs.length > 0 && (
                  <>
                    <div className="md:hidden border-t border-slate-100 pt-3 space-y-2">
                      {diffs.map((d, idx) => (
                        <div key={`${r.id}-diff-card-${idx}`} className="rounded-lg border border-slate-200 bg-slate-50 p-3 text-xs space-y-1.5 min-w-0">
                          <div className="flex items-start justify-between gap-2">
                            <div className="min-w-0 font-mono text-slate-800 break-all">{d.customerId ?? '-'}</div>
                            <span className="shrink-0 font-semibold text-red-700 whitespace-nowrap">{d.status ?? 'MISMATCH'}</span>
                          </div>
                          <div className="font-mono text-slate-500 break-all">Tenant: {d.tenantId ?? '-'}</div>
                          <div className="grid grid-cols-2 gap-2 pt-1 text-slate-700">
                            <div className="min-w-0">DB: {d.dbBalance ?? '-'} / seq {d.dbSeq ?? '-'}</div>
                            <div className="min-w-0">Sui: {d.chainBalance ?? '-'} / seq {d.chainSeq ?? '-'}</div>
                          </div>
                        </div>
                      ))}
                    </div>
                    <div className="hidden md:block overflow-x-auto border-t border-slate-100 pt-2">
                      <table className="w-full min-w-[540px] text-left text-xs">
                        <thead>
                          <tr className="text-slate-500">
                            <th className="py-1 pr-3">Tenant</th>
                            <th className="py-1 pr-3">Customer</th>
                            <th className="py-1 pr-3">DB Bal/Seq</th>
                            <th className="py-1 pr-3">Sui Bal/Seq</th>
                            <th className="py-1">Diff Status</th>
                          </tr>
                        </thead>
                        <tbody>
                          {diffs.map((d, idx) => (
                            <tr key={`${r.id}-diff-${idx}`} className="border-t border-slate-100">
                              <td className="py-1 pr-3 font-mono break-all">{d.tenantId ?? '-'}</td>
                              <td className="py-1 pr-3 font-mono break-all">{d.customerId ?? '-'}</td>
                              <td className="py-1 pr-3 whitespace-nowrap">{d.dbBalance ?? '-'} / seq {d.dbSeq ?? '-'}</td>
                              <td className="py-1 pr-3 whitespace-nowrap">{d.chainBalance ?? '-'} / seq {d.chainSeq ?? '-'}</td>
                              <td className="py-1 font-semibold text-red-700 whitespace-nowrap">{d.status ?? 'MISMATCH'}</td>
                            </tr>
                          ))}
                        </tbody>
                      </table>
                    </div>
                  </>
                )}
                <div className="text-xs text-slate-500">{formatDateTime(r.createdAt)}</div>
              </article>
            );
          })
        )}
      </div>
    </div>
  );
}
