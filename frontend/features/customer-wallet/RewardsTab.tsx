'use client';

import { Gift, RefreshCw } from 'lucide-react';
import { formatPoints } from '@/features/customer/contracts.mjs';
import type { RewardDto } from '@/lib/customerApi';
import { RewardThumb } from './RewardThumb';
import type { BrandTheme } from './types';

export type RewardsTabProps = {
  rewards: RewardDto[];
  spendableBalance: number;
  brand: BrandTheme;
  portalLoading: boolean;
  onRefresh: () => void;
  onRedeem: (reward: RewardDto) => void;
};

export function RewardsTab({ rewards, spendableBalance, brand, portalLoading, onRefresh, onRedeem }: RewardsTabProps) {
  const { brandColor, brandContrastText } = brand;

  return (
    <section className="space-y-3">
      <div className="flex items-center justify-between px-1">
        <h2 className="text-base font-bold text-slate-900">Danh sách ưu đãi</h2>
        <button
          type="button"
          onClick={() => void onRefresh()}
          className="inline-flex items-center gap-1 text-xs font-semibold text-slate-500 hover:text-slate-800"
        >
          <RefreshCw className={`h-3.5 w-3.5 ${portalLoading ? 'animate-spin' : ''}`} />
          <span>Cập nhật</span>
        </button>
      </div>

      {rewards.length === 0 ? (
        <div className="rounded-3xl border border-slate-200/80 bg-white p-8 text-center">
          <Gift className="mx-auto h-9 w-9 text-slate-300" />
          <p className="mt-3 text-sm font-semibold text-slate-700">Chưa có ưu đãi nào đang mở</p>
          <p className="mt-1 text-xs text-slate-500">Hãy tích lũy thêm điểm và quay lại sau nhé!</p>
        </div>
      ) : (
        <div className="space-y-3">
          {rewards.map((reward) => {
            const outOfStock = reward.stockRemaining !== null && reward.stockRemaining <= 0;
            const notEnoughPoints = spendableBalance < reward.pointsCost;
            const disabled = !reward.active || outOfStock || notEnoughPoints;

            return (
              <article key={reward.id} className="rounded-3xl border border-slate-200/80 bg-white p-4 shadow-xs">
                <div className="flex items-start gap-3.5">
                  <RewardThumb imageUrl={reward.imageUrl} title={reward.title} brandColor={brandColor} />
                  <div className="min-w-0 flex-1">
                    <h3 className="text-sm font-bold leading-snug text-slate-900 break-words">{reward.title}</h3>
                    {reward.description && (
                      <p className="mt-1 text-xs leading-relaxed text-slate-500 break-words">{reward.description}</p>
                    )}
                    <div className="mt-2 flex flex-wrap items-center gap-2 text-[11px]">
                      <span
                        className="rounded-full px-2.5 py-0.5 font-bold"
                        style={{ backgroundColor: `${brandColor}15`, color: brandColor }}
                      >
                        {formatPoints(reward.pointsCost)} điểm
                      </span>
                      <span className="text-slate-500">Hạn dùng {reward.voucherExpiryDays} ngày</span>
                      {reward.stockRemaining !== null && (
                        <span className={outOfStock ? 'font-semibold text-rose-600' : 'text-slate-500'}>
                          {outOfStock ? 'Đã hết lượt' : `Còn ${reward.stockRemaining} lượt`}
                        </span>
                      )}
                    </div>
                  </div>
                </div>

                <div className="mt-3.5 flex items-center justify-end border-t border-slate-100 pt-3">
                  <button
                    type="button"
                    disabled={disabled}
                    onClick={() => onRedeem(reward)}
                    className="inline-flex h-10 w-full items-center justify-center rounded-xl px-4 text-xs font-semibold transition disabled:bg-slate-100 disabled:text-slate-400"
                    style={disabled ? undefined : { backgroundColor: brandColor, color: brandContrastText }}
                  >
                    {outOfStock
                      ? 'Đã hết lượt đổi'
                      : notEnoughPoints
                        ? `Cần thêm ${formatPoints(reward.pointsCost - spendableBalance)} điểm`
                        : 'Đổi ưu đãi ngay'}
                  </button>
                </div>
              </article>
            );
          })}
        </div>
      )}
    </section>
  );
}
