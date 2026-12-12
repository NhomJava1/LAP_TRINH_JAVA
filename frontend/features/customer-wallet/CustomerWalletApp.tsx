'use client';

import { useState } from 'react';
import { LogOut, QrCode, Ticket } from 'lucide-react';
import { useParams } from 'next/navigation';
import { computeTierProgress, createIdempotencyKey, formatPoints, formatPhoneDisplay, formatVnd, getContrastTextColor, mapVoucherStatusBadge, sanitizeBrandColor } from '@/features/customer/contracts.mjs';
import { RewardThumb } from '@/features/customer-wallet/RewardThumb';
import { TenantAvatar } from '@/features/customer-wallet/TenantAvatar';
import { CustomerAuthGate } from '@/features/customer-wallet/CustomerAuthGate';
import { MemberCardTab } from '@/features/customer-wallet/MemberCardTab';
import { RewardsTab } from '@/features/customer-wallet/RewardsTab';
import { RedeemConfirmModal } from '@/features/customer-wallet/RedeemConfirmModal';
import { VouchersHistoryTab } from '@/features/customer-wallet/VouchersHistoryTab';
import { VoucherDetailModal } from '@/features/customer-wallet/VoucherDetailModal';
import { useCustomerWalletSession } from '@/features/customer-wallet/useCustomerWalletSession';
import { useDynamicQr } from '@/features/customer-wallet/useDynamicQr';
import type { BrandTheme } from '@/features/customer-wallet/types';

