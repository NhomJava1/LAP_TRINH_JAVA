'use client';

import { useCallback, useEffect, useRef, useState } from 'react';
import { API_BASE, apiFetch } from '@/lib/api';
import { formatPoints, formatUtcTimestamp } from '@/lib/formatters.mjs';
import { connectAuthenticatedSse } from '@/lib/sseClient.mjs';
import { explorerTxUrl } from '@/features/credits/history.mjs';
import { classifySettlementStatus, creditAmount, settlementLabel, transactionTypeLabel } from '@/features/credits/contracts.mjs';
import { useAuthStore } from '@/store/autoStore';

interface TransactionItem {
  transactionId: string;
  eventId: string | null;
  customerId: string;
  type: 'ISSUE' | 'REDEEM' | 'EXPIRE' | string;
  points: number;
  amountVnd: number | null;
  orderId: string | null;
  appliedTier?: string | null;
  expiresAt?: string | null;
  chainSeq: number | null;
  settlementStatus: 'PENDING' | 'SETTLED' | 'FAILED' | 'PAUSED_GAS_QUOTA' | string;
  settlementMode: string;
  txDigest: string | null;
  lastError: string | null;
  createdAt: string | null;
  settledAt: string | null;
}

interface CustomerBalanceItem {
  customerId: string;
  balance: number;
  chainSeq: number;
  createdAt: string | null;
}

interface TransactionPageResponse {
  items: TransactionItem[];
  page: number;
  size: number;
  totalElements: number;
  totalPages: number;
  hasNext: boolean;
}

export default function MerchantHistoryPage() {
  const { token, tenantId } = useAuthStore();
  return <MerchantHistoryView key={`${tenantId ?? 'anon'}:${token ? 'auth' : 'guest'}`} token={token} />;
}

