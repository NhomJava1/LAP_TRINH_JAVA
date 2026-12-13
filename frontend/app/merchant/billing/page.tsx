'use client';

import { Suspense, useEffect, useRef, useState } from 'react';
import Link from 'next/link';
import { useSearchParams } from 'next/navigation';
import { EmptyState } from '@/components/EmptyState';
import { FeedbackBanner } from '@/components/FeedbackBanner';
import { PageHeader } from '@/components/PageHeader';
import { StatusBadge, type StatusTone } from '@/components/StatusBadge';
import { useAsyncResource } from '@/hooks/useAsyncResource';
import { ApiError, apiFetch } from '@/lib/api';
import { formatCurrencyMinor, formatNumber, formatUtcTimestamp, formatVnd } from '@/lib/formatters';
import {
  billingModeLabel,
  checkoutUrlFor,
  classifyInvoiceStatus,
  formatCountdownSeconds,
  isPlanSelectable,
  planChangeState,
  planPlanChangeRequest,
  remainingCheckoutSeconds,
} from '@/features/billing/contracts.mjs';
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
    checkoutExpiresAt?: string | null;
    checkoutTimeoutSeconds?: number | null;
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
  checkoutExpiresAt?: string | null;
  changed: boolean;
};

const plans: Plan[] = ['STARTER', 'GROWTH', 'ENTERPRISE'];

