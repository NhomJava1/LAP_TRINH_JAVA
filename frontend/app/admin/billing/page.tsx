'use client';

import { useEffect, useState } from 'react';
import { apiFetch } from '@/lib/api';
import { formatMinorCurrency, normalizeAdminBillingOverview } from '@/features/admin/contracts.mjs';

interface TenantBillingRow {
  tenantId: string;
  tenantName: string;
  tenantStatus: string;
  plan: string;
  subscriptionStatus: string;
  latestInvoiceId: string | null;
  currentPeriodEnd: string | null;
  collectedMinor?: number;
  collectedAmountMinor?: number;
  currency: string;
}

export default function AdminBillingPage() {
  const [overview, setOverview] = useState<ReturnType<typeof normalizeAdminBillingOverview> | null>(null);
  const [rows, setRows] = useState<TenantBillingRow[]>([]);
  const [search, setSearch] = useState('');
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<string | null>(null);

  const loadBilling = async () => {
    setLoading(true);
    setError(null);
    try {
      const [ov, tenants] = await Promise.all([
        apiFetch<Record<string, unknown>>('/api/admin/billing/overview'),
        apiFetch<TenantBillingRow[]>('/api/admin/billing/tenants'),
      ]);
      setOverview(normalizeAdminBillingOverview(ov));
      setRows(tenants);
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Không thể tải dữ liệu đối soát cước phí.');
    } finally {
      setLoading(false);
    }
  };

  useEffect(() => {
    let active = true;
    Promise.all([
      apiFetch<Record<string, unknown>>('/api/admin/billing/overview'),
      apiFetch<TenantBillingRow[]>('/api/admin/billing/tenants'),
    ])
      .then(([ov, tenants]) => {
        if (!active) return;
        setOverview(normalizeAdminBillingOverview(ov));
        setRows(tenants);
      })
      .catch((err) => {
        if (active) setError(err instanceof Error ? err.message : 'Không thể tải dữ liệu billing.');
      })
      .finally(() => {
        if (active) setLoading(false);
      });
    return () => {
      active = false;
    };
  }, []);

  const filtered = rows.filter((r) => {
    const q = search.trim().toLowerCase();
    if (!q) return true;
    return (
      r.tenantName.toLowerCase().includes(q) ||
      r.tenantId.toLowerCase().includes(q) ||
      r.plan.toLowerCase().includes(q)
    );
  });

  return (
    <div className="max-w-6xl mx-auto space-y-6">
      <div className="flex flex-wrap items-center justify-between gap-3">
        <div>
          <h1 className="text-2xl font-bold text-slate-900">Quản trị Gói cước & Doanh thu Stripe</h1>
          <p className="text-sm text-slate-500 mt-1">
            Tổng hợp doanh thu thực thu từ Stripe webhooks, hóa đơn và trạng thái gói dịch vụ từng Merchant.
          </p>
        </div>
        <button
          onClick={loadBilling}
          disabled={loading}
          className="px-3 py-1.5 rounded-lg border border-slate-300 bg-white text-sm hover:bg-slate-50"
        >
          Làm mới
        </button>
      </div>

      {error && <div className="p-4 rounded-lg bg-red-50 border border-red-200 text-red-700 text-sm">{error}</div>}

      {loading || !overview ? (
        <div className="text-sm text-slate-500">Đang tải dữ liệu thanh toán...</div>
      ) : (
        <>
          <div className="grid grid-cols-1 sm:grid-cols-2 xl:grid-cols-4 gap-4">
            <div className="min-w-0 bg-white border border-slate-200 rounded-md p-4 break-words">
              <div className="text-xs text-slate-500 uppercase">Stripe Checkout</div>
              <div className="text-lg font-bold text-slate-900 mt-1">
                {overview.provider === 'STRIPE' ? 'Đã cấu hình' : 'Chưa cấu hình khóa'}
              </div>
            </div>
            <div className="min-w-0 bg-white border border-slate-200 rounded-md p-4 break-words">
              <div className="text-xs text-slate-500 uppercase">Doanh thu đã thu</div>
              <div className="text-lg font-bold text-emerald-700 mt-1">
                {Object.keys(overview.collectedRevenueByCurrencyMinor).length === 0
                  ? '0.00 USD'
                  : Object.entries(overview.collectedRevenueByCurrencyMinor)
                      .map(([cur, val]) => formatMinorCurrency(val, cur))
                      .join(' · ')}
              </div>
            </div>
            <div className="min-w-0 bg-white border border-slate-200 rounded-md p-4 break-words">
              <div className="text-xs text-slate-500 uppercase">Thanh toán Thành công / Lỗi</div>
              <div className="text-lg font-bold text-slate-900 mt-1">
                {overview.succeededPaymentsCount} / {overview.failedPaymentsCount}
              </div>
            </div>
            <div className="min-w-0 bg-white border border-slate-200 rounded-md p-4 break-words">
              <div className="text-xs text-slate-500 uppercase">Tài khoản đăng ký gói</div>
              <div className="text-lg font-bold text-slate-900 mt-1">{overview.totalSubscribedAccounts}</div>
            </div>
          </div>

          <div className="min-w-0 bg-white border border-slate-200 rounded-md p-5 space-y-4">
            <div className="flex flex-wrap items-center justify-between gap-3">
              <h2 className="text-base font-semibold text-slate-900">Danh sách Cước phí theo Merchant ({filtered.length})</h2>
              <input
                value={search}
                onChange={(e) => setSearch(e.target.value)}
                placeholder="Tìm theo tên merchant, ID, gói..."
                className="px-3 py-1.5 border border-slate-300 rounded text-sm w-full sm:w-64"
              />
            </div>
            <div className="overflow-x-auto">
              <table className="w-full text-left border-collapse text-sm">
                <thead>
                  <tr className="border-b border-slate-200 text-xs text-slate-500 uppercase">
                    <th className="py-2.5 px-3">Merchant</th>
                    <th className="py-2.5 px-3">Gói</th>
                    <th className="py-2.5 px-3">Subscription</th>
                    <th className="py-2.5 px-3">Đã thu</th>
                    <th className="py-2.5 px-3">Hóa đơn gần nhất</th>
                  </tr>
                </thead>
                <tbody className="divide-y divide-slate-100">
                  {filtered.map((row) => (
                    <tr key={row.tenantId} className="hover:bg-slate-50">
                      <td className="py-2.5 px-3">
                        <div className="font-medium text-slate-900 break-words">{row.tenantName}</div>
                        <div className="text-xs font-mono text-slate-400 break-all">{row.tenantId}</div>
                      </td>
                      <td className="py-2.5 px-3 font-medium">{row.plan}</td>
                      <td className="py-2.5 px-3 text-xs">{row.subscriptionStatus}</td>
                      <td className="py-2.5 px-3 font-medium whitespace-nowrap">
                        {formatMinorCurrency(row.collectedMinor ?? row.collectedAmountMinor ?? 0, row.currency)}
                      </td>
                      <td className="py-2.5 px-3 font-mono text-xs text-slate-500 break-all">{row.latestInvoiceId ?? '-'}</td>
                    </tr>
                  ))}
                </tbody>
              </table>
            </div>
          </div>
        </>
      )}
    </div>
  );
}
