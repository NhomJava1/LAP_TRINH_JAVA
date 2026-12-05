'use client';

import { Suspense, useEffect, useState } from 'react';
import Link from 'next/link';
import { useSearchParams } from 'next/navigation';
import { ApiError, apiFetch } from '@/lib/api';
import { formatCurrencyMinor, formatUtcTimestamp, formatVnd } from '@/lib/formatters.mjs';
import { billingModeLabel, checkoutUrlFor, classifyInvoiceStatus, isPlanSelectable, planChangeState, planPlanChangeRequest } from '@/features/billing/contracts.mjs';
import { isDefinitiveRejection } from '@/features/credits/pendingOperation.mjs';
import { useAuthStore } from '@/store/autoStore';

type Plan = 'STARTER' | 'GROWTH' | 'ENTERPRISE';

type Invoice = {
  invoiceId: string;
  status: string;
  currency: string;
  amountDueMinor: number | null;
  amountPaidMinor: number | null;
  periodStart: string | null;
  periodEnd: string | null;
  hostedInvoiceUrl: string | null;
  createdAt: string | null;
};

type Payment = {
  paymentIntentId: string;
  invoiceId: string | null;
  status: string;
  currency: string;
  amountMinor: number | null;
  failureCode: string | null;
  createdAt: string | null;
};

type BillingResponse = {
  plan: Plan;
  gasQuotaMist: number | null;
  gasUsedMist: number | null;
  monthlyTransactions: number;
  baseFeeVnd: number;
  usageFeeVnd: number;
  totalInvoiceVnd: number;
  invoicePeriod: string;
  billingMode: 'STRIPE' | 'UNAVAILABLE' | string;
  stripeBilling?: {
    provider: string;
    subscriptionPlan: Plan | null;
    subscriptionStatus: string | null;
    pendingPlan: Plan | null;
    checkoutSessionId: string | null;
    checkoutUrl: string | null;
    currentPeriodStart: string | null;
    currentPeriodEnd: string | null;
    cancelAtPeriodEnd: boolean;
    latestInvoiceId: string | null;
    invoices: Invoice[];
    payments: Payment[];
  };
};

type PlanChangeResponse = {
  plan: Plan;
  status: string;
  checkoutSessionId: string | null;
  checkoutUrl: string | null;
  changed: boolean;
};

const plans: Plan[] = ['STARTER', 'GROWTH', 'ENTERPRISE'];

export default function MerchantBillingPage() {
  return (
    <Suspense fallback={<div className="text-slate-500">Đang tải thông tin thanh toán...</div>}>
      <MerchantBillingContent />
    </Suspense>
  );
}