function invoiceTone(status: string): StatusTone {
  const kind = classifyInvoiceStatus(status);
  if (kind === 'success' || kind === 'danger') return kind;
  return 'neutral';
}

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
  const [busy, setBusy] = useState(false);
  const [message, setMessage] = useState<string | null>(null);
  const [checkoutLink, setCheckoutLink] = useState<string | null>(null);
  const [lastPlanRequest, setLastPlanRequest] = useState<{ plan: Plan; idempotencyKey: string } | null>(null);
  const [nowMs, setNowMs] = useState<number>(() => Date.now());
  const expiredSessionRef = useRef<string | null>(null);

  const {
    data: billing,
    loading,
    error,
    setError,
    reload: loadBilling,
  } = useAsyncResource<BillingResponse | null>(
    async () => {
      const data = await apiFetch<BillingResponse>('/api/portal/billing');
      setNowMs(Date.now());
      if (data.stripeBilling?.subscriptionStatus !== 'CHECKOUT_PENDING') {
        setCheckoutLink(null);
        setLastPlanRequest(null);
      }
      return data;
    },
    {
      initialData: null,
      fallbackError: 'Không thể tải thông tin thanh toán.',
    },
  );

  const activePendingSessionId = billing?.stripeBilling?.subscriptionStatus === 'CHECKOUT_PENDING'
    ? billing.stripeBilling.checkoutSessionId
    : null;
  const activeCheckoutExpiresAt = billing?.stripeBilling?.subscriptionStatus === 'CHECKOUT_PENDING'
    ? billing.stripeBilling.checkoutExpiresAt ?? null
    : null;

  useEffect(() => {
    if (!activeCheckoutExpiresAt) return;
    const interval = window.setInterval(() => {
      setNowMs(Date.now());
    }, 1000);
    return () => window.clearInterval(interval);
  }, [activeCheckoutExpiresAt]);

  const remainingSeconds = remainingCheckoutSeconds(activeCheckoutExpiresAt, nowMs);

  useEffect(() => {
    if (!activePendingSessionId || remainingSeconds !== 0) return;
    if (expiredSessionRef.current === activePendingSessionId) return;
    expiredSessionRef.current = activePendingSessionId;
    const timer = window.setTimeout(() => {
      setCheckoutLink(null);
      setLastPlanRequest(null);
      setMessage('Phiên thanh toán trước đã hết hạn sau 5 phút và được tự động hủy. Bạn có thể chọn gói mới.');
      void loadBilling();
    }, 0);
    return () => window.clearTimeout(timer);
  }, [activePendingSessionId, remainingSeconds, loadBilling]);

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
          const opened = window.open(url, '_blank', 'noopener,noreferrer');
          setMessage(
            opened
              ? 'Đã mở trang thanh toán Stripe Checkout trong tab mới. Trạng thái gói sẽ cập nhật sau khi Stripe xác nhận qua webhook.'
              : 'Checkout đã được tạo nhưng trình duyệt chặn tự mở tab mới. Hãy bấm nút "Thanh toán trên Stripe Checkout" bên dưới để tiếp tục.',
          );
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
        ? 'Yêu cầu thanh toán trước đó đang chờ xử lý. Hãy tiếp tục Checkout hoặc chờ phiên tự động hủy sau 5 phút nếu không thanh toán.'
        : requestError instanceof Error ? requestError.message : 'Đổi gói thất bại.';
      setError(detail);
      if (status === 409) {
        void loadBilling();
      }
    } finally {
      setBusy(false);
    }
  };

  if (loading && !billing) return <div className="text-slate-500">Đang tải thông tin thanh toán...</div>;
  if (!billing) {
    return (
      <div className="mx-auto max-w-6xl space-y-6">
        <PageHeader
          eyebrow={<p className="text-sm font-medium text-teal-700">Merchant Portal</p>}
          title="Gói dịch vụ & thanh toán"
          subtitle="Phí tạm tính và trạng thái Stripe được hiển thị tách biệt; chỉ webhook từ Core xác nhận entitlement."
          titleClassName="mt-1 text-2xl font-bold text-slate-900"
          subtitleClassName="mt-2 text-sm text-slate-600"
          actions={
            <Link href="/merchant/settings" className="rounded-lg border border-slate-300 bg-white px-4 py-2 text-sm font-medium hover:bg-slate-50">
              Quay lại cài đặt
            </Link>
          }
          onRefresh={() => void loadBilling()}
          refreshing={loading}
          refreshDisabled={busy}
          refreshLabel="Làm mới trạng thái"
          refreshClassName="sm:px-4 sm:py-2"
        />
        <FeedbackBanner tone="error" message={error ?? 'Chưa có dữ liệu thanh toán.'} />
      </div>
    );
  }

  const stripe = billing.stripeBilling;
  const providerAvailable = billing.billingMode === 'STRIPE';
  const checkoutUrl = checkoutUrlFor(checkoutLink ?? stripe?.checkoutUrl ?? null);
  const canChange = role === 'MERCHANT' && tenantStatus === 'APPROVED' && providerAvailable;

  return (
    <div className="mx-auto max-w-6xl space-y-6">
      <PageHeader
        eyebrow={<p className="text-sm font-medium text-teal-700">Merchant Portal</p>}
        title="Gói dịch vụ & thanh toán"
        subtitle="Phí tạm tính và trạng thái Stripe được hiển thị tách biệt; chỉ webhook từ Core xác nhận entitlement."
        titleClassName="mt-1 text-2xl font-bold text-slate-900"
        subtitleClassName="mt-2 text-sm text-slate-600"
        actions={
          <Link href="/merchant/settings" className="rounded-lg border border-slate-300 bg-white px-4 py-2 text-sm font-medium hover:bg-slate-50">
            Quay lại cài đặt
          </Link>
        }
        onRefresh={() => void loadBilling()}
        refreshing={loading}
        refreshDisabled={busy}
        refreshLabel="Làm mới trạng thái"
        refreshClassName="sm:px-4 sm:py-2"
      />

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
      <FeedbackBanner tone="success" message={message} onDismiss={() => setMessage(null)} />
      <FeedbackBanner tone="error" message={error} onDismiss={() => setError(null)} />

      <section className="rounded-xl border border-slate-200 bg-white p-5 shadow-sm sm:p-6">
        <div className="flex flex-wrap items-start justify-between gap-4">
          <div>
            <h2 className="text-lg font-semibold text-slate-900">Gói hiện tại: {billing.plan}</h2>
            <p className="mt-1 text-sm text-slate-600">{billingModeLabel(billing.billingMode)} · Kỳ {billing.invoicePeriod}</p>
            <p className="mt-1 text-xs text-slate-500">
              Trạng thái thuê bao:{' '}
              {stripe?.subscriptionStatus === 'ADMIN_GRANTED'
                ? 'Được Admin cấp trực tiếp'
                : (stripe?.subscriptionStatus ?? 'Chưa đăng ký')}
            </p>
          </div>
          {stripe?.pendingPlan && <StatusBadge tone="warning" className="px-3 py-1 font-medium">Đang chờ: {stripe.pendingPlan}</StatusBadge>}
        </div>
        {!providerAvailable && <p className="mt-4 rounded-lg bg-amber-50 p-3 text-sm text-amber-900">Stripe chưa được cấu hình ở Core. Không thể tạo Checkout hay giả lập trạng thái đã thanh toán.</p>}
        {checkoutUrl && (
          <div className="mt-4 min-w-0 rounded-xl border border-teal-300 bg-teal-50/80 p-4">
            <div className="flex min-w-0 flex-col gap-3 sm:flex-row sm:items-center sm:justify-between">
              <div className="min-w-0 space-y-1">
                <p className="text-sm font-semibold text-teal-950">
                  Phiên thanh toán Stripe Checkout đang chờ hoàn tất{stripe?.pendingPlan ? ` (${stripe.pendingPlan})` : ''}
                </p>
                {stripe?.checkoutSessionId && (
                  <p className="break-all font-mono text-xs text-teal-800">
                    Session: {stripe.checkoutSessionId}
                  </p>
                )}
                {remainingSeconds !== null && (
                  <p className="text-xs font-medium text-teal-900">
                    Tự động hủy nếu chưa thanh toán sau <span className="font-mono font-semibold">{formatCountdownSeconds(remainingSeconds)}</span>
                  </p>
                )}
              </div>
              <div className="flex flex-wrap items-center gap-2">
                <a
                  href={checkoutUrl}
                  target="_blank"
                  rel="noopener noreferrer"
                  className="inline-flex rounded-lg bg-teal-700 px-4 py-2 text-sm font-semibold text-white hover:bg-teal-800"
                >
                  Thanh toán trên Stripe Checkout
                </a>
                <a
                  href={checkoutUrl}
                  className="inline-flex rounded-lg border border-teal-700 bg-white px-3 py-2 text-sm font-semibold text-teal-800 hover:bg-teal-50"
                >
                  Mở ngay trong tab này
                </a>
              </div>
            </div>
          </div>
        )}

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
        <div className="min-w-0 rounded-xl border border-slate-200 bg-white p-5 shadow-sm"><p className="text-xs text-slate-500">Phí cơ bản (ước tính)</p><p className="mt-2 text-xl font-bold text-slate-900 break-words">{formatVnd(billing.baseFeeVnd)}</p></div>
        <div className="min-w-0 rounded-xl border border-slate-200 bg-white p-5 shadow-sm"><p className="text-xs text-slate-500">Phí sử dụng (ước tính)</p><p className="mt-2 text-xl font-bold text-slate-900 break-words">{formatVnd(billing.usageFeeVnd)}</p><p className="mt-1 text-xs text-slate-500">{formatNumber(billing.monthlyTransactions)} giao dịch</p></div>
        <div className="min-w-0 rounded-xl border border-blue-200 bg-blue-50 p-5 shadow-sm"><p className="text-xs text-blue-700">Tổng tạm tính, chưa phải đã thu</p><p className="mt-2 text-xl font-bold text-blue-950 break-words">{formatVnd(billing.totalInvoiceVnd)}</p></div>
      </section>

      <section className="rounded-xl border border-slate-200 bg-white p-5 shadow-sm sm:p-6">
        <h2 className="text-lg font-semibold text-slate-900">Hóa đơn Stripe</h2>

        {/* Mobile card view */}
        <div className="mt-4 md:hidden divide-y divide-slate-100">
          {(stripe?.invoices ?? []).length === 0 ? (
            <EmptyState title="Chưa có hóa đơn Stripe." />
          ) : (
            (stripe?.invoices ?? []).map((invoice) => (
              <article key={invoice.invoiceId} className="py-3.5 first:pt-0 last:pb-0 space-y-2 text-xs">
                <div className="flex flex-wrap items-start justify-between gap-2">
                  <div className="font-mono font-semibold text-slate-900 break-all min-w-0">{invoice.invoiceId}</div>
                  <StatusBadge tone={invoiceTone(invoice.status)} className="shrink-0 rounded px-2 font-medium">
                    {invoice.status}
                  </StatusBadge>
                </div>
                <div className="flex flex-wrap items-center justify-between gap-2 text-slate-600">
                  <span className="font-semibold text-slate-900">{formatCurrencyMinor(invoice.amountPaidMinor ?? invoice.amountDueMinor, invoice.currency)}</span>
                  <span>{formatUtcTimestamp(invoice.createdAt)}</span>
                </div>
                {invoice.hostedInvoiceUrl && (
                  <div>
                    <a href={invoice.hostedInvoiceUrl} target="_blank" rel="noopener noreferrer" className="inline-flex text-teal-700 font-medium underline">
                      Mở hóa đơn
                    </a>
                  </div>
                )}
              </article>
            ))
          )}
        </div>

        {/* Desktop & Tablet table view */}
        <div className="mt-4 hidden md:block portal-table-scroll">
          <table className="w-full min-w-[720px] text-left text-sm">
            <thead>
              <tr>
                <th className="p-3">Invoice ID</th>
                <th className="p-3">Trạng thái</th>
                <th className="p-3">Số tiền</th>
                <th className="p-3">Thời gian</th>
                <th className="p-3">Liên kết</th>
              </tr>
            </thead>
            <tbody>
              {(stripe?.invoices ?? []).map((invoice) => (
                <tr key={invoice.invoiceId} className="border-t border-slate-100">
                  <td className="p-3 font-mono text-xs break-all">{invoice.invoiceId}</td>
                  <td className="p-3">
                    <StatusBadge tone={invoiceTone(invoice.status)} className="rounded px-2 py-1 font-normal">
                      {invoice.status}
                    </StatusBadge>
                  </td>
                  <td className="p-3 whitespace-nowrap">{formatCurrencyMinor(invoice.amountPaidMinor ?? invoice.amountDueMinor, invoice.currency)}</td>
                  <td className="p-3 text-xs text-slate-500">{formatUtcTimestamp(invoice.createdAt)}</td>
                  <td className="p-3 whitespace-nowrap">
                    {invoice.hostedInvoiceUrl ? <a href={invoice.hostedInvoiceUrl} target="_blank" rel="noopener noreferrer" className="text-teal-700 underline">Mở hóa đơn</a> : '—'}
                  </td>
                </tr>
              ))}
              {(stripe?.invoices ?? []).length === 0 && (
                <tr><td colSpan={5} className="p-5 text-center text-slate-500">Chưa có hóa đơn Stripe.</td></tr>
              )}
            </tbody>
          </table>
        </div>
      </section>

      <section className="rounded-xl border border-slate-200 bg-white p-5 shadow-sm sm:p-6">
        <h2 className="text-lg font-semibold text-slate-900">Thanh toán</h2>

        {/* Mobile card view */}
        <div className="mt-4 md:hidden divide-y divide-slate-100">
          {(stripe?.payments ?? []).length === 0 ? (
            <EmptyState title="Chưa có giao dịch thanh toán." />
          ) : (
            (stripe?.payments ?? []).map((payment) => (
              <article key={payment.paymentIntentId} className="py-3.5 first:pt-0 last:pb-0 space-y-2 text-xs">
                <div className="flex flex-wrap items-start justify-between gap-2">
                  <div className="font-mono font-semibold text-slate-900 break-all min-w-0">{payment.paymentIntentId}</div>
                  <StatusBadge tone="neutral" className="shrink-0 rounded px-2 font-medium">{payment.status}</StatusBadge>
                </div>
                <div className="flex flex-wrap items-center justify-between gap-2 text-slate-600">
                  <span className="font-semibold text-slate-900">{formatCurrencyMinor(payment.amountMinor, payment.currency)}</span>
                  <span>{formatUtcTimestamp(payment.createdAt)}</span>
                </div>
                {payment.failureCode && (
                  <div className="text-red-700 break-words">Mã lỗi: {payment.failureCode}</div>
                )}
              </article>
            ))
          )}
        </div>

        {/* Desktop & Tablet table view */}
        <div className="mt-4 hidden md:block portal-table-scroll">
          <table className="w-full min-w-[680px] text-left text-sm">
            <thead>
              <tr>
                <th className="p-3">Payment ID</th>
                <th className="p-3">Trạng thái</th>
                <th className="p-3">Số tiền</th>
                <th className="p-3">Mã lỗi</th>
                <th className="p-3">Thời gian</th>
              </tr>
            </thead>
            <tbody>
              {(stripe?.payments ?? []).map((payment) => (
                <tr key={payment.paymentIntentId} className="border-t border-slate-100">
                  <td className="p-3 font-mono text-xs break-all">{payment.paymentIntentId}</td>
                  <td className="p-3">{payment.status}</td>
                  <td className="p-3 whitespace-nowrap">{formatCurrencyMinor(payment.amountMinor, payment.currency)}</td>
                  <td className="p-3 text-xs text-red-700 break-words">{payment.failureCode ?? '—'}</td>
                  <td className="p-3 text-xs text-slate-500">{formatUtcTimestamp(payment.createdAt)}</td>
                </tr>
              ))}
              {(stripe?.payments ?? []).length === 0 && (
                <tr><td colSpan={5} className="p-5 text-center text-slate-500">Chưa có giao dịch thanh toán.</td></tr>
              )}
            </tbody>
          </table>
        </div>
      </section>
    </div>
  );
}