export default function CustomerWalletApp() {
  const params = useParams<{ tenantSlug: string }>();
  const tenantSlug = typeof params?.tenantSlug === 'string' ? params.tenantSlug : '';
  const session = useCustomerWalletSession(tenantSlug);

  const {
    storefront, storefrontLoading, storefrontError, session: customerSession, authReady, auth,
    setPhoneInput, setOtpInput, setDisplayNameInput, backToPhoneStep, activeTab, setActiveTab,
    voucherSubTab, setVoucherSubTab, wallet, rewards, vouchers, transactions,
    portalLoading, portalError, nowMs, loadAuthenticatedData, handleRequestOtp, handleVerifyOtp,
    handleLogout, expireSession, clearSessionSilently,
  } = session;

  const tenant = wallet?.tenant ?? storefront?.tenant ?? null;
  const rules = wallet?.rules ?? storefront?.rules ?? null;
  const brandColor = sanitizeBrandColor(tenant?.brandColor);
  const brandContrastText = getContrastTextColor(brandColor);
  const brand: BrandTheme = { brandColor, brandContrastText };

  const tierProgress = wallet ? computeTierProgress(wallet) : null;
  const spendableBalance = Number(wallet?.spendableBalance ?? wallet?.balance ?? 0);

  // Dynamic Member QR
  const { qrData, qrRemainingSeconds, qrLoading, qrError, refreshDynamicQr } = useDynamicQr(
    tenantSlug, customerSession?.token ?? '',
    () => {
      clearSessionSilently(); expireSession();
    },
  );

  // Redemption modal state
  const [redeemTarget, setRedeemTarget] = useState<import('@/lib/customerApi').RewardDto | null>(null);
  const [redeemIdemKey, setRedeemIdemKey] = useState('');
  const [redeemBusy, setRedeemBusy] = useState(false);
  const [redeemError, setRedeemError] = useState<string | null>(null);

  // Voucher detail modal state
  const [selectedVoucher, setSelectedVoucher] = useState<import('@/lib/customerApi').VoucherDto | null>(null);
  const [justRedeemed, setJustRedeemed] = useState(false);
  const [copiedCode, setCopiedCode] = useState(false);

  const activeVoucherCount = vouchers.filter((v) => {
    const b = mapVoucherStatusBadge(v.status, v.expiresAt, nowMs);
    return b.status === 'ACTIVE';
  }).length;

  const openRedeemModal = (reward: import('@/lib/customerApi').RewardDto) => {
    setRedeemTarget(reward); setRedeemIdemKey(createIdempotencyKey()); setRedeemError(null);
  };

  const handleConfirmRedeem = async () => {
    if (!redeemTarget || redeemBusy) return;
    setRedeemBusy(true); setRedeemError(null);
    try {
      const { redeemCustomerReward } = await import('@/lib/customerApi');
      const issuedVoucher = await redeemCustomerReward(
        tenantSlug,
        redeemTarget.id,
        redeemIdemKey || createIdempotencyKey(),
      );
      setRedeemTarget(null); setSelectedVoucher(issuedVoucher); setJustRedeemed(true);
      setActiveTab('vouchers'); setVoucherSubTab('vouchers');
      await loadAuthenticatedData();
    } catch (err: unknown) {
      setRedeemError((err as { message?: string }).message ?? 'Có lỗi xảy ra. Vui lòng thử lại.');
      void loadAuthenticatedData();
    } finally { setRedeemBusy(false); }
  };

  const handleCopyVoucherCode = async (code: string) => {
    try {
      await navigator.clipboard.writeText(code);
      setCopiedCode(true);
      window.setTimeout(() => setCopiedCode(false), 2000);
    } catch { /* Clipboard may be blocked in insecure context */ }
  };

  if (storefrontLoading || !authReady) {
    return (
      <main className="mx-auto flex min-h-dvh w-full max-w-md flex-col items-center justify-center px-5 py-10">
        <div className="w-full space-y-4 rounded-3xl border border-slate-200/80 bg-white p-6 shadow-xs">
          <div className="flex items-center gap-3">
            <div className="h-11 w-11 animate-pulse rounded-2xl bg-slate-200" />
            <div className="flex-1 space-y-2">
              <div className="h-4 w-2/3 animate-pulse rounded-md bg-slate-200" />
              <div className="h-3 w-1/2 animate-pulse rounded-md bg-slate-100" />
            </div>
          </div>
          <div className="h-44 w-full animate-pulse rounded-2xl bg-slate-100" />
          <div className="h-11 w-full animate-pulse rounded-xl bg-slate-200" />
        </div>
      </main>
    );
  }

  if (storefrontError || !tenant) {
    return (
      <main className="mx-auto flex min-h-dvh w-full max-w-md flex-col items-center justify-center px-5 py-10">
        <div className="w-full rounded-3xl border border-slate-200 bg-white p-6 text-center shadow-xs">
          <div className="mx-auto mb-4 flex h-14 w-14 items-center justify-center rounded-2xl bg-slate-100 text-slate-500">
            <Ticket className="h-7 w-7" />
          </div>
          <h1 className="text-lg font-bold text-slate-900">
            {storefrontError === 'not_found' ? 'Không tìm thấy cửa hàng' : 'Không thể tải thông tin cửa hàng'}
          </h1>
          <p className="mt-2 text-sm leading-relaxed text-slate-600">
            {storefrontError === 'not_found'
              ? 'Liên kết thẻ thành viên không tồn tại hoặc cửa hàng chưa kích hoạt chương trình ưu đãi.'
              : 'Kết nối máy chủ đang gián đoạn. Vui lòng thử tải lại trang.'}
          </p>
          <button
            type="button"
            onClick={() => window.location.reload()}
            className="mt-5 inline-flex h-11 items-center justify-center gap-2 rounded-xl bg-slate-900 px-5 text-sm font-semibold text-white"
          >
            <QrCode className="h-4 w-4" /> Tải lại trang
          </button>
        </div>
      </main>
    );
  }

  // Unauthenticated storefront hero + login
  if (!customerSession?.token) {
    return (
      <main className="mx-auto flex min-h-dvh w-full max-w-md flex-col px-4 py-5">
        <section
          className="relative overflow-hidden rounded-3xl p-5 shadow-sm"
          style={{ background: `linear-gradient(135deg, ${brandColor} 0%, ${brandColor}dd 100%)`, color: brandContrastText }}
        >
          <div className="flex items-center gap-3.5">
            <TenantAvatar tenant={tenant} brandColor={brandColor} size="lg" />
            <div className="min-w-0 flex-1">
              <p className="text-xs font-medium opacity-85">Chương trình thành viên</p>
              <h1 className="truncate text-xl font-bold tracking-tight">{tenant.name}</h1>
            </div>
          </div>
          {rules && (
            <div className="mt-4 grid grid-cols-2 gap-2.5 rounded-2xl bg-black/15 p-3 text-xs backdrop-blur-xs">
              <div className="min-w-0">
                <p className="opacity-80">Tích điểm</p>
                <p className="mt-0.5 font-semibold">1 điểm / {formatVnd(rules.earnVndPerPoint)}</p>
              </div>
              <div className="min-w-0">
                <p className="opacity-80">Quy đổi</p>
                <p className="mt-0.5 font-semibold">1 điểm = {formatVnd(rules.redeemValueVndPerPoint)}</p>
              </div>
            </div>
          )}
        </section>
        <CustomerAuthGate
          auth={auth}
          brandColor={brandColor}
          brandContrastText={brandContrastText}
          onPhoneChange={(value) => setPhoneInput(value)}
          onOtpChange={(value) => setOtpInput(value)}
          onDisplayNameChange={(value) => setDisplayNameInput(value)}
          onRequestOtp={handleRequestOtp}
          onVerifyOtp={handleVerifyOtp}
          onBackToPhone={backToPhoneStep}
        />
        {rewards.length > 0 && (
          <section className="mt-5 pb-6">
            <div className="mb-2.5 flex items-center justify-between px-1">
              <h3 className="text-sm font-bold text-slate-800">Ưu đãi nổi bật tại cửa hàng</h3>
              <span className="text-xs text-slate-500">{rewards.length} ưu đãi</span>
            </div>
            <div className="space-y-2.5">
              {rewards.slice(0, 3).map((reward) => (
                <div key={reward.id} className="flex items-center gap-3 rounded-2xl border border-slate-200/80 bg-white p-3.5 shadow-xs">
                  <RewardThumb imageUrl={reward.imageUrl} title={reward.title} brandColor={brandColor} />
                  <div className="min-w-0 flex-1">
                    <p className="truncate text-sm font-semibold text-slate-900">{reward.title}</p>
                    {reward.description && (
                      <p className="mt-0.5 line-clamp-1 text-xs text-slate-500">{reward.description}</p>
                    )}
                    <p className="mt-1 text-xs font-bold" style={{ color: brandColor }}>
                      {formatPoints(reward.pointsCost)} điểm
                    </p>
                  </div>
                </div>
              ))}
            </div>
          </section>
        )}
      </main>
    );
  }

  // Authenticated portal shell
  const customerPhone = wallet?.customer?.phone || customerSession.customer.phone || '';
  const customerName = wallet?.customer?.displayName || customerSession.customer.displayName;

  return (
    <div className="mx-auto flex min-h-dvh w-full max-w-md flex-col pb-24">
      <header className="sticky top-0 z-20 border-b border-slate-200/80 bg-white/90 px-4 py-3 backdrop-blur-md">
        <div className="flex items-center justify-between gap-2.5">
          <div className="flex min-w-0 flex-1 items-center gap-2.5">
            <TenantAvatar tenant={tenant} brandColor={brandColor} size="sm" />
            <div className="min-w-0 flex-1">
              <p className="truncate text-sm font-bold text-slate-900">{tenant.name}</p>
              <p className="truncate text-xs text-slate-500">
                {customerName ? `${customerName} · ` : ''}{formatPhoneDisplay(customerPhone)}
              </p>
            </div>
          </div>
          <button
            type="button"
            onClick={() => void handleLogout()}
            aria-label="Đăng xuất"
            className="inline-flex h-9 shrink-0 items-center gap-1.5 rounded-xl border border-slate-200 bg-white px-2.5 text-xs font-medium text-slate-600 transition hover:bg-slate-50"
          >
            <LogOut className="h-3.5 w-3.5" />
            <span>Thoát</span>
          </button>
        </div>
      </header>

      <main className="flex-1 space-y-4 px-4 pt-4">
        {portalError && (
          <div role="alert" className="flex items-start justify-between gap-2 rounded-2xl border border-rose-200 bg-rose-50 px-3.5 py-3 text-xs text-rose-800">
            <span className="min-w-0 flex-1 break-words">{portalError}</span>
            <button type="button" onClick={() => void loadAuthenticatedData()} className="shrink-0 font-semibold underline">
              Thử lại
            </button>
          </div>
        )}

        <section className="rounded-3xl p-5 shadow-sm" style={{ background: `linear-gradient(135deg, ${brandColor} 0%, ${brandColor}dd 100%)`, color: brandContrastText }}>
          <div className="flex items-start justify-between gap-3">
            <div className="min-w-0">
              <p className="text-xs font-medium opacity-85">Điểm khả dụng</p>
              <p className="mt-1 text-3xl font-extrabold tracking-tight">
                {portalLoading && !wallet ? '...' : formatPoints(spendableBalance)} <span className="text-base font-semibold opacity-90">điểm</span>
              </p>
            </div>
            {tierProgress && (
              <span className="shrink-0 rounded-full bg-white/20 px-3 py-1 text-xs font-semibold backdrop-blur-xs">{tierProgress.tierLabel}</span>
            )}
          </div>
          {tierProgress && (
            <div className="mt-4 space-y-1.5">
              <div className="h-2 w-full overflow-hidden rounded-full bg-black/20">
                <div className="h-full rounded-full bg-white transition-all duration-300" style={{ width: `${tierProgress.progressPercent}%` }} />
              </div>
              <div className="flex items-center justify-between gap-2 text-[11px] opacity-90">
                <span className="truncate">
                  {tierProgress.isMaxTier ? 'Bạn đang ở hạng thành viên cao nhất' : `Còn ${formatPoints(tierProgress.pointsToNextTier)} điểm lên ${tierProgress.nextTierLabel}`}
                </span>
                <span className="shrink-0 font-semibold">{tierProgress.progressPercent}%</span>
              </div>
            </div>
          )}
        </section>

        {activeTab === 'card' && (
          <MemberCardTab
            wallet={wallet}
            rules={rules}
            brand={brand}
            qrData={qrData}
            qrRemainingSeconds={qrRemainingSeconds}
            qrLoading={qrLoading}
            qrError={qrError}
            onRefreshQr={refreshDynamicQr}
          />
        )}

        {activeTab === 'rewards' && (
          <RewardsTab
            rewards={rewards}
            spendableBalance={spendableBalance}
            brand={brand}
            portalLoading={portalLoading}
            onRefresh={loadAuthenticatedData}
            onRedeem={openRedeemModal}
          />
        )}

        {activeTab === 'vouchers' && (
          <VouchersHistoryTab
            voucherSubTab={voucherSubTab}
            onVoucherSubTabChange={setVoucherSubTab}
            vouchers={vouchers}
            transactions={transactions}
            nowMs={nowMs}
            brand={brand}
            onSelectVoucher={setSelectedVoucher}
            onBrowseRewards={() => setActiveTab('rewards')}
          />
        )}
      </main>

      <nav aria-label="Điều hướng hội viên" className="fixed inset-x-0 bottom-0 z-30 border-t border-slate-200/90 bg-white/95 backdrop-blur-md">
        <div className="mx-auto grid max-w-md grid-cols-3 pb-[max(0.4rem,env(safe-area-inset-bottom))]">
          <button type="button" onClick={() => setActiveTab('card')} className="flex flex-col items-center justify-center gap-1 py-2 text-[11px] font-semibold transition" style={{ color: activeTab === 'card' ? brandColor : '#64748b' }}>
            <QrCode className="h-5 w-5" /> <span>Thẻ thành viên</span>
          </button>
          <button type="button" onClick={() => setActiveTab('rewards')} className="flex flex-col items-center justify-center gap-1 py-2 text-[11px] font-semibold transition" style={{ color: activeTab === 'rewards' ? brandColor : '#64748b' }}>
            <Ticket className="h-5 w-5" /> <span>Đổi quà</span>
          </button>
          <button type="button" onClick={() => setActiveTab('vouchers')} className="relative flex flex-col items-center justify-center gap-1 py-2 text-[11px] font-semibold transition" style={{ color: activeTab === 'vouchers' ? brandColor : '#64748b' }}>
            <div className="relative">
              <Ticket className="h-5 w-5" />
              {activeVoucherCount > 0 && (
                <span className="absolute -top-1.5 -right-2.5 flex h-4 min-w-4 items-center justify-center rounded-full px-1 text-[10px] font-bold" style={{ backgroundColor: brandColor, color: brandContrastText }}>{activeVoucherCount}</span>
              )}
            </div>
            <span>Voucher & Lịch sử</span>
          </button>
        </div>
      </nav>

      {redeemTarget && (
        <RedeemConfirmModal
          reward={redeemTarget}
          spendableBalance={spendableBalance}
          brand={brand}
          busy={redeemBusy}
          error={redeemError}
          onCancel={() => setRedeemTarget(null)}
          onConfirm={handleConfirmRedeem}
        />
      )}

      {selectedVoucher && (
        <VoucherDetailModal
          voucher={selectedVoucher}
          justRedeemed={justRedeemed}
          copiedCode={copiedCode}
          brand={brand}
          nowMs={nowMs}
          onClose={() => { setSelectedVoucher(null); setJustRedeemed(false); }}
          onCopyCode={handleCopyVoucherCode}
        />
      )}
    </div>
  );
}

