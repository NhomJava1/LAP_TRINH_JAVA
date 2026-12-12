'use client';

import { ArrowDownLeft, ArrowUpRight, History, QrCode, Ticket } from 'lucide-react';
import {
  formatDateTimeVi,
  formatDateVi,
  formatTransactionPoints,
  formatVnd,
  mapTransactionLabel,
  mapVoucherStatusBadge,
} from '@/features/customer/contracts.mjs';
import type { CustomerTransactionDto, VoucherDto } from '@/lib/customerApi';
import type { BrandTheme, VoucherSubTab } from './types';

export type VouchersHistoryTabProps = {
  voucherSubTab: VoucherSubTab;
  onVoucherSubTabChange: (tab: VoucherSubTab) => void;
  vouchers: VoucherDto[];
  transactions: CustomerTransactionDto[];
  nowMs: number;
  brand: BrandTheme;
  onSelectVoucher: (voucher: VoucherDto) => void;
  onBrowseRewards: () => void;
};

export function VouchersHistoryTab({
  voucherSubTab, onVoucherSubTabChange, vouchers, transactions, nowMs, brand, onSelectVoucher, onBrowseRewards,
}: VouchersHistoryTabProps) {
  const { brandColor, brandContrastText } = brand;

  return (
    <section className="space-y-3">
      <div className="grid grid-cols-2 gap-1.5 rounded-2xl bg-slate-200/70 p-1">
        <button
          type="button"
          onClick={() => onVoucherSubTabChange('vouchers')}
          className={`flex h-9 items-center justify-center gap-1.5 rounded-xl text-xs font-semibold transition ${
            voucherSubTab === 'vouchers' ? 'bg-white text-slate-900 shadow-xs' : 'text-slate-600'
          }`}
        >
          <Ticket className="h-3.5 w-3.5" />
          <span>Voucher ({vouchers.length})</span>
        </button>
        <button
          type="button"
          onClick={() => onVoucherSubTabChange('history')}
          className={`flex h-9 items-center justify-center gap-1.5 rounded-xl text-xs font-semibold transition ${
            voucherSubTab === 'history' ? 'bg-white text-slate-900 shadow-xs' : 'text-slate-600'
          }`}
        >
          <History className="h-3.5 w-3.5" />
          <span>Lịch sử ({transactions.length})</span>
        </button>
      </div>

      {voucherSubTab === 'vouchers' ? (
        vouchers.length === 0 ? (
          <div className="rounded-3xl border border-slate-200/80 bg-white p-8 text-center">
            <Ticket className="mx-auto h-9 w-9 text-slate-300" />
            <p className="mt-3 text-sm font-semibold text-slate-700">Bạn chưa có voucher nào</p>
            <p className="mt-1 text-xs text-slate-500">Chuyển sang mục Đổi quà để dùng điểm nhận ưu đãi.</p>
            <button
              type="button"
              onClick={onBrowseRewards}
              className="mt-4 inline-flex h-10 items-center justify-center rounded-xl px-4 text-xs font-semibold"
              style={{ backgroundColor: brandColor, color: brandContrastText }}
            >
              Khám phá ưu đãi
            </button>
          </div>
        ) : (
          <div className="space-y-2.5">
            {vouchers.map((voucher) => {
              const badge = mapVoucherStatusBadge(voucher.status, voucher.expiresAt, nowMs);
              const badgeClass =
                badge.tone === 'success'
                  ? 'bg-emerald-50 text-emerald-700 border-emerald-200'
                  : badge.tone === 'danger'
                    ? 'bg-rose-50 text-rose-700 border-rose-200'
                    : 'bg-slate-100 text-slate-600 border-slate-200';

              return (
                <button
                  key={voucher.id}
                  type="button"
                  onClick={() => onSelectVoucher(voucher)}
                  className="flex w-full items-center justify-between gap-3 rounded-3xl border border-slate-200/80 bg-white p-4 text-left shadow-xs transition hover:border-slate-300"
                >
                  <div className="min-w-0 flex-1">
                    <div className="flex flex-wrap items-center gap-2">
                      <span className={`inline-flex rounded-full border px-2 py-0.5 text-[11px] font-semibold ${badgeClass}`}>
                        {badge.label}
                      </span>
                      {voucher.expiresAt && (
                        <span className="text-[11px] text-slate-500">HSD: {formatDateVi(voucher.expiresAt)}</span>
                      )}
                    </div>
                    <p className="mt-1.5 truncate text-sm font-bold text-slate-900">{voucher.rewardTitle}</p>
                    <p className="mt-0.5 font-mono text-xs font-semibold tracking-wider text-slate-600">{voucher.code}</p>
                  </div>
                  <div className="flex h-10 w-10 shrink-0 items-center justify-center rounded-2xl bg-slate-50 text-slate-700">
                    <QrCode className="h-5 w-5" />
                  </div>
                </button>
              );
            })}
          </div>
        )
      ) : transactions.length === 0 ? (
        <div className="rounded-3xl border border-slate-200/80 bg-white p-8 text-center">
          <History className="mx-auto h-9 w-9 text-slate-300" />
          <p className="mt-3 text-sm font-semibold text-slate-700">Chưa có giao dịch điểm nào</p>
          <p className="mt-1 text-xs text-slate-500">Lịch sử tích điểm và đổi ưu đãi sẽ hiển thị tại đây.</p>
        </div>
      ) : (
        <div className="divide-y divide-slate-100 rounded-3xl border border-slate-200/80 bg-white shadow-xs">
          {transactions.map((tx) => {
            const isIssue = String(tx.type).toUpperCase() === 'ISSUE';
            const label = mapTransactionLabel(tx);
            const signedPoints = formatTransactionPoints(tx);

            return (
              <div key={tx.transactionId} className="flex items-center justify-between gap-3 px-4 py-3.5">
                <div className="flex min-w-0 flex-1 items-center gap-3">
                  <div
                    className={`flex h-9 w-9 shrink-0 items-center justify-center rounded-xl ${
                      isIssue ? 'bg-emerald-50 text-emerald-600' : 'bg-amber-50 text-amber-600'
                    }`}
                  >
                    {isIssue ? <ArrowDownLeft className="h-4 w-4" /> : <ArrowUpRight className="h-4 w-4" />}
                  </div>
                  <div className="min-w-0 flex-1">
                    <p className="truncate text-sm font-semibold text-slate-900">{label}</p>
                    <p className="truncate text-[11px] text-slate-500">
                      {formatDateTimeVi(tx.createdAt)}
                      {tx.amountVnd ? ` · Hóa đơn ${formatVnd(tx.amountVnd)}` : ''}
                    </p>
                  </div>
                </div>
                <div className="shrink-0 text-right">
                  <p className={`text-sm font-bold tabular-nums ${isIssue ? 'text-emerald-600' : 'text-slate-800'}`}>
                    {signedPoints} điểm
                  </p>
                </div>
              </div>
            );
          })}
        </div>
      )}
    </section>
  );
}
