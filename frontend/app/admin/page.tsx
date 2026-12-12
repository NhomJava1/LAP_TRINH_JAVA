'use client';

import { useRef, useState } from 'react';
import { EmptyState } from '@/components/EmptyState';
import { FeedbackBanner } from '@/components/FeedbackBanner';
import { PageHeader } from '@/components/PageHeader';
import { StatusBadge, type StatusTone } from '@/components/StatusBadge';
import { explorerTxUrl } from '@/features/credits/history.mjs';
import { useAsyncResource } from '@/hooks/useAsyncResource';
import { apiFetch } from '@/lib/api';
import { formatNumber } from '@/lib/formatters';

interface AdminDashboard {
  totalTenants: number;
  pendingTenants: number;
  approvedTenants: number;
  rejectedTenants: number;
  suspendedTenants: number;
  totalTransactions: number;
  pendingSettlements: number;
  settledSettlements: number;
  failedSettlements: number;
  pausedGasSettlements?: number;
  settlementMode: string;
}

interface MetricsSummary {
  creditsIssuedCount: number;
  creditsRedeemedCount: number;
  hmacRejectedCount: number;
  settlementSettledCount: number;
  settlementFailedCount: number;
  anomaliesDetectedCount: number;
}

interface ReconciliationReport {
  id: string;
  dbSettledIssuePoints: number;
  dbSettledRedeemPoints: number;
  dbSettledExpiredPoints?: number | null;
  chainBalanceValue: number;
  deltaPoints: number;
  status: string;
  details: string;
  createdAt: string | null;
}

interface LedgerAnchor {
  id: string;
  entryCount: number;
  batchSha256Hash: string;
  suiTxDigest: string;
  walrusBlobId: string | null;
  status: string;
  createdAt: string | null;
}

interface SettlementItem {
  id: string;
  tenantId: string | null;
  customerId: string | null;
  transactionId: string;
  eventType: string;
  status: 'PENDING' | 'SETTLED' | 'FAILED' | 'PAUSED_GAS_QUOTA';
  settlementMode: string;
  chainSeq: number | null;
  gasUsedMist?: number | null;
  txDigest: string | null;
  retryCount: number;
  lastError: string | null;
  createdAt: string | null;
  settledAt: string | null;
}

interface AdminDashboardPayload {
  dashboard: AdminDashboard | null;
  metrics: MetricsSummary | null;
  reconcileReports: ReconciliationReport[];
  anchors: LedgerAnchor[];
  settlements: SettlementItem[];
}

function settlementTone(status: SettlementItem['status']): StatusTone {
  if (status === 'SETTLED') return 'success';
  if (status === 'PENDING' || status === 'PAUSED_GAS_QUOTA') return 'warning';
  return 'danger';
}

function reconcileTone(status: string): StatusTone {
  if (status === 'MATCHED') return 'success';
  if (status === 'MISMATCH_ALERT') return 'danger';
  return 'neutral';
}

