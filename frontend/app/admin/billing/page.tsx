'use client';

import { useEffect, useState } from 'react';
import AdminGrantPlanModal, { AdminGrantPlanTarget } from '@/components/AdminGrantPlanModal';
import { FeedbackBanner } from '@/components/FeedbackBanner';
import { RefreshButton } from '@/components/RefreshButton';
import { apiFetch } from '@/lib/api';
import { formatMinorCurrency, normalizeAdminBillingOverview, subscriptionStatusLabel } from '@/features/admin/contracts.mjs';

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
  const [notice, setNotice] = useState<string | null>(null);
  const [grantTarget, setGrantTarget] = useState<AdminGrantPlanTarget | null>(null);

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
      <div className="space-y-3">
        <div className="min-w-0">
          <h1 className="text-2xl font-bold text-slate-900">Quản trị Gói cước & Doanh thu Stripe</h1>
          <p className="text-sm text-slate-500 mt-1">
            Tổng hợp doanh thu thực thu từ Stripe webhooks, hóa đơn và trạng thái gói dịch vụ từng Merchant.
          </p>
        </div>
        <div className="flex justify-end">
          <RefreshButton onClick={loadBilling} loading={loading} />
        </div>
      </div>

      <FeedbackBanner tone="error" message={error} onDismiss={() => setError(null)} />
      <FeedbackBanner tone="success" message={notice} onDismiss={() => setNotice(null)} />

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
                className="px-3 py-1.5 border border-slate-300 rounded text-sm w-full sm:w-64 min-w-0"
              />
            </div>

            <div className="md:hidden space-y-3">
              {filtered.length === 0 ? (
                <div className="rounded-lg border border-slate-200 p-6 text-center text-sm text-slate-500">
                  Không có merchant phù hợp.
                </div>
              ) : (
                filtered.map((row) => (
                  <article key={row.tenantId} className="rounded-lg border border-slate-200 p-3.5 space-y-2.5 min-w-0">
                    <div className="flex items-start justify-between gap-2">
                      <div className="min-w-0">
                        <div className="font-medium text-slate-900 break-words">{row.tenantName}</div>
                        <div className="text-xs font-mono text-slate-400 break-all">{row.tenantId}</div>
                      </div>
                      <span className="shrink-0 whitespace-nowrap rounded bg-slate-100 px-2 py-0.5 text-xs font-semibold text-slate-700">
                        {row.plan}
                      </span>
                    </div>
                    <dl className="grid grid-cols-2 gap-2.5 text-xs">
                      <div className="min-w-0">
                        <dt className="text-slate-500">Subscription</dt>
                        <dd className="mt-0.5 font-medium text-slate-800 break-words">
                          <span
                            className={
                              row.subscriptionStatus === 'ADMIN_GRANTED'
                                ? 'inline-block rounded bg-teal-100 px-2 py-0.5 font-semibold text-teal-800'
                                : undefined
                            }
                          >
                            {subscriptionStatusLabel(row.subscriptionStatus)}
                          </span>
                        </dd>
                      </div>
                      <div className="min-w-0">
                        <dt className="text-slate-500">Đã thu</dt>
                        <dd className="mt-0.5 font-semibold text-slate-900 whitespace-nowrap">
                          {formatMinorCurrency(row.collectedMinor ?? row.collectedAmountMinor ?? 0, row.currency)}
                        </dd>
                      </div>
                      <div className="col-span-2 min-w-0">
                        <dt className="text-slate-500">Hóa đơn gần nhất</dt>
                        <dd className="mt-0.5 font-mono text-slate-600 break-all">{row.latestInvoiceId ?? '-'}</dd>
                      </div>
                    </dl>
                    <div className="pt-1 flex justify-end">
                      <button
                        type="button"
                        onClick={() => setGrantTarget({ id: row.tenantId, name: row.tenantName, currentPlan: row.plan })}
                        className="rounded-lg border border-teal-700 bg-teal-50 px-3 py-1.5 text-xs font-semibold text-teal-800 hover:bg-teal-100"
                      >
                        Cấp gói
                      </button>
                    </div>
                  </article>
                ))
              )}
            </div>

            <div className="hidden md:block overflow-x-auto">
              <table className="w-full min-w-[760px] text-left border-collapse text-sm">
                <thead>
                  <tr className="border-b border-slate-200 text-xs text-slate-500 uppercase">
                    <th className="py-2.5 px-3">Merchant</th>
                    <th className="py-2.5 px-3">Gói</th>
                    <th className="py-2.5 px-3">Subscription</th>
                    <th className="py-2.5 px-3">Đã thu</th>
                    <th className="py-2.5 px-3">Hóa đơn gần nhất</th>
                    <th className="py-2.5 px-3 text-right">Thao tác</th>
                  </tr>
                </thead>
                <tbody className="divide-y divide-slate-100">
                  {filtered.length === 0 ? (
                    <tr>
                      <td colSpan={6} className="py-6 text-center text-sm text-slate-500">
                        Không có merchant phù hợp.
                      </td>
                    </tr>
                  ) : (
                    filtered.map((row) => (
                      <tr key={row.tenantId} className="hover:bg-slate-50">
                        <td className="py-2.5 px-3">
                          <div className="font-medium text-slate-900 break-words">{row.tenantName}</div>
                          <div className="text-xs font-mono text-slate-400 break-all">{row.tenantId}</div>
                        </td>
                        <td className="py-2.5 px-3 font-medium whitespace-nowrap">{row.plan}</td>
                        <td className="py-2.5 px-3 text-xs">
                          <span
                            className={
                              row.subscriptionStatus === 'ADMIN_GRANTED'
                                ? 'inline-block rounded bg-teal-100 px-2 py-0.5 font-semibold text-teal-800 whitespace-nowrap'
                                : undefined
                            }
                          >
                            {subscriptionStatusLabel(row.subscriptionStatus)}
                          </span>
                        </td>
                        <td className="py-2.5 px-3 font-medium whitespace-nowrap">
                          {formatMinorCurrency(row.collectedMinor ?? row.collectedAmountMinor ?? 0, row.currency)}
                        </td>
                        <td className="py-2.5 px-3 font-mono text-xs text-slate-500 break-all">{row.latestInvoiceId ?? '-'}</td>
                        <td className="py-2.5 px-3 text-right whitespace-nowrap">
                          <button
                            type="button"
                            onClick={() => setGrantTarget({ id: row.tenantId, name: row.tenantName, currentPlan: row.plan })}
                            className="rounded-lg border border-teal-700 bg-teal-50 px-3 py-1.5 text-xs font-semibold text-teal-800 hover:bg-teal-100"
                          >
                            Cấp gói
                          </button>
                        </td>
                      </tr>
                    ))
                  )}
                </tbody>
              </table>
            </div>
          </div>
        </>
      )}

      <AdminGrantPlanModal
        key={grantTarget?.id ?? 'closed'}
        tenant={grantTarget}
        onClose={() => setGrantTarget(null)}
        onSuccess={({ plan }) => {
          const targetName = grantTarget?.name ?? '';
          setGrantTarget(null);
          setNotice(`Đã cấp gói ${plan} cho "${targetName}".`);
          void loadBilling();
        }}
      />
    </div>
  );
}
