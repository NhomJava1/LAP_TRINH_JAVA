'use client';

import { AlertCircle, Clock, RefreshCw, ShieldCheck } from 'lucide-react';
import { QrCodeSvg } from '@/components/QrCodeSvg';
import { formatCountdown, formatVnd, formatPoints } from '@/features/customer/contracts.mjs';
import type { ConsumerRuleDto, CustomerWalletDto, DynamicQrResponseDto } from '@/lib/customerApi';
import type { BrandTheme } from './types';

export type MemberCardTabProps = {
  wallet: CustomerWalletDto | null;
  rules: ConsumerRuleDto | null;
  brand: BrandTheme;
  qrData: DynamicQrResponseDto | null;
  qrRemainingSeconds: number;
  qrLoading: boolean;
  qrError: string | null;
  onRefreshQr: () => void;
};

export function MemberCardTab({
  wallet, rules, brand, qrData, qrRemainingSeconds, qrLoading, qrError, onRefreshQr,
}: MemberCardTabProps) {
  const { brandColor } = brand;

  return (
    <section className="rounded-3xl border border-slate-200/80 bg-white p-5 shadow-xs">
      <div className="text-center">
        <div className="inline-flex items-center gap-1.5 rounded-full bg-slate-100 px-3 py-1 text-xs font-semibold text-slate-700">
          <ShieldCheck className="h-3.5 w-3.5 text-emerald-600" />
          <span>Mã thẻ thành viên bảo mật</span>
        </div>
        <h2 className="mt-2.5 text-base font-bold text-slate-900">Đưa mã QR cho thu ngân</h2>
        <p className="mt-1 text-xs text-slate-500">Dùng để tích điểm hoặc xác nhận thành viên tại quầy</p>
      </div>

      <div className="mt-4 flex flex-col items-center">
        {qrError ? (
          <div className="flex h-[216px] w-[216px] flex-col items-center justify-center rounded-2xl border border-rose-200 bg-rose-50 p-4 text-center">
            <AlertCircle className="h-6 w-6 text-rose-600" />
            <p className="mt-2 text-xs text-rose-800">{qrError}</p>
            <button
              type="button"
              onClick={() => void onRefreshQr()}
              className="mt-3 inline-flex items-center gap-1.5 rounded-xl bg-rose-600 px-3 py-1.5 text-xs font-semibold text-white"
            >
              <RefreshCw className="h-3.5 w-3.5" />
              Tạo lại mã
            </button>
          </div>
        ) : (
          <div className="relative flex items-center justify-center rounded-2xl border border-slate-200/80 bg-white p-2 shadow-xs">
            <QrCodeSvg
              value={qrData?.qrToken || ''}
              size={208}
              label="Mã QR thành viên động"
            />
          </div>
        )}

        <div className="mt-4 flex w-full max-w-[260px] items-center justify-between gap-2 rounded-2xl bg-slate-50 px-3.5 py-2.5 text-xs">
          <span className="flex items-center gap-1.5 font-medium text-slate-600">
            <Clock className="h-3.5 w-3.5 text-slate-500" />
            <span>Tự làm mới sau</span>
          </span>
          <span
            className="font-mono text-sm font-bold tabular-nums"
            style={{ color: qrRemainingSeconds <= 10 ? '#dc2626' : brandColor }}
          >
            {formatCountdown(qrRemainingSeconds)}
          </span>
        </div>

        <button
          type="button"
          disabled={qrLoading}
          onClick={() => void onRefreshQr()}
          className="mt-3 inline-flex h-10 items-center justify-center gap-1.5 rounded-xl border border-slate-200 bg-white px-4 text-xs font-semibold text-slate-700 transition hover:bg-slate-50 disabled:opacity-60"
        >
          <RefreshCw className={`h-3.5 w-3.5 ${qrLoading ? 'animate-spin' : ''}`} />
          <span>{qrLoading ? 'Đang tạo mã mới...' : 'Làm mới mã ngay'}</span>
        </button>
      </div>

      {rules && (
        <div className="mt-5 grid grid-cols-2 gap-2 border-t border-slate-100 pt-4 text-xs text-slate-600">
          <div className="rounded-xl bg-slate-50 p-2.5">
            <p className="text-[11px] text-slate-500">Tỷ lệ tích điểm</p>
            <p className="mt-0.5 font-semibold text-slate-900">1đ / {formatVnd(rules.earnVndPerPoint)}</p>
          </div>
          <div className="rounded-xl bg-slate-50 p-2.5">
            <p className="text-[11px] text-slate-500">Tổng điểm tích lũy</p>
            <p className="mt-0.5 font-semibold text-slate-900">{formatPoints(wallet?.lifetimeEarnedPoints ?? 0)} điểm</p>
          </div>
        </div>
      )}
    </section>
  );
}
