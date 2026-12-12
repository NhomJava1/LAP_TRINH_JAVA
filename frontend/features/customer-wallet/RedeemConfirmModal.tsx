'use client';

import { AlertCircle, X } from 'lucide-react';
import { formatPoints } from '@/features/customer/contracts.mjs';
import type { RewardDto } from '@/lib/customerApi';
import type { BrandTheme } from './types';

export type RedeemConfirmModalProps = {
  reward: RewardDto;
  spendableBalance: number;
  brand: BrandTheme;
  busy: boolean;
  error: string | null;
  onCancel: () => void;
  onConfirm: () => Promise<void>;
};

export function RedeemConfirmModal({
  reward, spendableBalance, brand, busy, error, onCancel, onConfirm,
}: RedeemConfirmModalProps) {
  const { brandColor, brandContrastText } = brand;

  return (
    <div
      role="dialog"
      aria-modal="true"
      aria-labelledby="redeem-modal-title"
      className="fixed inset-0 z-50 flex items-end justify-center bg-slate-900/55 backdrop-blur-xs sm:items-center sm:p-4"
    >
      <div className="max-h-[90dvh] w-full max-w-md overflow-y-auto rounded-t-3xl bg-white p-5 shadow-xl sm:rounded-3xl">
        <div className="flex items-start justify-between gap-3">
          <div className="min-w-0">
            <h2 id="redeem-modal-title" className="text-base font-bold text-slate-900">
              Xác nhận đổi ưu đãi
            </h2>
            <p className="mt-1 text-xs text-slate-500">Điểm sẽ được trừ ngay và tạo mã voucher dùng 1 lần.</p>
          </div>
          <button
            type="button"
            onClick={onCancel}
            aria-label="Đóng"
            className="flex h-8 w-8 shrink-0 items-center justify-center rounded-full bg-slate-100 text-slate-600"
          >
            <X className="h-4 w-4" />
          </button>
        </div>

        <div className="mt-4 space-y-2.5 rounded-2xl bg-slate-50 p-4 text-sm">
          <div className="flex items-start justify-between gap-3">
            <span className="text-slate-500">Ưu đãi</span>
            <span className="text-right font-semibold text-slate-900 break-words">{reward.title}</span>
          </div>
          <div className="flex items-center justify-between gap-3">
            <span className="text-slate-500">Số điểm đổi</span>
            <span className="font-bold" style={{ color: brandColor }}>
              -{formatPoints(reward.pointsCost)} điểm
            </span>
          </div>
          <div className="flex items-center justify-between gap-3 border-t border-slate-200/80 pt-2">
            <span className="text-slate-500">Điểm còn lại dự kiến</span>
            <span className="font-bold text-slate-900">
              {formatPoints(Math.max(0, spendableBalance - reward.pointsCost))} điểm
            </span>
          </div>
        </div>

        {error && (
          <div
            role="alert"
            className="mt-3 flex items-start gap-2 rounded-2xl border border-rose-200 bg-rose-50 px-3.5 py-2.5 text-xs text-rose-800"
          >
            <AlertCircle className="mt-0.5 h-4 w-4 shrink-0 text-rose-600" />
            <span className="min-w-0 flex-1 break-words">{error}</span>
          </div>
        )}

        <div className="mt-5 grid grid-cols-2 gap-2.5">
          <button
            type="button"
            disabled={busy}
            onClick={onCancel}
            className="h-11 rounded-2xl border border-slate-200 bg-white text-sm font-semibold text-slate-700"
          >
            Hủy
          </button>
          <button
            type="button"
            disabled={busy}
            onClick={() => void onConfirm()}
            className="h-11 rounded-2xl text-sm font-semibold transition disabled:opacity-60"
            style={{ backgroundColor: brandColor, color: brandContrastText }}
          >
            {busy ? 'Đang xử lý...' : 'Xác nhận đổi'}
          </button>
        </div>
      </div>
    </div>
  );
}