function MerchantBillingContent() {
  const searchParams = useSearchParams();
  const billingReturnStatus = searchParams.get('billing');
  const role = useAuthStore((state) => state.role);
  const tenantStatus = useAuthStore((state) => state.tenantStatus);
  const [billing, setBilling] = useState<BillingResponse | null>(null);
  const [loading, setLoading] = useState(true);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [message, setMessage] = useState<string | null>(null);
  const [checkoutLink, setCheckoutLink] = useState<string | null>(null);
  const [lastPlanRequest, setLastPlanRequest] = useState<{ plan: Plan; idempotencyKey: string } | null>(null);

  const loadBilling = async () => {
    setError(null);
    try {
      setBilling(await apiFetch<BillingResponse>('/api/portal/billing'));
    } catch (requestError) {
      setError(requestError instanceof Error ? requestError.message : 'Không thể tải thông tin thanh toán.');
    } finally {
      setLoading(false);
    }
  };

  useEffect(() => {
    const timer = window.setTimeout(() => {
      void loadBilling();
    }, 0);
    return () => window.clearTimeout(timer);
  }, []);

  const changePlan = async (plan: Plan) => {
    const subStatus = billing?.stripeBilling?.subscriptionStatus ?? null;
    if (!billing || busy || !isPlanSelectable({
      plan,
      currentPlan: billing.plan,
      subscriptionStatus: subStatus,
      canChange: true,
      busy: false,
    })) return;
    if (role !== 'MERCHANT' || tenantStatus !== 'APPROVED') {
      setError('Chỉ chủ doanh nghiệp của tenant đã được duyệt mới có thể đổi gói.');
      return;
    }
    if (!window.confirm(`Xác nhận yêu cầu chuyển sang gói ${plan}?`)) return;

    setBusy(true);
    setError(null);
    setMessage(null);
    const request = planPlanChangeRequest({ existing: lastPlanRequest, targetPlan: plan });
    setLastPlanRequest(request);
    try {
      const response = await apiFetch<PlanChangeResponse>('/api/portal/billing/plan', {
        method: 'PUT',
        headers: { 'Idempotency-Key': request.idempotencyKey },
        body: JSON.stringify({ plan: request.plan }),
      });
      const state = planChangeState(response);
      if (state.kind === 'checkout') {
        const url = checkoutUrlFor(state.url);
        if (!url) {
          setError('Core trả về địa chỉ Checkout không hợp lệ; không mở liên kết.');
        } else {
          setCheckoutLink(url);
          setMessage('Checkout đã được tạo. Trạng thái thuê bao chỉ đổi sau khi Stripe xác nhận qua webhook.');
        }
      } else if (state.kind === 'changed') {
        setMessage(`Yêu cầu đổi sang gói ${response.plan} đã được Core ghi nhận.`);
      } else {
        setMessage('Core chưa xác nhận thay đổi gói. Hãy tải lại để kiểm tra trạng thái hiện tại.');
      }
      await loadBilling();
    } catch (requestError) {
      const status = requestError instanceof ApiError ? requestError.status : undefined;
      if (isDefinitiveRejection(status) && status !== 409) {
        setLastPlanRequest(null);
      }
      const detail = requestError instanceof ApiError && requestError.status === 409
        ? 'Yêu cầu thanh toán trước đó đang chờ xử lý. Hãy tiếp tục Checkout hoặc tải lại trạng thái.'
        : requestError instanceof Error ? requestError.message : 'Đổi gói thất bại.';
      setError(detail);
    } finally {
      setBusy(false);
    }
  };

  if (loading) return <div className="text-slate-500">Đang tải thông tin thanh toán...</div>;
  if (!billing) return <div role="alert" className="rounded-xl border border-red-200 bg-red-50 p-5 text-sm text-red-800">{error ?? 'Chưa có dữ liệu thanh toán.'}</div>;

  const stripe = billing.stripeBilling;
  const providerAvailable = billing.billingMode === 'STRIPE';
  const checkoutUrl = checkoutUrlFor(checkoutLink ?? stripe?.checkoutUrl ?? null);
  const canChange = role === 'MERCHANT' && tenantStatus === 'APPROVED' && providerAvailable;

  return (
    <div className="mx-auto max-w-6xl space-y-6">
      <div className="flex flex-wrap items-start justify-between gap-4">
        <div>
          <p className="text-sm font-medium text-teal-700">Merchant Portal</p>
          <h1 className="mt-1 text-2xl font-bold text-slate-900">Gói dịch vụ &amp; thanh toán</h1>
          <p className="mt-2 text-sm text-slate-600">Phí tạm tính và trạng thái Stripe được hiển thị tách biệt; chỉ webhook từ Core xác nhận entitlement.</p>
        </div>
        <div className="flex items-center gap-2">
          <button
            type="button"
            disabled={busy}
            onClick={() => void loadBilling()}
            className="rounded-lg border border-slate-300 bg-white px-4 py-2 text-sm font-medium hover:bg-slate-50 disabled:opacity-60"
          >
            Làm mới trạng thái
          </button>
          <Link href="/merchant/settings" className="rounded-lg border border-slate-300 bg-white px-4 py-2 text-sm font-medium hover:bg-slate-50">Quay lại cài đặt</Link>
        </div>
      </div>

      {billingReturnStatus === 'success' && (
        <div role="status" className="rounded-lg border border-blue-200 bg-blue-50 p-4 text-sm text-blue-900">
          Đã quay lại từ Stripe Checkout. Trạng thái gói và hóa đơn chỉ cập nhật sau khi Core xác thực webhook từ Stripe; hãy bấm <strong>Làm mới trạng thái</strong> nếu chưa thấy cập nhật ngay.
        </div>
      )}
      {billingReturnStatus === 'cancel' && (
        <div role="status" className="rounded-lg border border-amber-200 bg-amber-50 p-4 text-sm text-amber-900">
          Phiên Stripe Checkout đã bị hủy hoặc chưa hoàn tất thanh toán.
        </div>
      )}
      {message && <div role="status" className="rounded-lg border border-emerald-200 bg-emerald-50 p-4 text-sm text-emerald-800">{message}</div>}
      {error && <div role="alert" className="rounded-lg border border-red-200 bg-red-50 p-4 text-sm text-red-800">{error}</div>}

      <section className="rounded-xl border border-slate-200 bg-white p-5 shadow-sm sm:p-6">
        <div className="flex flex-wrap items-start justify-between gap-4">
          <div>
            <h2 className="text-lg font-semibold text-slate-900">Gói hiện tại: {billing.plan}</h2>
            <p className="mt-1 text-sm text-slate-600">{billingModeLabel(billing.billingMode)} · Kỳ {billing.invoicePeriod}</p>
            <p className="mt-1 text-xs text-slate-500">Trạng thái thuê bao: {stripe?.subscriptionStatus ?? 'Chưa đăng ký'}</p>
          </div>
          {stripe?.pendingPlan && <span className="rounded-full bg-amber-100 px-3 py-1 text-xs font-medium text-amber-800">Đang chờ: {stripe.pendingPlan}</span>}
        </div>
        {!providerAvailable && <p className="mt-4 rounded-lg bg-amber-50 p-3 text-sm text-amber-900">Stripe chưa được cấu hình ở Core. Không thể tạo Checkout hay giả lập trạng thái đã thanh toán.</p>}
        {checkoutUrl && <a href={checkoutUrl} target="_blank" rel="noopener noreferrer" className="mt-4 inline-flex rounded-lg bg-teal-700 px-4 py-2 text-sm font-semibold text-white hover:bg-teal-800">Tiếp tục Checkout</a>}

        <div className="mt-5 grid gap-3 sm:grid-cols-3">
          {plans.map((plan) => {
            const selectable = isPlanSelectable({
              plan,
              currentPlan: billing.plan,
              subscriptionStatus: stripe?.subscriptionStatus ?? null,
              canChange,
              busy,
            });
            const isSubscribedCurrent = plan === billing.plan && !selectable && canChange && !busy;
            return (
              <button key={plan} type="button" disabled={!selectable} onClick={() => void changePlan(plan)} className={`rounded-lg border p-4 text-left text-sm ${plan === billing.plan ? 'border-teal-600 bg-teal-50' : 'border-slate-200 bg-white hover:border-teal-400'} disabled:cursor-not-allowed disabled:opacity-60`}>
                <strong>{plan}</strong>
                <span className="mt-2 block text-xs text-slate-500">
                  {isSubscribedCurrent
                    ? 'Gói đang hoạt động'
                    : plan === billing.plan && selectable
                      ? 'Đăng ký / Thanh toán gói này'
                      : 'Yêu cầu thay đổi gói'}
                </span>
              </button>
            );
          })}
        </div>
      </section>

      <section className="grid gap-4 sm:grid-cols-3">
        <div className="rounded-xl border border-slate-200 bg-white p-5 shadow-sm"><p className="text-xs text-slate-500">Phí cơ bản (ước tính)</p><p className="mt-2 text-xl font-bold text-slate-900">{formatVnd(billing.baseFeeVnd)}</p></div>
        <div className="rounded-xl border border-slate-200 bg-white p-5 shadow-sm"><p className="text-xs text-slate-500">Phí sử dụng (ước tính)</p><p className="mt-2 text-xl font-bold text-slate-900">{formatVnd(billing.usageFeeVnd)}</p><p className="mt-1 text-xs text-slate-500">{billing.monthlyTransactions.toLocaleString('vi-VN')} giao dịch</p></div>
        <div className="rounded-xl border border-blue-200 bg-blue-50 p-5 shadow-sm"><p className="text-xs text-blue-700">Tổng tạm tính, chưa phải đã thu</p><p className="mt-2 text-xl font-bold text-blue-950">{formatVnd(billing.totalInvoiceVnd)}</p></div>
      </section>

      <section className="rounded-xl border border-slate-200 bg-white p-5 shadow-sm sm:p-6">
        <h2 className="text-lg font-semibold text-slate-900">Hóa đơn Stripe</h2>
        <div className="mt-4 overflow-x-auto">
          <table className="w-full min-w-[720px] text-left text-sm"><thead><tr><th className="p-3">Invoice ID</th><th className="p-3">Trạng thái</th><th className="p-3">Số tiền</th><th className="p-3">Thời gian</th><th className="p-3">Liên kết</th></tr></thead><tbody>
            {(stripe?.invoices ?? []).map((invoice) => <tr key={invoice.invoiceId} className="border-t border-slate-100"><td className="p-3 font-mono text-xs">{invoice.invoiceId}</td><td className="p-3"><span className={`rounded px-2 py-1 text-xs ${classifyInvoiceStatus(invoice.status) === 'success' ? 'bg-emerald-100 text-emerald-700' : classifyInvoiceStatus(invoice.status) === 'danger' ? 'bg-red-100 text-red-700' : 'bg-slate-100 text-slate-700'}`}>{invoice.status}</span></td><td className="p-3">{formatCurrencyMinor(invoice.amountPaidMinor ?? invoice.amountDueMinor, invoice.currency)}</td><td className="p-3 text-xs text-slate-500">{formatUtcTimestamp(invoice.createdAt)}</td><td className="p-3">{invoice.hostedInvoiceUrl ? <a href={invoice.hostedInvoiceUrl} target="_blank" rel="noopener noreferrer" className="text-teal-700 underline">Mở hóa đơn</a> : '—'}</td></tr>)}
            {(stripe?.invoices ?? []).length === 0 && <tr><td colSpan={5} className="p-5 text-center text-slate-500">Chưa có hóa đơn Stripe.</td></tr>}
          </tbody></table>
        </div>
      </section>

      <section className="rounded-xl border border-slate-200 bg-white p-5 shadow-sm sm:p-6">
        <h2 className="text-lg font-semibold text-slate-900">Thanh toán</h2>
        <div className="mt-4 overflow-x-auto"><table className="w-full min-w-[680px] text-left text-sm"><thead><tr><th className="p-3">Payment ID</th><th className="p-3">Trạng thái</th><th className="p-3">Số tiền</th><th className="p-3">Mã lỗi</th><th className="p-3">Thời gian</th></tr></thead><tbody>
          {(stripe?.payments ?? []).map((payment) => <tr key={payment.paymentIntentId} className="border-t border-slate-100"><td className="p-3 font-mono text-xs">{payment.paymentIntentId}</td><td className="p-3">{payment.status}</td><td className="p-3">{formatCurrencyMinor(payment.amountMinor, payment.currency)}</td><td className="p-3 text-xs text-red-700">{payment.failureCode ?? '—'}</td><td className="p-3 text-xs text-slate-500">{formatUtcTimestamp(payment.createdAt)}</td></tr>)}
          {(stripe?.payments ?? []).length === 0 && <tr><td colSpan={5} className="p-5 text-center text-slate-500">Chưa có giao dịch thanh toán.</td></tr>}
        </tbody></table></div>
      </section>
    </div>
  );
}