export default function AdminDashboardPage() {
  const [filterStatus, setFilterStatus] = useState<string>('');
  const filterStatusRef = useRef<string>('');
  const [busyAction, setBusyAction] = useState<string | null>(null);
  const [retryingId, setRetryingId] = useState<string | null>(null);

  const { data, loading, error, setError, reload } = useAsyncResource<AdminDashboardPayload>(
    async () => {
      const currentStatus = filterStatusRef.current;
      const qs = currentStatus ? `?status=${encodeURIComponent(currentStatus)}` : '';
      const [dashboard, metrics, reconcileReports, anchors, settlements] = await Promise.all([
        apiFetch<AdminDashboard>('/api/admin/dashboard'),
        apiFetch<MetricsSummary>('/api/admin/metrics-summary'),
        apiFetch<ReconciliationReport[]>('/api/admin/reconcile/reports'),
        apiFetch<LedgerAnchor[]>('/api/admin/anchors'),
        apiFetch<SettlementItem[]>(`/api/admin/settlements${qs}`),
      ]);
      return { dashboard, metrics, reconcileReports, anchors, settlements };
    },
    {
      initialData: {
        dashboard: null,
        metrics: null,
        reconcileReports: [],
        anchors: [],
        settlements: [],
      },
      fallbackError: 'Không thể tải dữ liệu Admin',
    },
  );

  const { dashboard, metrics, reconcileReports, anchors, settlements } = data;

  const handleRetry = async (eventId: string) => {
    setRetryingId(eventId);
    setError(null);
    try {
      await apiFetch(`/api/admin/settlements/${eventId}/retry`, { method: 'POST' });
      await reload();
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Retry thất bại');
    } finally {
      setRetryingId(null);
    }
  };

  const handleRunReconcile = async () => {
    setBusyAction('reconcile');
    setError(null);
    try {
      await apiFetch('/api/admin/reconcile', { method: 'POST' });
      await reload();
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Đối soát thất bại');
    } finally {
      setBusyAction(null);
    }
  };

  const handleCreateAnchor = async () => {
    setBusyAction('anchor');
    setError(null);
    try {
      await apiFetch('/api/admin/anchors', { method: 'POST' });
      await reload();
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Neo hash lên Sui thất bại');
    } finally {
      setBusyAction(null);
    }
  };

  const canRetry = (status: SettlementItem['status']) =>
    status === 'FAILED' || status === 'PAUSED_GAS_QUOTA';

  if (loading && !dashboard) return <div className="text-slate-500">Đang tải Admin Dashboard...</div>;

  return (
    <div className="admin-dashboard max-w-6xl mx-auto space-y-6">
      <PageHeader
        title="Admin Dashboard & Sui Settlement"
        badge={
          dashboard ? (
            <StatusBadge tone="neutral" className="px-3 py-1 bg-slate-200 text-slate-800">
              Mode: {dashboard.settlementMode}
            </StatusBadge>
          ) : undefined
        }
        onRefresh={() => void reload()}
        refreshing={loading}
      />

      <FeedbackBanner tone="error" message={error} onDismiss={() => setError(null)} />

      {dashboard && (
        <div className="grid grid-cols-1 sm:grid-cols-2 lg:grid-cols-4 gap-4">
          <div className="min-w-0 bg-white p-5 rounded-xl border border-slate-200 shadow-sm">
            <div className="text-xs font-medium text-slate-500 uppercase">Tổng số Tenant</div>
            <div className="text-3xl font-bold text-slate-900 mt-2">{formatNumber(dashboard.totalTenants)}</div>
            <div className="text-xs text-amber-700 mt-1 break-words">
              {formatNumber(dashboard.pendingTenants)} chờ duyệt • {formatNumber(dashboard.approvedTenants)} đã duyệt
            </div>
          </div>
          <div className="min-w-0 bg-white p-5 rounded-xl border border-slate-200 shadow-sm">
            <div className="text-xs font-medium text-slate-500 uppercase">Tổng giao dịch Ledger</div>
            <div className="text-3xl font-bold text-blue-600 mt-2">{formatNumber(dashboard.totalTransactions)}</div>
          </div>
          <div className="min-w-0 bg-white p-5 rounded-xl border border-slate-200 shadow-sm">
            <div className="text-xs font-medium text-slate-500 uppercase">Đã Settle (Sui)</div>
            <div className="text-3xl font-bold text-emerald-600 mt-2">{formatNumber(dashboard.settledSettlements)}</div>
            <div className="text-xs text-slate-500 mt-1 break-words">
              Đang chờ (PENDING): {formatNumber(dashboard.pendingSettlements)}
            </div>
          </div>
          <div className="min-w-0 bg-white p-5 rounded-xl border border-slate-200 shadow-sm">
            <div className="text-xs font-medium text-slate-500 uppercase">FAILED / PAUSED GAS</div>
            <div className="text-3xl font-bold text-red-600 mt-2">
              {formatNumber(dashboard.failedSettlements)} / {formatNumber(dashboard.pausedGasSettlements ?? 0)}
            </div>
            <div className="text-xs text-slate-500 mt-1 break-words">Hỗ trợ Retry thủ công (FR-33)</div>
          </div>
        </div>
      )}

      {metrics && (
        <div className="bg-white border border-slate-200 rounded-xl p-5 shadow-sm">
          <h2 className="text-sm font-semibold text-slate-800 mb-3">Micrometer Metrics Summary (NFR-06)</h2>
          <div className="grid grid-cols-2 sm:grid-cols-3 lg:grid-cols-4 xl:grid-cols-6 gap-3 text-center">
            <div className="min-w-0 p-2.5 bg-slate-50 rounded-lg">
              <div className="text-xs text-slate-500">Issue OK</div>
              <div className="text-lg font-bold text-slate-900">{formatNumber(metrics.creditsIssuedCount)}</div>
            </div>
            <div className="min-w-0 p-2.5 bg-slate-50 rounded-lg">
              <div className="text-xs text-slate-500">Redeem OK</div>
              <div className="text-lg font-bold text-slate-900">{formatNumber(metrics.creditsRedeemedCount)}</div>
            </div>
            <div className="min-w-0 p-2.5 bg-slate-50 rounded-lg">
              <div className="text-xs text-slate-500">HMAC Rejected</div>
              <div className="text-lg font-bold text-amber-700">{formatNumber(metrics.hmacRejectedCount)}</div>
            </div>
            <div className="min-w-0 p-2.5 bg-slate-50 rounded-lg">
              <div className="text-xs text-slate-500">Settled</div>
              <div className="text-lg font-bold text-emerald-700">{formatNumber(metrics.settlementSettledCount)}</div>
            </div>
            <div className="min-w-0 p-2.5 bg-slate-50 rounded-lg">
              <div className="text-xs text-slate-500">Settled Fail</div>
              <div className="text-lg font-bold text-red-700">{formatNumber(metrics.settlementFailedCount)}</div>
            </div>
            <div className="min-w-0 p-2.5 bg-slate-50 rounded-lg">
              <div className="text-xs text-slate-500">Anomalies</div>
              <div className="text-lg font-bold text-purple-700">{formatNumber(metrics.anomaliesDetectedCount)}</div>
            </div>
          </div>
        </div>
      )}

      {/* Reconciliation (FR-29) & Ledger Anchor (FR-30) */}
      <div className="grid grid-cols-1 lg:grid-cols-2 gap-6">
        <div className="min-w-0 bg-white border border-slate-200 rounded-xl overflow-hidden shadow-sm">
          <div className="px-5 py-3 border-b border-slate-200 bg-slate-50 flex flex-wrap items-center justify-between gap-2">
            <span className="font-semibold text-sm text-slate-700">Đối soát On-Chain vs DB</span>
            <button
              onClick={handleRunReconcile}
              disabled={busyAction !== null}
              className="px-3 py-1 rounded bg-slate-900 text-white text-xs font-medium hover:bg-slate-800 disabled:opacity-50"
            >
              {busyAction === 'reconcile' ? 'Đang đối soát...' : 'Chạy Đối soát'}
            </button>
          </div>
          <div className="divide-y divide-slate-100 text-xs">
            {reconcileReports.length === 0 ? (
              <div className="p-4">
                <EmptyState title="Chưa có báo cáo đối soát nào." />
              </div>
            ) : (
              reconcileReports.slice(0, 5).map((r) => (
                <div key={r.id} className="p-4 space-y-1 min-w-0">
                  <div className="flex flex-wrap items-center justify-between gap-2">
                    <span className="font-mono text-slate-600 break-all">{r.id}</span>
                    <StatusBadge tone={reconcileTone(r.status)}>{r.status}</StatusBadge>
                  </div>
                  <div className="text-slate-700 break-words">{r.details}</div>
                  <div className="text-slate-500 break-words">
                    DB Issue: {formatNumber(r.dbSettledIssuePoints)} • Chain: {formatNumber(r.chainBalanceValue)} • Delta: {formatNumber(r.deltaPoints)}
                  </div>
                </div>
              ))
            )}
          </div>
        </div>

        <div className="min-w-0 bg-white border border-slate-200 rounded-xl overflow-hidden shadow-sm">
          <div className="px-5 py-3 border-b border-slate-200 bg-slate-50 flex flex-wrap items-center justify-between gap-2">
            <span className="font-semibold text-sm text-slate-700">Neo Hash Ledger lên Sui (FR-30)</span>
            <button
              onClick={handleCreateAnchor}
              disabled={busyAction !== null}
              className="px-3 py-1 rounded bg-blue-600 text-white text-xs font-medium hover:bg-blue-700 disabled:opacity-50"
            >
              {busyAction === 'anchor' ? 'Đang neo...' : 'Neo Hash ngay'}
            </button>
          </div>
          <div className="divide-y divide-slate-100 text-xs">
            {anchors.length === 0 ? (
              <div className="p-4">
                <EmptyState title="Chưa có bản ghi neo hash nào." />
              </div>
            ) : (
              anchors.slice(0, 5).map((a) => (
                <div key={a.id} className="p-4 space-y-1 min-w-0">
                  <div className="flex flex-wrap items-center justify-between gap-2">
                    <span className="font-mono text-slate-700 break-all">
                      {a.id} ({formatNumber(a.entryCount)} entries)
                    </span>
                    <StatusBadge tone="info">{a.status}</StatusBadge>
                  </div>
                  <div className="font-mono text-slate-600 truncate">SHA-256: {a.batchSha256Hash}</div>
                  <div className="font-mono break-all">
                    Sui Tx:{' '}
                    {a.suiTxDigest.startsWith('mock_') || a.suiTxDigest.startsWith('anchor_') ? (
                      <span>{a.suiTxDigest} (chưa xác minh on-chain)</span>
                    ) : (
                      explorerTxUrl(a.suiTxDigest) ? (
                        <a
                          href={explorerTxUrl(a.suiTxDigest)!}
                          target="_blank"
                          rel="noopener noreferrer"
                          className="text-blue-600 hover:underline break-all"
                        >
                          {a.suiTxDigest}
                        </a>
                      ) : (
                        <span>{a.suiTxDigest} (chưa xác minh on-chain)</span>
                      )
                    )}
                  </div>
                </div>
              ))
            )}
          </div>
        </div>
      </div>

      <div className="admin-settlements-panel bg-white border border-slate-200 rounded-xl overflow-hidden shadow-sm">
        <div className="admin-settlement-toolbar px-5 py-3 border-b border-slate-200 bg-slate-50 flex flex-wrap items-center justify-between gap-2">
          <span className="font-semibold text-sm text-slate-700">Danh sách Outbox Settlements</span>
          <div className="admin-settlement-filters">
            {['', 'PENDING', 'SETTLED', 'FAILED', 'PAUSED_GAS_QUOTA'].map((st) => (
              <button
                key={st || 'ALL'}
                aria-pressed={filterStatus === st}
                onClick={() => {
                  filterStatusRef.current = st;
                  setFilterStatus(st);
                  void reload();
                }}
                className={`admin-settlement-filter px-3 py-1 rounded-md font-medium ${filterStatus === st
                  ? 'bg-slate-900 text-white'
                  : 'bg-white border border-slate-300 text-slate-700'
                  }`}
              >
                {st || 'Tất cả'}
              </button>
            ))}
          </div>
        </div>

        {settlements.length === 0 ? (
          <div className="p-4">
            <EmptyState title="Chưa có sự kiện settlement nào." className="admin-settlement-empty" />
          </div>
        ) : (
          <>
            <div className="admin-settlement-cards">
              {settlements.map((s) => (
                <article key={s.id} className="admin-settlement-card">
                  <div className="admin-settlement-card-heading">
                    <div className="admin-settlement-event">
                      <span>Event ID</span>
                      <strong>{s.id}</strong>
                    </div>
                    <StatusBadge tone={settlementTone(s.status)}>{s.status}</StatusBadge>
                  </div>
                  <dl className="admin-settlement-fields">
                    <div>
                      <dt>Loại</dt>
                      <dd>{s.eventType}</dd>
                    </div>
                    <div>
                      <dt>Khách hàng</dt>
                      <dd>{s.customerId || '-'}</dd>
                    </div>
                    <div>
                      <dt>Sequence</dt>
                      <dd>{s.chainSeq ?? '-'}</dd>
                    </div>
                    <div>
                      <dt>Gas (MIST)</dt>
                      <dd>{s.gasUsedMist != null ? formatNumber(s.gasUsedMist) : '-'}</dd>
                    </div>
                    <div className="admin-settlement-digest">
                      <dt>Sui Digest / Lỗi</dt>
                      <dd>
                        {s.txDigest ? (
                          <a
                            href={`https://suiscan.xyz/testnet/tx/${s.txDigest}`}
                            target="_blank"
                            rel="noopener noreferrer"
                            className="text-blue-600 hover:underline"
                          >
                            {s.txDigest}
                          </a>
                        ) : s.lastError ? (
                          <span className="text-red-600">{s.lastError}</span>
                        ) : (
                          <span className="text-slate-400">-</span>
                        )}
                      </dd>
                    </div>
                  </dl>
                  {canRetry(s.status) && (
                    <button
                      onClick={() => handleRetry(s.id)}
                      disabled={retryingId === s.id}
                      className="admin-settlement-retry"
                    >
                      {retryingId === s.id ? 'Đang retry...' : 'Retry'}
                    </button>
                  )}
                </article>
              ))}
            </div>

            <div
              className="admin-settlement-table-scroll"
              role="region"
              aria-label="Settlement events"
              tabIndex={0}
            >
              <table className="admin-settlement-table w-full text-left text-sm">
                <thead className="border-b border-slate-200 text-slate-600">
                  <tr>
                    <th className="p-4 font-semibold">Event ID</th>
                    <th className="p-4 font-semibold">Loại</th>
                    <th className="p-4 font-semibold">Khách hàng</th>
                    <th className="p-4 font-semibold">Seq</th>
                    <th className="p-4 font-semibold">Gas (MIST)</th>
                    <th className="p-4 font-semibold">Trạng thái</th>
                    <th className="p-4 font-semibold">Sui Digest / Lỗi</th>
                    <th className="admin-settlement-actions-header p-4 font-semibold text-right">Thao tác</th>
                  </tr>
                </thead>
                <tbody>
                  {settlements.map((s) => (
                    <tr key={s.id} className="admin-settlement-table-row border-b border-slate-100 hover:bg-slate-50">
                      <td className="p-4 font-mono text-xs text-slate-700">{s.id}</td>
                      <td className="p-4 font-medium">{s.eventType}</td>
                      <td className="p-4 font-mono text-xs">{s.customerId || '-'}</td>
                      <td className="p-4 font-mono text-xs">{s.chainSeq ?? '-'}</td>
                      <td className="p-4 font-mono text-xs">{s.gasUsedMist != null ? formatNumber(s.gasUsedMist) : '-'}</td>
                      <td className="p-4">
                        <StatusBadge tone={settlementTone(s.status)}>{s.status}</StatusBadge>
                      </td>
                      <td className="p-4 text-xs font-mono max-w-xs truncate">
                        {s.txDigest ? (
                          <a
                            href={`https://suiscan.xyz/testnet/tx/${s.txDigest}`}
                            target="_blank"
                            rel="noopener noreferrer"
                            className="text-blue-600 hover:underline"
                          >
                            {s.txDigest.slice(0, 16)}...
                          </a>
                        ) : s.lastError ? (
                          <span className="text-red-600" title={s.lastError}>
                            {s.lastError}
                          </span>
                        ) : (
                          <span className="text-slate-400">-</span>
                        )}
                      </td>
                      <td className="admin-settlement-actions-cell p-4 text-right">
                        {canRetry(s.status) && (
                          <button
                            onClick={() => handleRetry(s.id)}
                            disabled={retryingId === s.id}
                            className="px-3 py-1 rounded bg-blue-600 text-white text-xs font-medium hover:bg-blue-700 disabled:opacity-60"
                          >
                            {retryingId === s.id ? 'Đang retry...' : 'Retry'}
                          </button>
                        )}
                      </td>
                    </tr>
                  ))}
                </tbody>
              </table>
            </div>
          </>
        )}
      </div>
    </div>
  );
}
