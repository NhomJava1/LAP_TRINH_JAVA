'use client';

import { Check, Copy, Sparkles, X } from 'lucide-react';
import { QrCodeSvg } from '@/components/QrCodeSvg';
import { formatDateTimeVi, mapVoucherStatusBadge } from '@/features/customer/contracts.mjs';
import type { VoucherDto } from '@/lib/customerApi';
import type { BrandTheme } from './types';

export type VoucherDetailModalProps = {
  voucher: VoucherDto;
  justRedeemed: boolean;
  copiedCode: boolean;
  brand: BrandTheme;
  nowMs: number;
  onClose: () => void;
  onCopyCode: (code: string) => Promise<void>;
};

export function VoucherDetailModal({
  voucher, justRedeemed, copiedCode, brand, nowMs, onClose, onCopyCode,
}: VoucherDetailModalProps) {
  const { brandColor, brandContrastText } = brand;
  const badge = mapVoucherStatusBadge(voucher.status, voucher.expiresAt, nowMs);
  const isActive = badge.status === 'ACTIVE';

  return (
    <div
      role="dialog"
      aria-modal="true"
      aria-labelledby="voucher-modal-title"
      className="fixed inset-0 z-50 flex items-end justify-center bg-slate-900/60 backdrop-blur-xs sm:items-center sm:p-4"
    >
      <div className="max-h-[92dvh] w-full max-w-md overflow-y-auto rounded-t-3xl bg-white p-5 shadow-xl sm:rounded-3xl">
        <div className="flex items-start justify-between gap-3">
          <div className="min-w-0">
            {justRedeemed && (
              <p className="mb-1 inline-flex items-center gap-1 rounded-full bg-emerald-50 px-2.5 py-0.5 text-[11px] font-semibold text-emerald-700">
                <Sparkles className="h-3 w-3" />
                Đổi ưu đãi thành công!
              </p>
            )}
            <h2 id="voucher-modal-title" className="text-base font-bold text-slate-900 break-words">
              {voucher.rewardTitle}
            </h2>
          </div>
          <button
            type="button"
            onClick={onClose}
            aria-label="Đóng"
            className="flex h-8 w-8 shrink-0 items-center justify-center rounded-full bg-slate-100 text-slate-600"
          >
            <X className="h-4 w-4" />
          </button>
        </div>

        <div className="mt-4 flex flex-col items-center rounded-3xl border border-slate-200/80 bg-slate-50/70 p-5 text-center">
          <div className={isActive ? '' : 'opacity-45 grayscale'}>
            <QrCodeSvg
              value={voucher.code}
              size={212}
              label={`Mã voucher ${voucher.code}`}
            />
          </div>

          <div className="mt-4 flex items-center justify-center gap-2">
            <span className="font-mono text-xl font-extrabold tracking-widest text-slate-900">{voucher.code}</span>
            <button
              type="button"
              onClick={() => void onCopyCode(voucher.code)}
              aria-label="Sao chép mã voucher"
              className="inline-flex h-8 items-center gap-1 rounded-lg border border-slate-200 bg-white px-2.5 text-xs font-semibold text-slate-700"
            >
              {copiedCode ? (
                <>
                  <Check className="h-3.5 w-3.5 text-emerald-600" />
                  <span>Đã chép</span>
                </>
              ) : (
                <>
                  <Copy className="h-3.5 w-3.5" />
                  <span>Chép</span>
                </>
              )}
            </button>
          </div>

          <p className="mt-2 text-xs text-slate-500">
            {isActive
              ? 'Đưa mã QR hoặc mã chữ này cho thu ngân để sử dụng ưu đãi (dùng 1 lần).'
              : `Trạng thái: ${badge.label}`}
          </p>

          {voucher.expiresAt && (
            <p className="mt-1 text-[11px] font-medium text-slate-500">
              Hạn sử dụng: {formatDateTimeVi(voucher.expiresAt)}
            </p>
          )}
        </div>

        <button
          type="button"
          onClick={onClose}
          className="mt-4 h-11 w-full rounded-2xl text-sm font-semibold"
          style={{ backgroundColor: brandColor, color: brandContrastText }}
        >
          Đóng
        </button>
      </div>
    </div>
  );
}