function MerchantHistoryView({ token }: { token: string | null }) {
  const [customerFilter, setCustomerFilter] = useState('');
  const [appliedFilter, setAppliedFilter] = useState('');
  const [typeFilter, setTypeFilter] = useState('');
  const [page, setPage] = useState(0);
  const [totalPages, setTotalPages] = useState(1);
  const [totalElements, setTotalElements] = useState(0);
  const [hasNext, setHasNext] = useState(false);
  const [transactions, setTransactions] = useState<TransactionItem[]>([]);
  const [customers, setCustomers] = useState<CustomerBalanceItem[]>([]);
  const [sseConnected, setSseConnected] = useState(false);
  const [sseWarning, setSseWarning] = useState<string | null>(null);
  const [loading, setLoading] = useState(Boolean(token));
  const [error, setError] = useState<string | null>(null);

  const appliedFilterRef = useRef('');
  const typeFilterRef = useRef('');
  const pageRef = useRef(0);
  const requestSeqRef = useRef(0);
  const activeAbortRef = useRef<AbortController | null>(null);

  const buildPageQuery = useCallback((filter: string, type: string, targetPage: number) => {
    const params = new URLSearchParams();
    if (filter.trim()) params.set('customerId', filter.trim());
    if (type.trim()) params.set('type', type.trim());
    params.set('page', String(Math.max(0, targetPage)));
    params.set('size', '20');
    return `/api/portal/transactions/page?${params.toString()}`;
  }, []);

  const exportTransactions = async (format: 'csv' | 'json') => {
    setError(null);
    try {
      const params = new URLSearchParams({ format });
      if (appliedFilterRef.current) params.set('customerId', appliedFilterRef.current);
      if (typeFilterRef.current) params.set('type', typeFilterRef.current);
      const res = await fetch(`${API_BASE}/api/portal/transactions/export?${params.toString()}`, {
        headers: token ? { Authorization: `Bearer ${token}` } : {},
      });
      if (!res.ok) throw new Error(`HTTP ${res.status}`);
      const blob = await res.blob();
      const url = URL.createObjectURL(blob);
      const anchor = document.createElement('a');
      anchor.href = url;
      anchor.download = `transactions.${format}`;
      anchor.click();
      URL.revokeObjectURL(url);
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Xuất dữ liệu giao dịch thất bại.');
    }
  };

  const loadData = useCallback(
    async (
      filter: string,
      { silent = false, type = typeFilterRef.current, targetPage = pageRef.current }: { silent?: boolean; type?: string; targetPage?: number } = {},
    ) => {
      const seq = ++requestSeqRef.current;
      if (!silent) {
        activeAbortRef.current?.abort();
      }
      const controller = new AbortController();
      activeAbortRef.current = controller;
      if (!silent) {
        setLoading(true);
        setError(null);
      }
      try {
        const [txPage, custData] = await Promise.all([
          apiFetch<TransactionPageResponse>(buildPageQuery(filter, type, targetPage), { signal: controller.signal }),
          apiFetch<CustomerBalanceItem[]>('/api/portal/customers', { signal: controller.signal }),
        ]);
        if (seq !== requestSeqRef.current) return;
        setTransactions(txPage.items ?? []);
        setPage(txPage.page ?? targetPage);
        setTotalPages(Math.max(1, txPage.totalPages ?? 1));
        setTotalElements(txPage.totalElements ?? 0);
        setHasNext(Boolean(txPage.hasNext));
        setCustomers(custData);
        setError(null);
      } catch (err) {
        if (err instanceof Error && err.name === 'AbortError') return;
        if (seq !== requestSeqRef.current) return;
        const msg = err instanceof Error ? err.message : 'Không thể tải lịch sử giao dịch';
        if (silent) {
          setSseWarning(`Không thể đồng bộ dữ liệu mới (${msg}). Dữ liệu bên dưới có thể đã cũ.`);
        } else {
          setError(msg);
        }
      } finally {
        if (seq === requestSeqRef.current && !silent) {
          setLoading(false);
        }
      }
    },
    [buildPageQuery],
  );

  useEffect(() => {
    if (!token) return;

    const seq = ++requestSeqRef.current;
    const controller = new AbortController();
    activeAbortRef.current = controller;

    Promise.all([
      apiFetch<TransactionPageResponse>(buildPageQuery(appliedFilterRef.current, typeFilterRef.current, pageRef.current), {
        signal: controller.signal,
      }),
      apiFetch<CustomerBalanceItem[]>('/api/portal/customers', { signal: controller.signal }),
    ])
      .then(([txPage, custData]) => {
        if (seq !== requestSeqRef.current) return;
        setTransactions(txPage.items ?? []);
        setPage(txPage.page ?? 0);
        setTotalPages(Math.max(1, txPage.totalPages ?? 1));
        setTotalElements(txPage.totalElements ?? 0);
        setHasNext(Boolean(txPage.hasNext));
        setCustomers(custData);
        setError(null);
      })
      .catch((err) => {
        if (err instanceof Error && err.name === 'AbortError') return;
        if (seq !== requestSeqRef.current) return;
        setError(err instanceof Error ? err.message : 'Không thể tải lịch sử giao dịch');
      })
      .finally(() => {
        if (seq === requestSeqRef.current) setLoading(false);
      });

    const sse = connectAuthenticatedSse(
      `${API_BASE}/api/portal/events/stream`,
      token,
      (event) => {
        if (event.event !== 'settlement-update') return;
        void loadData(appliedFilterRef.current, { silent: true });
      },
      () => {
        setSseConnected(true);
        setSseWarning(null);
      },
      () => {
        setSseConnected(false);
        setSseWarning('Mất kết nối luồng cập nhật realtime; dữ liệu hiển thị có thể chưa cập nhật.');
      },
    );

    return () => {
      controller.abort();
      sse.close();
    };
  }, [token, loadData, buildPageQuery]);

  const handleFilterSubmit = (e: React.FormEvent) => {
    e.preventDefault();
    const trimmed = customerFilter.trim();
    appliedFilterRef.current = trimmed;
    typeFilterRef.current = typeFilter;
    pageRef.current = 0;
    setAppliedFilter(trimmed);
    setPage(0);
    void loadData(trimmed, { type: typeFilter, targetPage: 0 });
  };

  return (
    <div className="max-w-6xl mx-auto space-y-6">
      <div className="flex flex-wrap items-center justify-between gap-4">
        <div>
          <h1 className="text-2xl font-bold text-slate-900">Lịch sử Giao dịch &amp; Số dư Khách hàng</h1>
          <p className="text-sm text-slate-500 mt-1">
            Theo dõi sổ cái PostgreSQL bất biến và liên kết kiểm chứng Sui Testnet Explorer.
          </p>
        </div>
        <div className="flex flex-wrap items-center gap-2 sm:gap-3">
          <span
            className={`px-2.5 py-1 rounded-full text-xs font-medium ${
              sseConnected
                ? 'bg-emerald-100 text-emerald-700'
                : 'bg-slate-200 text-slate-600'
            }`}
          >
            {sseConnected ? '● Live SSE Connected' : '○ SSE Offline'}
          </span>
          <button
            type="button"
            onClick={() => loadData(appliedFilter)}
            className="px-4 py-2 rounded-lg border border-slate-300 bg-white text-sm font-medium hover:bg-slate-50"
          >
            Làm mới trạng thái
          </button>
        </div>
      </div>

      {error && (
        <div className="p-4 rounded-lg bg-red-50 border border-red-200 text-red-700 text-sm">
          {error}
        </div>
      )}
      {sseWarning && (
        <div role="status" className="p-4 rounded-lg bg-amber-50 border border-amber-200 text-amber-900 text-sm">
          {sseWarning}
        </div>
      )}

      {/* Customer Balances */}
      <div className="bg-white border border-slate-200 rounded-xl overflow-hidden shadow-sm">
        <div className="px-5 py-3 border-b border-slate-200 bg-slate-50 font-semibold text-sm text-slate-700">
          Số dư theo Khách hàng
        </div>
        <div className="portal-table-scroll">
          <table className="w-full min-w-0 text-left text-sm">
            <thead className="border-b border-slate-200 text-slate-500">
              <tr>
                <th className="p-3 sm:p-4 font-semibold">Customer ID</th>
                <th className="p-3 sm:p-4 font-semibold">Số dư khả dụng</th>
                <th className="p-3 sm:p-4 font-semibold">Chain Seq</th>
              </tr>
            </thead>
            <tbody>
              {customers.length === 0 ? (
                <tr>
                  <td colSpan={3} className="p-4 text-center text-slate-400">
                    Chưa có khách hàng phát sinh giao dịch.
                  </td>
                </tr>
              ) : (
                customers.map((c) => (
                  <tr key={c.customerId} className="border-b border-slate-100">
                    <td className="p-3 sm:p-4 font-mono font-medium text-blue-700 break-all min-w-0">{c.customerId}</td>
                    <td className="p-3 sm:p-4 font-bold text-slate-900 whitespace-nowrap">{formatPoints(c.balance)}</td>
                    <td className="p-3 sm:p-4 font-mono text-slate-600 whitespace-nowrap">{c.chainSeq}</td>
                  </tr>
                ))
              )}
            </tbody>
          </table>
        </div>
      </div>

      {/* Filter */}
      <form onSubmit={handleFilterSubmit} className="flex flex-wrap items-center justify-between gap-2">
        <div className="flex flex-wrap items-center gap-2 min-w-0 w-full sm:w-auto">
          <input
            type="text"
            value={customerFilter}
            onChange={(e) => setCustomerFilter(e.target.value)}
            placeholder="Lọc theo Customer ID (ví dụ: C1)..."
            className="w-full sm:w-64 min-w-0 max-w-full px-3 py-2 border border-slate-300 rounded-lg bg-white text-sm"
          />
          <select
            value={typeFilter}
            onChange={(e) => setTypeFilter(e.target.value)}
            className="w-full sm:w-auto min-w-0 max-w-full px-3 py-2 border border-slate-300 rounded-lg bg-white text-sm"
          >
            <option value="">Tất cả loại GD</option>
            <option value="ISSUE">ISSUE</option>
            <option value="REDEEM">REDEEM</option>
            <option value="EXPIRE">EXPIRE</option>
          </select>
          <button
            type="submit"
            className="px-4 py-2 rounded-lg bg-slate-900 text-white text-sm font-medium hover:bg-slate-800"
          >
            Lọc
          </button>
          {(customerFilter || typeFilter) && (
            <button
              type="button"
              onClick={() => {
                setCustomerFilter('');
                setTypeFilter('');
                appliedFilterRef.current = '';
                typeFilterRef.current = '';
                pageRef.current = 0;
                setAppliedFilter('');
                setPage(0);
                void loadData('', { type: '', targetPage: 0 });
              }}
              className="px-3 py-2 rounded-lg border border-slate-300 bg-white text-sm"
            >
              Xóa lọc
            </button>
          )}
        </div>
        <div className="flex flex-wrap items-center gap-2">
          <button
            type="button"
            onClick={() => void exportTransactions('csv')}
            className="px-3 py-2 rounded-lg border border-slate-300 bg-white text-xs font-medium hover:bg-slate-50"
          >
            Xuất CSV
          </button>
          <button
            type="button"
            onClick={() => void exportTransactions('json')}
            className="px-3 py-2 rounded-lg border border-slate-300 bg-white text-xs font-medium hover:bg-slate-50"
          >
            Xuất JSON
          </button>
        </div>
      </form>

      {/* Transactions */}
      <div className="bg-white border border-slate-200 rounded-xl overflow-hidden shadow-sm">
        {/* Mobile card view */}
        <div className="md:hidden divide-y divide-slate-100">
          {loading ? (
            <div className="p-6 text-center text-sm text-slate-500">Đang tải lịch sử...</div>
          ) : transactions.length === 0 ? (
            <div className="p-6 text-center text-sm text-slate-500">Chưa có giao dịch nào.</div>
          ) : (
            transactions.map((tx) => {
              const typeClass = tx.type === 'ISSUE'
                ? 'bg-emerald-100 text-emerald-700'
                : tx.type === 'EXPIRE'
                  ? 'bg-amber-100 text-amber-800'
                  : tx.type === 'REDEEM'
                    ? 'bg-purple-100 text-purple-700'
                    : 'bg-slate-100 text-slate-700';
              const statusKind = classifySettlementStatus(tx.settlementStatus);
              const statusClass = statusKind === 'success'
                ? 'bg-emerald-100 text-emerald-700'
                : statusKind === 'pending'
                  ? 'bg-amber-100 text-amber-800'
                  : statusKind === 'warning'
                    ? 'bg-orange-100 text-orange-800'
                    : statusKind === 'danger'
                      ? 'bg-red-100 text-red-700'
                      : 'bg-slate-100 text-slate-700';
              const digestUrl = explorerTxUrl(tx.txDigest);
              return (
                <article key={tx.transactionId} className="p-4 space-y-3 text-xs">
                  <div className="flex flex-wrap items-start justify-between gap-2">
                    <div className="min-w-0">
                      <div className="font-mono font-semibold text-slate-900 break-all">{tx.customerId}</div>
                      <div className="text-slate-500 mt-0.5">{formatUtcTimestamp(tx.createdAt)}</div>
                    </div>
                    <div className="flex flex-wrap items-center gap-1.5 shrink-0">
                      <span className={`px-2 py-0.5 rounded font-semibold ${typeClass}`}>
                        {transactionTypeLabel(tx.type)}
                      </span>
                      <span className="font-bold text-slate-900">{creditAmount(tx.type, tx.points)}</span>
                    </div>
                  </div>
                  <div className="flex flex-wrap items-center gap-2">
                    <span
                      title={tx.lastError ?? undefined}
                      className={`px-2 py-0.5 rounded font-semibold ${statusClass}`}
                    >
                      {settlementLabel(tx.settlementStatus)}
                    </span>
                    <span className="px-2 py-0.5 rounded font-medium bg-slate-100 text-slate-700">
                      {tx.settlementMode}
                    </span>
                    {tx.appliedTier && (
                      <span className="px-2 py-0.5 rounded bg-slate-100 text-slate-600">
                        Hạng: {tx.appliedTier}
                      </span>
                    )}
                  </div>
                  {tx.lastError && (
                    <div className="text-[11px] text-red-700 font-medium break-words">
                      ⚠ {tx.lastError}
                    </div>
                  )}
                  <dl className="grid grid-cols-2 gap-2">
                    <div className="min-w-0">
                      <dt className="text-slate-500">Order ID</dt>
                      <dd className="font-mono text-slate-700 break-all mt-0.5">{tx.orderId || '-'}</dd>
                    </div>
                    <div className="min-w-0">
                      <dt className="text-slate-500">Chain Seq</dt>
                      <dd className="font-mono text-slate-700 mt-0.5">{tx.chainSeq ?? '-'}</dd>
                    </div>
                    {tx.type === 'EXPIRE' && (
                      <div className="col-span-2 min-w-0">
                        <dt className="text-slate-500">Hết hạn</dt>
                        <dd className="text-slate-700 mt-0.5">{formatUtcTimestamp(tx.expiresAt)}</dd>
                      </div>
                    )}
                    <div className="col-span-2 min-w-0">
                      <dt className="text-slate-500">Sui Tx Digest</dt>
                      <dd className="font-mono mt-0.5 break-all">
                        {digestUrl ? (
                          <a
                            href={digestUrl}
                            target="_blank"
                            rel="noopener noreferrer"
                            className="text-blue-600 hover:underline"
                          >
                            {tx.txDigest}
                          </a>
                        ) : (
                          <span className="text-slate-400">-</span>
                        )}
                      </dd>
                    </div>
                  </dl>
                </article>
              );
            })
          )}
        </div>

        {/* Desktop & Tablet table view */}
        <div className="hidden md:block portal-table-scroll">
          <table className="w-full min-w-[960px] text-left text-sm">
            <thead className="bg-slate-50 border-b border-slate-200 text-slate-600">
              <tr>
                <th className="p-4 font-semibold">Khách hàng</th>
                <th className="p-4 font-semibold">Loại</th>
                <th className="p-4 font-semibold">Điểm</th>
                <th className="p-4 font-semibold">Hạng</th>
                <th className="p-4 font-semibold">Order ID</th>
                <th className="p-4 font-semibold">Seq</th>
                <th className="p-4 font-semibold">Mode</th>
                <th className="p-4 font-semibold">Settlement</th>
                <th className="p-4 font-semibold">Hết hạn</th>
                <th className="p-4 font-semibold">Sui Tx Digest</th>
                <th className="p-4 font-semibold">Thời gian</th>
              </tr>
            </thead>
            <tbody>
              {loading ? (
                <tr>
                  <td colSpan={11} className="p-6 text-center text-slate-500">
                    Đang tải lịch sử...
                  </td>
                </tr>
              ) : transactions.length === 0 ? (
                <tr>
                  <td colSpan={11} className="p-6 text-center text-slate-500">
                    Chưa có giao dịch nào.
                  </td>
                </tr>
              ) : (
                transactions.map((tx) => {
                  const typeClass = tx.type === 'ISSUE'
                    ? 'bg-emerald-100 text-emerald-700'
                    : tx.type === 'EXPIRE'
                      ? 'bg-amber-100 text-amber-800'
                      : tx.type === 'REDEEM'
                        ? 'bg-purple-100 text-purple-700'
                        : 'bg-slate-100 text-slate-700';
                  const statusKind = classifySettlementStatus(tx.settlementStatus);
                  const statusClass = statusKind === 'success'
                    ? 'bg-emerald-100 text-emerald-700'
                    : statusKind === 'pending'
                      ? 'bg-amber-100 text-amber-800'
                      : statusKind === 'warning'
                        ? 'bg-orange-100 text-orange-800'
                        : statusKind === 'danger'
                          ? 'bg-red-100 text-red-700'
                          : 'bg-slate-100 text-slate-700';
                  const digestUrl = explorerTxUrl(tx.txDigest);
                  return (
                    <tr key={tx.transactionId} className="border-b border-slate-100 hover:bg-slate-50">
                      <td className="p-4 font-mono font-medium text-slate-900 break-all">{tx.customerId}</td>
                      <td className="p-4">
                        <span className={`px-2 py-0.5 rounded text-xs font-semibold whitespace-nowrap ${typeClass}`}>
                          {transactionTypeLabel(tx.type)}
                        </span>
                      </td>
                      <td className="p-4 font-semibold whitespace-nowrap">{creditAmount(tx.type, tx.points)}</td>
                      <td className="p-4 text-xs text-slate-600">{tx.appliedTier ?? '-'}</td>
                      <td className="p-4 font-mono text-xs text-slate-600 break-all">{tx.orderId || '-'}</td>
                      <td className="p-4 font-mono text-xs text-slate-600">{tx.chainSeq ?? '-'}</td>
                      <td className="p-4">
                        <span className="px-2 py-0.5 rounded text-xs font-medium bg-slate-100 text-slate-700 whitespace-nowrap">
                          {tx.settlementMode}
                        </span>
                      </td>
                      <td className="p-4">
                        <span
                          title={tx.lastError ?? undefined}
                          className={`px-2 py-0.5 rounded text-xs font-semibold whitespace-nowrap ${statusClass}`}
                        >
                          {settlementLabel(tx.settlementStatus)}
                        </span>
                        {tx.lastError && <span className="ml-2 text-[10px] text-red-700 font-medium">⚠ {tx.lastError.slice(0, 50)}</span>}
                      </td>
                      <td className="p-4 text-xs text-slate-500">
                        {tx.type === 'EXPIRE' ? formatUtcTimestamp(tx.expiresAt) : '-'}
                      </td>
                      <td className="p-4 font-mono text-xs whitespace-nowrap">
                        {digestUrl ? (
                          <a
                            href={digestUrl}
                            target="_blank"
                            rel="noopener noreferrer"
                            className="text-blue-600 hover:underline"
                          >
                            {tx.txDigest!.slice(0, 14)}...
                          </a>
                        ) : (
                          <span className="text-slate-400">-</span>
                        )}
                      </td>
                      <td className="p-4 text-xs text-slate-500">{formatUtcTimestamp(tx.createdAt)}</td>
                    </tr>
                  );
                })
              )}
            </tbody>
          </table>
        </div>
      </div>

      <div className="flex flex-wrap items-center justify-between gap-3 text-xs text-slate-600">
        <div>
          Trang <strong>{page + 1}</strong> / {totalPages} · Tổng {totalElements} giao dịch
        </div>
        <div className="flex gap-2">
          <button
            type="button"
            disabled={page <= 0 || loading}
            onClick={() => {
              const prev = Math.max(0, page - 1);
              pageRef.current = prev;
              setPage(prev);
              void loadData(appliedFilterRef.current, { type: typeFilterRef.current, targetPage: prev });
            }}
            className="px-3 py-1.5 rounded border border-slate-300 bg-white disabled:opacity-50"
          >
            Trang trước
          </button>
          <button
            type="button"
            disabled={!hasNext || loading}
            onClick={() => {
              const next = page + 1;
              pageRef.current = next;
              setPage(next);
              void loadData(appliedFilterRef.current, { type: typeFilterRef.current, targetPage: next });
            }}
            className="px-3 py-1.5 rounded border border-slate-300 bg-white disabled:opacity-50"
          >
            Trang sau
          </button>
        </div>
      </div>
    </div>
  );
}
