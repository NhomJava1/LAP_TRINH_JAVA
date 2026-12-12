'use client';

import Link from 'next/link';
import { FormEvent, useState } from 'react';
import { Camera } from 'lucide-react';
import { FeedbackBanner } from '@/components/FeedbackBanner';
import { PageHeader } from '@/components/PageHeader';
import { QrScannerModal } from '@/components/QrScannerModal';
import { extractOpqrToken } from '@/features/rewards/contracts.mjs';
import { ApiError, apiFetch } from '@/lib/api';
import { formatNumber } from '@/lib/formatters';
import { isDefinitiveRejection, planSubmission } from '@/features/credits/pendingOperation.mjs';
import { useAuthStore } from '@/store/autoStore';
import { toast } from '@/store/toastStore';

type TransactionKind = 'issue' | 'redeem';

interface TransactionResult {
  transactionId?: string;
  customerId?: string;
  orderId?: string;
  pointsIssued?: number;
  pointsRedeemed?: number;
  balance?: number;
  remainingBalance?: number;
  settlementStatus?: string;
  settlementMode?: string;
  txDigest?: string | null;
  status?: string;
  alertId?: string;
  heldTransactionId?: string;
  message?: string;
}

interface PendingTransaction {
  kind: TransactionKind;
  customerId: string;
  orderId: string;
  value: number;
  idempotencyKey: string;
}

interface VerifiedMember {
  valid: boolean;
  customerId: string;
  phone: string | null;
  displayName: string | null;
  balance: number | null;
  tier: string | null;
  lifetimeEarnedPoints: number | null;
}

export default function MerchantTransactionsPage() {
  const role = useAuthStore((state) => state.role);
  const tenantStatus = useAuthStore((state) => state.tenantStatus);
  const [kind, setKind] = useState<TransactionKind>('issue');
  const [customerId, setCustomerId] = useState('');
  const [orderId, setOrderId] = useState('');
  const [value, setValue] = useState('');
  const [pending, setPending] = useState<PendingTransaction | null>(null);
  const [result, setResult] = useState<TransactionResult | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [submitting, setSubmitting] = useState(false);
  const [qrToken, setQrToken] = useState('');
  const [scannerOpen, setScannerOpen] = useState(false);
  const [verifying, setVerifying] = useState(false);
  const [verified, setVerified] = useState<VerifiedMember | null>(null);
  const [verifyError, setVerifyError] = useState<string | null>(null);

  const isOwner = role === 'MERCHANT';
  const canTransact = isOwner && tenantStatus === 'APPROVED';

  const verifyTokenValue = async (rawToken: string) => {
    setVerifyError(null);
    setVerified(null);
    const extracted = extractOpqrToken(rawToken);
    if (!extracted.ok) {
      setVerifyError(extracted.error ?? 'Nhập hoặc quét mã QR thành viên (OPQR1...).');
      return;
    }
    setVerifying(true);
    try {
      const member = await apiFetch<VerifiedMember>('/api/portal/customer-qr/verify', {
        method: 'POST',
        body: JSON.stringify({ qrToken: extracted.value }),
      });
      setVerified(member);
      setCustomerId(member.customerId);
      setQrToken('');
    } catch (requestError) {
      setVerifyError(requestError instanceof Error
        ? requestError.message
        : 'Không xác minh được mã QR thành viên.');
    } finally {
      setVerifying(false);
    }
  };

  const verifyMemberQr = async (event: FormEvent<HTMLFormElement>) => {
    event.preventDefault();
    await verifyTokenValue(qrToken);
  };

  const sendTransaction = async (transaction: PendingTransaction) => {
    setSubmitting(true);
    setError(null);
    setResult(null);

    const path = `/api/portal/transactions/${transaction.kind}`;
    const body = transaction.kind === 'issue'
      ? {
          customerId: transaction.customerId,
          orderId: transaction.orderId,
          amountVnd: transaction.value,
        }
      : {
          customerId: transaction.customerId,
          orderId: transaction.orderId,
          pointsToRedeem: transaction.value,
        };

    try {
      const response = await apiFetch<TransactionResult>(path, {
        method: 'POST',
        headers: { 'Idempotency-Key': transaction.idempotencyKey },
        body: JSON.stringify(body),
      });
      setResult(response);
      setPending(null);
      setOrderId('');
      setValue('');
      const pts = response.pointsIssued ?? response.pointsRedeemed ?? 0;
      if (response.status === 'HELD') {
        toast.warning(`Giao dịch đang bị tạm giữ để kiểm tra an toàn (${formatNumber(pts)} điểm).`);
      } else {
        toast.success(
          transaction.kind === 'issue'
            ? `Đã cấp ${formatNumber(pts)} điểm thành công.`
            : `Đã đổi ${formatNumber(pts)} điểm thành công.`,
        );
      }
    } catch (requestError) {
      const status = requestError instanceof ApiError ? requestError.status : undefined;
      if (isDefinitiveRejection(status)) {
        setPending(null);
        setError(requestError instanceof Error
          ? requestError.message
          : 'Giao dịch bị từ chối. Vui lòng kiểm tra dữ liệu và thử lại.');
      } else {
        setPending(transaction);
        setError(requestError instanceof Error
          ? `${requestError.message} — Kết quả chưa được xác nhận; hãy gửi lại đúng yêu cầu đang chờ hoặc kiểm tra lịch sử giao dịch.`
          : 'Không thể xác nhận kết quả giao dịch. Hãy gửi lại đúng yêu cầu đang chờ.');
      }
    } finally {
      setSubmitting(false);
    }
  };

  const handleSubmit = (event: FormEvent<HTMLFormElement>) => {
    event.preventDefault();
    if (submitting) return;

    try {
      const plan = planSubmission({
        existing: pending,
        form: { kind, customerId, orderId, value },
      });
      const transaction = plan.request as PendingTransaction;
      setPending(transaction);
      void sendTransaction(transaction);
    } catch {
      setError(kind === 'issue'
        ? 'Số tiền VND phải là số nguyên dương.'
        : 'Số điểm phải là số nguyên dương.');
    }
  };

  const abandonPending = () => {
    const confirmed = window.confirm(
      'Yêu cầu trước có thể đã được ghi nhận. Hủy và tạo yêu cầu mới sẽ dùng khóa chống trùng khác, vì vậy hãy kiểm tra lịch sử giao dịch trước.',
    );
    if (!confirmed) return;
    setPending(null);
    setError(null);
  };

  const amountLabel = kind === 'issue' ? 'Số tiền đơn hàng (VND)' : 'Số điểm cần đổi';
  const amountPlaceholder = kind === 'issue' ? '100000' : '30';
  const points = result?.pointsIssued ?? result?.pointsRedeemed;
  const balance = result?.balance ?? result?.remainingBalance;

  return (
    <div className="mx-auto max-w-4xl space-y-6">
      <PageHeader
        eyebrow={<p className="text-sm font-medium text-teal-700">Cổng cửa hàng</p>}
        title="Tích & đổi điểm cho khách hàng"
        subtitle="Nhập mã khách hàng (hoặc số điện thoại) và giá trị hóa đơn để cấp điểm thưởng hoặc đổi điểm giảm giá ngay tại quầy."
        titleClassName="mt-1 text-2xl font-bold text-slate-900"
        subtitleClassName="mt-2 text-sm text-slate-600"
      />

      {!isOwner && (
        <div role="alert" className="rounded-lg border border-amber-200 bg-amber-50 p-4 text-sm text-amber-900">
          Tài khoản Staff chỉ có quyền xem. Merchant owner mới có thể tạo giao dịch.
        </div>
      )}
      {isOwner && !canTransact && (
        <div role="alert" className="rounded-lg border border-amber-200 bg-amber-50 p-4 text-sm text-amber-900">
          Tenant cần được Admin duyệt trước khi tạo giao dịch.
        </div>
      )}

      <section className="min-w-0 rounded-xl border border-slate-200 bg-white p-5 shadow-sm sm:p-6">
        <h2 className="text-lg font-bold text-slate-900">Xác minh mã QR Thành viên (OPQR1)</h2>
        <p className="mt-1 text-sm text-slate-600">
          Quét mã QR động của khách (hết hạn sau 60 giây) để điền nhanh mã khách hàng mà không cần gõ tay.
        </p>

        <form onSubmit={verifyMemberQr} className="mt-4 flex min-w-0 flex-col gap-2 sm:flex-row">
          <label className="sr-only" htmlFor="member-qr-token">Mã QR thành viên</label>
          <input
            id="member-qr-token"
            value={qrToken}
            onChange={(event) => setQrToken(event.target.value)}
            placeholder="OPQR1.eyJ0ZW5hbnRJZCI6…"
            autoComplete="off"
            spellCheck={false}
            className="w-full min-w-0 rounded-lg border border-slate-300 px-3 py-2.5 text-sm outline-none focus:border-teal-600 focus:ring-2 focus:ring-teal-100"
          />
          <button
            type="submit"
            disabled={verifying}
            className="shrink-0 rounded-lg bg-slate-900 px-4 py-2.5 text-sm font-semibold text-white transition hover:bg-slate-800 disabled:cursor-not-allowed disabled:opacity-50"
          >
            {verifying ? 'Đang xác minh…' : 'Xác minh QR'}
          </button>
          <button
            type="button"
            disabled={verifying}
            onClick={() => setScannerOpen(true)}
            className="inline-flex shrink-0 items-center justify-center gap-1.5 rounded-lg border border-teal-700 bg-teal-50 px-4 py-2.5 text-sm font-semibold text-teal-800 transition hover:bg-teal-100 disabled:cursor-not-allowed disabled:opacity-50"
          >
            <Camera className="h-4 w-4" />
            <span>Quét QR Camera</span>
          </button>
        </form>

        <QrScannerModal
          open={scannerOpen}
          title="Quét QR Thành viên (OPQR1)"
          hint="Đưa mã QR động trên màn hình điện thoại khách hàng vào khung quét."
          onDetected={(raw) => {
            setQrToken(raw);
            void verifyTokenValue(raw);
          }}
          onClose={() => setScannerOpen(false)}
        />

        <FeedbackBanner tone="error" message={verifyError} onDismiss={() => setVerifyError(null)} className="mt-3" />

        {verified && (
          <div role="status" aria-live="polite" className="mt-4 min-w-0 rounded-lg border border-emerald-200 bg-emerald-50 p-4">
            <p className="text-sm font-semibold text-emerald-900">Đã xác minh thành viên — mã khách hàng đã được điền tự động.</p>
            <dl className="mt-3 grid gap-3 text-sm sm:grid-cols-2 lg:grid-cols-3">
              <div className="min-w-0"><dt className="text-emerald-800">Tên hiển thị</dt><dd className="mt-0.5 break-words font-medium text-emerald-950">{verified.displayName ?? '—'}</dd></div>
              <div className="min-w-0"><dt className="text-emerald-800">Số điện thoại</dt><dd className="mt-0.5 break-words font-medium text-emerald-950">{verified.phone ?? '—'}</dd></div>
              <div className="min-w-0"><dt className="text-emerald-800">Mã khách hàng</dt><dd className="mt-0.5 break-all font-mono text-emerald-950">{verified.customerId}</dd></div>
              <div className="min-w-0"><dt className="text-emerald-800">Số dư điểm</dt><dd className="mt-0.5 font-semibold text-emerald-950">{formatNumber(verified.balance, '—')}</dd></div>
              <div className="min-w-0"><dt className="text-emerald-800">Hạng</dt><dd className="mt-0.5 font-semibold text-emerald-950">{verified.tier ?? '—'}</dd></div>
              <div className="min-w-0"><dt className="text-emerald-800">Tổng điểm đã tích</dt><dd className="mt-0.5 font-semibold text-emerald-950">{formatNumber(verified.lifetimeEarnedPoints, '—')}</dd></div>
            </dl>
          </div>
        )}
      </section>

      <section className="rounded-xl border border-slate-200 bg-white p-5 shadow-sm sm:p-6">
        <div className="mb-5 flex flex-wrap gap-2" role="tablist" aria-label="Loại giao dịch">
          <button
            type="button"
            role="tab"
            aria-selected={kind === 'issue'}
            disabled={!canTransact || submitting || pending !== null}
            onClick={() => { setKind('issue'); setError(null); setResult(null); }}
            className={`rounded-lg px-4 py-2 text-sm font-semibold disabled:cursor-not-allowed disabled:opacity-50 ${kind === 'issue' ? 'bg-teal-700 text-white' : 'bg-slate-100 text-slate-700 hover:bg-slate-200'}`}
          >
            Cấp điểm
          </button>
          <button
            type="button"
            role="tab"
            aria-selected={kind === 'redeem'}
            disabled={!canTransact || submitting || pending !== null}
            onClick={() => { setKind('redeem'); setError(null); setResult(null); }}
            className={`rounded-lg px-4 py-2 text-sm font-semibold disabled:cursor-not-allowed disabled:opacity-50 ${kind === 'redeem' ? 'bg-teal-700 text-white' : 'bg-slate-100 text-slate-700 hover:bg-slate-200'}`}
          >
            Đổi điểm
          </button>
        </div>

        {pending && (
          <div className="mb-5 min-w-0 rounded-lg border border-amber-200 bg-amber-50 p-4 text-sm text-amber-950">
            <p className="font-semibold">Yêu cầu trước chưa xác nhận được kết quả.</p>
            <p className="mt-1 break-words">Gửi lại sẽ dùng cùng khóa idempotency để tránh ghi trùng giao dịch.</p>
            <button
              type="button"
              onClick={abandonPending}
              className="mt-3 text-sm font-semibold underline underline-offset-2"
            >
              Bỏ yêu cầu đang chờ
            </button>
          </div>
        )}

        <form onSubmit={handleSubmit} className="space-y-4">
          <fieldset disabled={!canTransact || submitting || pending !== null} className="space-y-4 disabled:opacity-70">
            <label className="block space-y-1.5">
              <span className="text-sm font-medium text-slate-700">Mã khách hàng / Số điện thoại</span>
              <input
                required
                value={pending?.customerId ?? customerId}
                onChange={(event) => setCustomerId(event.target.value)}
                placeholder="VD: 0901234567 hoặc CUST-001"
                autoComplete="off"
                className="w-full rounded-lg border border-slate-300 px-3 py-2.5 text-sm outline-none focus:border-teal-600 focus:ring-2 focus:ring-teal-100"
              />
            </label>

            <div className="space-y-1.5">
              <div className="flex items-center justify-between gap-2">
                <label htmlFor="tx-order-id" className="text-sm font-medium text-slate-700">
                  Mã hóa đơn / Giao dịch
                </label>
                <button
                  type="button"
                  onClick={() => {
                    const now = new Date();
                    const ymd = `${now.getFullYear()}${String(now.getMonth() + 1).padStart(2, '0')}${String(now.getDate()).padStart(2, '0')}`;
                    const suffix = String(Math.floor(1000 + Math.random() * 9000));
                    setOrderId(`HD-${ymd}-${suffix}`);
                  }}
                  className="text-xs font-semibold text-teal-700 hover:underline disabled:opacity-50"
                >
                  Tự tạo mã hóa đơn
                </button>
              </div>
              <input
                id="tx-order-id"
                required
                value={pending?.orderId ?? orderId}
                onChange={(event) => setOrderId(event.target.value)}
                placeholder="VD: HD-2026-001 (hoặc bấm Tự tạo mã)"
                autoComplete="off"
                className="w-full rounded-lg border border-slate-300 px-3 py-2.5 text-sm outline-none focus:border-teal-600 focus:ring-2 focus:ring-teal-100"
              />
            </div>

            <label className="block space-y-1.5">
              <span className="text-sm font-medium text-slate-700">{amountLabel}</span>
              <input
                required
                type="number"
                min="1"
                step="1"
                inputMode="numeric"
                value={pending?.value ?? value}
                onChange={(event) => setValue(event.target.value)}
                placeholder={amountPlaceholder}
                className="w-full rounded-lg border border-slate-300 px-3 py-2.5 text-sm outline-none focus:border-teal-600 focus:ring-2 focus:ring-teal-100"
              />
            </label>
          </fieldset>

          <FeedbackBanner tone="error" message={error} onDismiss={() => setError(null)} />

          <button
            type="submit"
            disabled={!canTransact || submitting}
            className="w-full rounded-lg bg-teal-700 px-4 py-3 text-sm font-semibold text-white transition hover:bg-teal-800 disabled:cursor-not-allowed disabled:opacity-50 sm:w-auto"
          >
            {submitting ? 'Đang gửi…' : pending ? 'Gửi lại đúng yêu cầu' : kind === 'issue' ? 'Cấp điểm' : 'Đổi điểm'}
          </button>
        </form>
      </section>

      {result && result.status === 'HELD' && (
        <section aria-live="polite" className="min-w-0 rounded-xl border border-amber-300 bg-amber-50 p-5 text-amber-950 sm:p-6">
          <h2 className="text-lg font-bold">Giao dịch đang bị tạm giữ để rà soát (HELD)</h2>
          <p className="mt-2 text-sm text-amber-900 break-words">
            {result.message || 'Hệ thống phát hiện vượt ngưỡng an toàn và đã tạm giữ giao dịch trước khi ghi sổ cái.'}
          </p>
          <dl className="mt-4 grid gap-3 text-sm sm:grid-cols-2">
            <div className="min-w-0"><dt className="text-amber-800">Held Transaction ID</dt><dd className="mt-1 break-all font-mono">{result.heldTransactionId ?? '—'}</dd></div>
            <div className="min-w-0"><dt className="text-amber-800">Alert ID</dt><dd className="mt-1 break-all font-mono">{result.alertId ?? '—'}</dd></div>
            <div className="min-w-0"><dt className="text-amber-800">Customer</dt><dd className="mt-1 break-all font-medium">{result.customerId ?? '—'}</dd></div>
            <div className="min-w-0"><dt className="text-amber-800">Trạng thái</dt><dd className="mt-1 font-semibold">HELD</dd></div>
          </dl>
          <Link href="/merchant/analytics" className="mt-4 inline-block text-sm font-semibold text-amber-900 underline underline-offset-2">
            Mở Phân tích &amp; Cảnh báo để xử lý (Release / Reject)
          </Link>
        </section>
      )}

      {result && result.status !== 'HELD' && (
        <section aria-live="polite" className="min-w-0 rounded-xl border border-emerald-200 bg-emerald-50 p-5 text-emerald-950 sm:p-6">
          <h2 className="text-lg font-bold">Đã ghi nhận giao dịch</h2>
          <dl className="mt-4 grid gap-3 text-sm sm:grid-cols-2">
            <div className="min-w-0"><dt className="text-emerald-800">Transaction ID</dt><dd className="mt-1 break-all font-mono">{result.transactionId}</dd></div>
            <div className="min-w-0"><dt className="text-emerald-800">Customer</dt><dd className="mt-1 break-all font-medium">{result.customerId}</dd></div>
            <div className="min-w-0"><dt className="text-emerald-800">Điểm giao dịch</dt><dd className="mt-1 font-semibold">{formatNumber(points, '—')}</dd></div>
            <div className="min-w-0"><dt className="text-emerald-800">Số dư sau giao dịch</dt><dd className="mt-1 font-semibold">{formatNumber(balance, '—')}</dd></div>
            <div className="min-w-0"><dt className="text-emerald-800">Settlement</dt><dd className="mt-1 font-semibold">{result.settlementStatus ?? 'PENDING'}</dd></div>
            <div className="min-w-0"><dt className="text-emerald-800">Mode</dt><dd className="mt-1 font-semibold">{result.settlementMode ?? 'LIVE'}</dd></div>
          </dl>
          <p className="mt-4 text-sm text-emerald-900">
            Trạng thái on-chain và digest sẽ xuất hiện trong lịch sử khi Signer hoàn tất settlement.
          </p>
          <Link href="/merchant/history" className="mt-4 inline-block text-sm font-semibold text-teal-800 underline underline-offset-2">
            Mở lịch sử giao dịch
          </Link>
        </section>
      )}

      <p className="text-xs leading-5 text-slate-500">
        Giao dịch đã ghi vào sổ cái sẽ không tự mất nếu settlement đang chờ. Nếu kết quả gửi không rõ, hãy dùng nút gửi lại để giữ nguyên khóa chống trùng.
      </p>
    </div>
  );
}
