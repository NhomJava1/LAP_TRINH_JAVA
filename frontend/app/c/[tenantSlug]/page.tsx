'use client';

import { useCallback, useEffect, useMemo, useRef, useState } from 'react';
import { useParams } from 'next/navigation';
import {
  AlertCircle,
  ArrowDownLeft,
  ArrowUpRight,
  Check,
  Clock,
  Copy,
  Gift,
  History,
  LogOut,
  QrCode,
  RefreshCw,
  ShieldCheck,
  Sparkles,
  Store,
  Ticket,
  X,
} from 'lucide-react';
import { QrCodeSvg } from '@/components/QrCodeSvg';
import {
  computeTierProgress,
  createIdempotencyKey,
  formatCountdown,
  formatDateTimeVi,
  formatDateVi,
  formatPhoneDisplay,
  formatPoints,
  formatTransactionPoints,
  formatVnd,
  getContrastTextColor,
  mapCustomerErrorMessage,
  mapTransactionLabel,
  mapVoucherStatusBadge,
  normalizePhoneInput,
  sanitizeBrandColor,
} from '@/features/customer/contracts.mjs';
import {
  clearCustomerSession,
  CustomerSession,
  CustomerTransactionDto,
  CustomerWalletDto,
  DynamicQrResponseDto,
  fetchCustomerRewards,
  fetchCustomerTransactions,
  fetchCustomerVouchers,
  fetchCustomerWallet,
  fetchPublicStorefront,
  generateMemberQrToken,
  loadCustomerSession,
  logoutCustomer,
  PublicStorefrontDto,
  PublicTenantDto,
  redeemCustomerReward,
  requestCustomerOtp,
  RewardDto,
  verifyCustomerOtp,
  VoucherDto,
} from '@/lib/customerApi';

type MainTab = 'card' | 'rewards' | 'vouchers';
type VoucherSubTab = 'vouchers' | 'history';

function TenantAvatar({
  tenant,
  brandColor,
  size = 'md',
}: {
  tenant: PublicTenantDto;
  brandColor: string;
  size?: 'sm' | 'md' | 'lg';
}) {
  const [imgFailed, setImgFailed] = useState(false);
  const logoSrc =
    typeof tenant.logoUrl === 'string' &&
    (/^(https?:\/\/|\/)/i.test(tenant.logoUrl.trim()))
      ? tenant.logoUrl.trim()
      : null;

  const sizeClass =
    size === 'lg'
      ? 'h-14 w-14 rounded-2xl text-xl'
      : size === 'sm'
        ? 'h-9 w-9 rounded-xl text-sm'
        : 'h-10 w-10 rounded-xl text-base';

  const initial = (tenant.name || 'O').trim().charAt(0).toUpperCase();
  const textColor = getContrastTextColor(brandColor);

  if (logoSrc && !imgFailed) {
    return (
      <div
        className={`${sizeClass} shrink-0 overflow-hidden border border-white/25 bg-white shadow-xs`}
      >
        {/* eslint-disable-next-line @next/next/no-img-element */}
        <img
          src={logoSrc}
          alt={tenant.name}
          className="h-full w-full object-cover"
          onError={() => setImgFailed(true)}
        />
      </div>
    );
  }

  return (
    <div
      className={`${sizeClass} flex shrink-0 items-center justify-center font-bold shadow-xs`}
      style={{ backgroundColor: brandColor, color: textColor }}
      aria-hidden="true"
    >
      {initial}
    </div>
  );
}

function RewardThumb({ imageUrl, title, brandColor }: { imageUrl: string | null; title: string; brandColor: string }) {
  const [failed, setFailed] = useState(false);
  const validSrc =
    typeof imageUrl === 'string' && (/^(https?:\/\/|\/)/i.test(imageUrl.trim()))
      ? imageUrl.trim()
      : null;

  if (validSrc && !failed) {
    return (
      <div className="h-14 w-14 shrink-0 overflow-hidden rounded-2xl border border-slate-100 bg-slate-50">
        {/* eslint-disable-next-line @next/next/no-img-element */}
        <img
          src={validSrc}
          alt={title}
          className="h-full w-full object-cover"
          onError={() => setFailed(true)}
        />
      </div>
    );
  }

  return (
    <div
      className="flex h-14 w-14 shrink-0 items-center justify-center rounded-2xl"
      style={{ backgroundColor: `${brandColor}18`, color: brandColor }}
      aria-hidden="true"
    >
      <Gift className="h-6 w-6" />
    </div>
  );
}

export default function CustomerStorefrontPage() {
  const params = useParams<{ tenantSlug: string }>();
  const tenantSlug = typeof params?.tenantSlug === 'string' ? params.tenantSlug : '';

  const [storefront, setStorefront] = useState<PublicStorefrontDto | null>(null);
  const [storefrontLoading, setStorefrontLoading] = useState(true);
  const [storefrontError, setStorefrontError] = useState<'not_found' | 'network' | null>(null);

  const [session, setSession] = useState<CustomerSession | null>(null);
  const [authReady, setAuthReady] = useState(false);

  // OTP login state
  const [authStep, setAuthStep] = useState<'phone' | 'otp'>('phone');
  const [phoneInput, setPhoneInput] = useState('');
  const [normalizedPhone, setNormalizedPhone] = useState('');
  const [challengeId, setChallengeId] = useState('');
  const [otpInput, setOtpInput] = useState('');
  const [displayNameInput, setDisplayNameInput] = useState('');
  const [devOtp, setDevOtp] = useState<string | null>(null);
  const [resendCooldown, setResendCooldown] = useState(0);
  const [authBusy, setAuthBusy] = useState(false);
  const [authError, setAuthError] = useState<string | null>(null);

  // Authenticated portal state
  const [activeTab, setActiveTab] = useState<MainTab>('card');
  const [voucherSubTab, setVoucherSubTab] = useState<VoucherSubTab>('vouchers');
  const [wallet, setWallet] = useState<CustomerWalletDto | null>(null);
  const [rewards, setRewards] = useState<RewardDto[]>([]);
  const [vouchers, setVouchers] = useState<VoucherDto[]>([]);
  const [transactions, setTransactions] = useState<CustomerTransactionDto[]>([]);
  const [portalLoading, setPortalLoading] = useState(false);
  const [portalError, setPortalError] = useState<string | null>(null);

  // Dynamic Member QR state
  const [qrData, setQrData] = useState<DynamicQrResponseDto | null>(null);
  const [qrExpiresAtMs, setQrExpiresAtMs] = useState<number | null>(null);
  const [qrRemainingSeconds, setQrRemainingSeconds] = useState(0);
  const [qrLoading, setQrLoading] = useState(false);
  const [qrError, setQrError] = useState<string | null>(null);
  const qrInFlightRef = useRef(false);

  // Reward redemption modal state
  const [redeemTarget, setRedeemTarget] = useState<RewardDto | null>(null);
  const [redeemIdemKey, setRedeemIdemKey] = useState('');
  const [redeemBusy, setRedeemBusy] = useState(false);
  const [redeemError, setRedeemError] = useState<string | null>(null);

  // Voucher QR modal state
  const [selectedVoucher, setSelectedVoucher] = useState<VoucherDto | null>(null);
  const [justRedeemed, setJustRedeemed] = useState(false);
  const [copiedCode, setCopiedCode] = useState(false);
  const [nowMs, setNowMs] = useState(0);

  // Load storefront & isolated customer session on mount / slug change
  useEffect(() => {
    if (!tenantSlug) return;
    let cancelled = false;
    const controller = new AbortController();

    async function bootstrap() {
      setStorefrontLoading(true);
      setStorefrontError(null);
      setNowMs(Date.now());
      const existingSession = loadCustomerSession(tenantSlug);
      if (!cancelled) {
        setSession(existingSession);
        setAuthReady(true);
      }

      try {
        const data = await fetchPublicStorefront(tenantSlug, controller.signal);
        if (!cancelled) {
          setStorefront(data);
          setRewards(Array.isArray(data.rewards) ? data.rewards : []);
        }
      } catch (err: unknown) {
        if (cancelled) return;
        const apiErr = err as { status?: number; code?: string };
        if (apiErr?.status === 404 || apiErr?.code === 'TENANT_NOT_FOUND') {
          setStorefrontError('not_found');
        } else {
          setStorefrontError('network');
        }
      } finally {
        if (!cancelled) {
          setStorefrontLoading(false);
        }
      }
    }

    bootstrap();
    return () => {
      cancelled = true;
      controller.abort();
    };
  }, [tenantSlug]);

  const loadAuthenticatedData = useCallback(async () => {
    if (!tenantSlug || !session?.token) return;
    setPortalLoading(true);
    setPortalError(null);
    try {
      const [walletRes, rewardsRes, vouchersRes, txRes] = await Promise.all([
        fetchCustomerWallet(tenantSlug),
        fetchCustomerRewards(tenantSlug),
        fetchCustomerVouchers(tenantSlug),
        fetchCustomerTransactions(tenantSlug, 0, 50),
      ]);
      setWallet(walletRes);
      setRewards(Array.isArray(rewardsRes) ? rewardsRes : []);
      setVouchers(Array.isArray(vouchersRes) ? vouchersRes : []);
      setTransactions(Array.isArray(txRes) ? txRes : []);
      setNowMs(Date.now());
    } catch (err: unknown) {
      const apiErr = err as { status?: number };
      if (apiErr?.status === 401) {
        clearCustomerSession(tenantSlug);
        setSession(null);
        setWallet(null);
        setQrData(null);
        setAuthError('Phiên đăng nhập đã hết hạn. Vui lòng đăng nhập lại.');
      } else {
        setPortalError(mapCustomerErrorMessage(err));
      }
    } finally {
      setPortalLoading(false);
    }
  }, [tenantSlug, session?.token]);

  useEffect(() => {
    if (!tenantSlug || !session?.token || !storefront) return;
    let cancelled = false;
    const controller = new AbortController();

    Promise.all([
      fetchCustomerWallet(tenantSlug, controller.signal),
      fetchCustomerRewards(tenantSlug, controller.signal),
      fetchCustomerVouchers(tenantSlug, controller.signal),
      fetchCustomerTransactions(tenantSlug, 0, 50, controller.signal),
    ])
      .then(([walletRes, rewardsRes, vouchersRes, txRes]) => {
        if (cancelled) return;
        setWallet(walletRes);
        setRewards(Array.isArray(rewardsRes) ? rewardsRes : []);
        setVouchers(Array.isArray(vouchersRes) ? vouchersRes : []);
        setTransactions(Array.isArray(txRes) ? txRes : []);
        setPortalError(null);
        setNowMs(Date.now());
      })
      .catch((err: unknown) => {
        if (cancelled || controller.signal.aborted) return;
        const apiErr = err as { status?: number };
        if (apiErr?.status === 401) {
          clearCustomerSession(tenantSlug);
          setSession(null);
          setWallet(null);
          setQrData(null);
          setAuthError('Phiên đăng nhập đã hết hạn. Vui lòng đăng nhập lại.');
        } else {
          setPortalError(mapCustomerErrorMessage(err));
        }
      });

    return () => {
      cancelled = true;
      controller.abort();
    };
  }, [tenantSlug, session?.token, storefront]);

  const refreshDynamicQr = useCallback(async () => {
    if (!tenantSlug || !session?.token || qrInFlightRef.current) return;
    qrInFlightRef.current = true;
    setQrLoading(true);
    setQrError(null);
    try {
      const res = await generateMemberQrToken(tenantSlug);
      const ttl = Math.max(10, Number(res.ttlSeconds) || 60);
      const parsedExp = res.expiresAt ? Date.parse(res.expiresAt) : NaN;
      const expiresAtMs = Number.isFinite(parsedExp) ? parsedExp : Date.now() + ttl * 1000;
      setQrData(res);
      setQrExpiresAtMs(expiresAtMs);
      setQrRemainingSeconds(Math.max(1, Math.ceil((expiresAtMs - Date.now()) / 1000)));
    } catch (err: unknown) {
      const apiErr = err as { status?: number };
      if (apiErr?.status === 401) {
        clearCustomerSession(tenantSlug);
        setSession(null);
        setWallet(null);
        setQrData(null);
      } else {
        setQrError(mapCustomerErrorMessage(err));
      }
    } finally {
      qrInFlightRef.current = false;
      setQrLoading(false);
    }
  }, [tenantSlug, session?.token]);

  // Initial QR fetch when entering Member Card tab
  useEffect(() => {
    if (!tenantSlug || !session?.token || !storefront || activeTab !== 'card' || qrData || qrLoading || qrError) {
      return;
    }
    let cancelled = false;
    const controller = new AbortController();
    qrInFlightRef.current = true;

    generateMemberQrToken(tenantSlug, controller.signal)
      .then((res) => {
        if (cancelled) return;
        const ttl = Math.max(10, Number(res.ttlSeconds) || 60);
        const parsedExp = res.expiresAt ? Date.parse(res.expiresAt) : NaN;
        const expiresAtMs = Number.isFinite(parsedExp) ? parsedExp : Date.now() + ttl * 1000;
        setQrData(res);
        setQrExpiresAtMs(expiresAtMs);
        setQrRemainingSeconds(Math.max(1, Math.ceil((expiresAtMs - Date.now()) / 1000)));
        setQrError(null);
      })
      .catch((err: unknown) => {
        if (cancelled || controller.signal.aborted) return;
        const apiErr = err as { status?: number };
        if (apiErr?.status === 401) {
          clearCustomerSession(tenantSlug);
          setSession(null);
          setWallet(null);
          setQrData(null);
        } else {
          setQrError(mapCustomerErrorMessage(err));
        }
      })
      .finally(() => {
        qrInFlightRef.current = false;
      });

    return () => {
      cancelled = true;
      controller.abort();
    };
  }, [tenantSlug, session?.token, storefront, activeTab, qrData, qrLoading, qrError]);

  // Live 60s countdown + auto-refresh when QR expires
  useEffect(() => {
    if (!session?.token || activeTab !== 'card' || !qrExpiresAtMs) return;
    const interval = window.setInterval(() => {
      const diffSec = Math.max(0, Math.ceil((qrExpiresAtMs - Date.now()) / 1000));
      setQrRemainingSeconds(diffSec);
      if (diffSec <= 0) {
        void refreshDynamicQr();
      }
    }, 1000);
    return () => window.clearInterval(interval);
  }, [session?.token, activeTab, qrExpiresAtMs, refreshDynamicQr]);

  // Refresh expired QR immediately when returning from background
  useEffect(() => {
    if (!session?.token) return;
    const onVisible = () => {
      if (document.visibilityState === 'visible' && activeTab === 'card') {
        if (!qrExpiresAtMs || Date.now() >= qrExpiresAtMs) {
          void refreshDynamicQr();
        }
      }
    };
    document.addEventListener('visibilitychange', onVisible);
    return () => document.removeEventListener('visibilitychange', onVisible);
  }, [session?.token, activeTab, qrExpiresAtMs, refreshDynamicQr]);

  // OTP resend 30s countdown
  useEffect(() => {
    if (resendCooldown <= 0) return;
    const timer = window.setInterval(() => {
      setResendCooldown((prev) => (prev <= 1 ? 0 : prev - 1));
    }, 1000);
    return () => window.clearInterval(timer);
  }, [resendCooldown]);

  const tenant = wallet?.tenant ?? storefront?.tenant ?? null;
  const rules = wallet?.rules ?? storefront?.rules ?? null;
  const brandColor = sanitizeBrandColor(tenant?.brandColor);
  const brandContrastText = getContrastTextColor(brandColor);

  const tierProgress = useMemo(() => {
    if (!wallet) return null;
    return computeTierProgress(wallet);
  }, [wallet]);

  const activeVoucherCount = useMemo(() => {
    return vouchers.filter((v) => mapVoucherStatusBadge(v.status, v.expiresAt, nowMs).status === 'ACTIVE').length;
  }, [vouchers, nowMs]);

  const handleRequestOtp = async (e?: React.FormEvent) => {
    e?.preventDefault();
    setAuthError(null);
    const normalized = normalizePhoneInput(phoneInput);
    if (!normalized) {
      setAuthError('Vui lòng nhập số điện thoại di động Việt Nam hợp lệ (ví dụ: 0912 345 678).');
      return;
    }

    setAuthBusy(true);
    try {
      const res = await requestCustomerOtp(tenantSlug, normalized);
      setNormalizedPhone(normalized);
      setChallengeId(res.challengeId);
      setDevOtp(res.devOtp ?? null);
      setOtpInput('');
      setAuthStep('otp');
      setResendCooldown(30);
    } catch (err: unknown) {
      setAuthError(mapCustomerErrorMessage(err));
    } finally {
      setAuthBusy(false);
    }
  };

  const handleVerifyOtp = async (e: React.FormEvent) => {
    e.preventDefault();
    setAuthError(null);
    const cleanOtp = otpInput.replace(/\s+/g, '');
    if (cleanOtp.length < 4) {
      setAuthError('Vui lòng nhập đầy đủ mã xác thực OTP.');
      return;
    }

    setAuthBusy(true);
    try {
      const res = await verifyCustomerOtp(tenantSlug, {
        challengeId,
        code: cleanOtp,
        displayName: displayNameInput.trim() || undefined,
      });
      setSession({ token: res.token, customer: res.customer });
      setActiveTab('card');
      setQrData(null);
      setQrExpiresAtMs(null);
      setOtpInput('');
      setDevOtp(null);
    } catch (err: unknown) {
      setAuthError(mapCustomerErrorMessage(err));
    } finally {
      setAuthBusy(false);
    }
  };

  const handleLogout = async () => {
    await logoutCustomer(tenantSlug);
    setSession(null);
    setWallet(null);
    setVouchers([]);
    setTransactions([]);
    setQrData(null);
    setQrExpiresAtMs(null);
    setAuthStep('phone');
    setOtpInput('');
    setDevOtp(null);
    setAuthError(null);
  };

  const openRedeemModal = (reward: RewardDto) => {
    setRedeemTarget(reward);
    setRedeemIdemKey(createIdempotencyKey());
    setRedeemError(null);
  };

  const handleConfirmRedeem = async () => {
    if (!redeemTarget || redeemBusy) return;
    setRedeemBusy(true);
    setRedeemError(null);
    try {
      const issuedVoucher = await redeemCustomerReward(
        tenantSlug,
        redeemTarget.id,
        redeemIdemKey || createIdempotencyKey(),
      );
      setRedeemTarget(null);
      setSelectedVoucher(issuedVoucher);
      setJustRedeemed(true);
      setActiveTab('vouchers');
      setVoucherSubTab('vouchers');
      await loadAuthenticatedData();
    } catch (err: unknown) {
      setRedeemError(mapCustomerErrorMessage(err));
      void loadAuthenticatedData();
    } finally {
      setRedeemBusy(false);
    }
  };

  const handleCopyVoucherCode = async (code: string) => {
    try {
      await navigator.clipboard.writeText(code);
      setCopiedCode(true);
      window.setTimeout(() => setCopiedCode(false), 2000);
    } catch {
      // Clipboard may be blocked in insecure context
    }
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
            <Store className="h-7 w-7" />
          </div>
          <h1 className="text-lg font-bold text-slate-900">
            {storefrontError === 'not_found'
              ? 'Không tìm thấy cửa hàng'
              : 'Không thể tải thông tin cửa hàng'}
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
            <RefreshCw className="h-4 w-4" />
            Tải lại trang
          </button>
        </div>
      </main>
    );
  }

  // ============================================================================
  // UNAUTHENTICATED VIEW: Storefront Hero + Vietnamese Phone OTP Login
  // ============================================================================
  if (!session?.token) {
    return (
      <main className="mx-auto flex min-h-dvh w-full max-w-md flex-col px-4 py-5">
        <section
          className="relative overflow-hidden rounded-3xl p-5 shadow-sm"
          style={{
            background: `linear-gradient(135deg, ${brandColor} 0%, ${brandColor}dd 100%)`,
            color: brandContrastText,
          }}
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
                <p className="mt-0.5 font-semibold">
                  1 điểm / {formatVnd(rules.earnVndPerPoint)}
                </p>
              </div>
              <div className="min-w-0">
                <p className="opacity-80">Quy đổi</p>
                <p className="mt-0.5 font-semibold">
                  1 điểm = {formatVnd(rules.redeemValueVndPerPoint)}
                </p>
              </div>
            </div>
          )}
        </section>

        <section className="mt-4 rounded-3xl border border-slate-200/80 bg-white p-5 shadow-xs">
          <div className="mb-4">
            <h2 className="text-lg font-bold text-slate-900">
              {authStep === 'phone' ? 'Đăng nhập hội viên' : 'Nhập mã xác thực OTP'}
            </h2>
            <p className="mt-1 text-sm text-slate-600">
              {authStep === 'phone'
                ? 'Dùng số điện thoại Việt Nam để xem điểm, xuất mã QR và đổi ưu đãi.'
                : `Mã xác thực 6 chữ số đã được gửi tới ${formatPhoneDisplay(normalizedPhone)}.`}
            </p>
          </div>

          {authError && (
            <div
              role="alert"
              className="mb-4 flex items-start gap-2.5 rounded-2xl border border-rose-200 bg-rose-50 px-3.5 py-3 text-sm text-rose-800"
            >
              <AlertCircle className="mt-0.5 h-4 w-4 shrink-0 text-rose-600" />
              <span className="min-w-0 flex-1 break-words">{authError}</span>
            </div>
          )}

          {authStep === 'phone' ? (
            <form onSubmit={handleRequestOtp} className="space-y-4">
              <div>
                <label
                  htmlFor="customer-phone"
                  className="mb-1.5 block text-sm font-medium text-slate-700"
                >
                  Số điện thoại
                </label>
                <input
                  id="customer-phone"
                  type="tel"
                  inputMode="tel"
                  autoComplete="tel"
                  placeholder="0912 345 678"
                  value={phoneInput}
                  onChange={(e) => setPhoneInput(e.target.value)}
                  className="h-12 w-full rounded-2xl border border-slate-200 bg-slate-50 px-4 text-base text-slate-900 outline-none transition focus:border-slate-400 focus:bg-white"
                  required
                />
              </div>

              <button
                type="submit"
                disabled={authBusy}
                className="flex h-12 w-full items-center justify-center gap-2 rounded-2xl px-4 text-sm font-semibold shadow-xs transition disabled:opacity-60"
                style={{ backgroundColor: brandColor, color: brandContrastText }}
              >
                {authBusy ? 'Đang gửi mã OTP...' : 'Nhận mã xác thực OTP'}
              </button>
            </form>
          ) : (
            <form onSubmit={handleVerifyOtp} className="space-y-4">
              {devOtp && (
                <button
                  type="button"
                  onClick={() => setOtpInput(devOtp)}
                  className="flex w-full items-center justify-between gap-2 rounded-2xl border border-emerald-200 bg-emerald-50 px-3.5 py-2.5 text-left text-xs font-medium text-emerald-900 transition hover:bg-emerald-100"
                >
                  <span className="flex items-center gap-1.5">
                    <Sparkles className="h-4 w-4 shrink-0 text-emerald-600" />
                    <span>
                      Mã OTP thử nghiệm: <strong className="font-mono text-sm">{devOtp}</strong>
                    </span>
                  </span>
                  <span className="shrink-0 rounded-lg bg-emerald-600 px-2 py-1 text-[11px] font-semibold text-white">
                    Điền nhanh
                  </span>
                </button>
              )}

              <div>
                <div className="mb-1.5 flex items-center justify-between gap-2">
                  <label htmlFor="customer-otp" className="text-sm font-medium text-slate-700">
                    Mã OTP (6 số)
                  </label>
                  <button
                    type="button"
                    onClick={() => {
                      setAuthStep('phone');
                      setAuthError(null);
                      setDevOtp(null);
                    }}
                    className="text-xs font-medium text-slate-500 underline hover:text-slate-800"
                  >
                    Đổi số điện thoại
                  </button>
                </div>
                <input
                  id="customer-otp"
                  type="text"
                  inputMode="numeric"
                  autoComplete="one-time-code"
                  maxLength={6}
                  placeholder="••••••"
                  value={otpInput}
                  onChange={(e) => setOtpInput(e.target.value.replace(/\D/g, '').slice(0, 6))}
                  className="h-12 w-full rounded-2xl border border-slate-200 bg-slate-50 px-4 text-center font-mono text-xl font-bold tracking-[0.35em] text-slate-900 outline-none transition focus:border-slate-400 focus:bg-white"
                  required
                />
              </div>

              <div>
                <label
                  htmlFor="customer-display-name"
                  className="mb-1.5 block text-sm font-medium text-slate-700"
                >
                  Tên hiển thị (không bắt buộc)
                </label>
                <input
                  id="customer-display-name"
                  type="text"
                  maxLength={60}
                  placeholder="Ví dụ: Minh Anh"
                  value={displayNameInput}
                  onChange={(e) => setDisplayNameInput(e.target.value)}
                  className="h-11 w-full rounded-2xl border border-slate-200 bg-slate-50 px-4 text-sm text-slate-900 outline-none transition focus:border-slate-400 focus:bg-white"
                />
              </div>

              <button
                type="submit"
                disabled={authBusy}
                className="flex h-12 w-full items-center justify-center gap-2 rounded-2xl px-4 text-sm font-semibold shadow-xs transition disabled:opacity-60"
                style={{ backgroundColor: brandColor, color: brandContrastText }}
              >
                {authBusy ? 'Đang xác thực...' : 'Đăng nhập'}
              </button>

              <div className="flex items-center justify-center pt-1">
                <button
                  type="button"
                  disabled={resendCooldown > 0 || authBusy}
                  onClick={() => void handleRequestOtp()}
                  className="text-xs font-semibold text-slate-600 disabled:text-slate-400"
                >
                  {resendCooldown > 0
                    ? `Gửi lại mã sau ${formatCountdown(resendCooldown)}`
                    : 'Gửi lại mã OTP'}
                </button>
              </div>
            </form>
          )}
        </section>

        {rewards.length > 0 && (
          <section className="mt-5 pb-6">
            <div className="mb-2.5 flex items-center justify-between px-1">
              <h3 className="text-sm font-bold text-slate-800">Ưu đãi nổi bật tại cửa hàng</h3>
              <span className="text-xs text-slate-500">{rewards.length} ưu đãi</span>
            </div>
            <div className="space-y-2.5">
              {rewards.slice(0, 3).map((reward) => (
                <div
                  key={reward.id}
                  className="flex items-center gap-3 rounded-2xl border border-slate-200/80 bg-white p-3.5 shadow-xs"
                >
                  <RewardThumb
                    imageUrl={reward.imageUrl}
                    title={reward.title}
                    brandColor={brandColor}
                  />
                  <div className="min-w-0 flex-1">
                    <p className="truncate text-sm font-semibold text-slate-900">{reward.title}</p>
                    {reward.description && (
                      <p className="mt-0.5 line-clamp-1 text-xs text-slate-500">
                        {reward.description}
                      </p>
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

  // ============================================================================
  // AUTHENTICATED VIEW: Mobile-first 3-tab Loyalty PWA
  // ============================================================================
  const customerPhone = wallet?.customer?.phone || session.customer.phone || '';
  const customerName = wallet?.customer?.displayName || session.customer.displayName;
  const spendableBalance = Number(wallet?.spendableBalance ?? wallet?.balance ?? 0);

  return (
    <div className="mx-auto flex min-h-dvh w-full max-w-md flex-col pb-24">
      {/* Sticky Brand Header */}
      <header className="sticky top-0 z-20 border-b border-slate-200/80 bg-white/90 px-4 py-3 backdrop-blur-md">
        <div className="flex items-center justify-between gap-2.5">
          <div className="flex min-w-0 flex-1 items-center gap-2.5">
            <TenantAvatar tenant={tenant} brandColor={brandColor} size="sm" />
            <div className="min-w-0 flex-1">
              <p className="truncate text-sm font-bold text-slate-900">{tenant.name}</p>
              <p className="truncate text-xs text-slate-500">
                {customerName ? `${customerName} · ` : ''}
                {formatPhoneDisplay(customerPhone)}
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
          <div
            role="alert"
            className="flex items-start justify-between gap-2 rounded-2xl border border-rose-200 bg-rose-50 px-3.5 py-3 text-xs text-rose-800"
          >
            <span className="min-w-0 flex-1 break-words">{portalError}</span>
            <button
              type="button"
              onClick={() => void loadAuthenticatedData()}
              className="shrink-0 font-semibold underline"
            >
              Thử lại
            </button>
          </div>
        )}

        {/* Balance & Tier Summary Card */}
        <section
          className="rounded-3xl p-5 shadow-sm"
          style={{
            background: `linear-gradient(135deg, ${brandColor} 0%, ${brandColor}dd 100%)`,
            color: brandContrastText,
          }}
        >
          <div className="flex items-start justify-between gap-3">
            <div className="min-w-0">
              <p className="text-xs font-medium opacity-85">Điểm khả dụng</p>
              <p className="mt-1 text-3xl font-extrabold tracking-tight">
                {portalLoading && !wallet ? '...' : formatPoints(spendableBalance)}{' '}
                <span className="text-base font-semibold opacity-90">điểm</span>
              </p>
            </div>
            {tierProgress && (
              <span className="shrink-0 rounded-full bg-white/20 px-3 py-1 text-xs font-semibold backdrop-blur-xs">
                {tierProgress.tierLabel}
              </span>
            )}
          </div>

          {tierProgress && (
            <div className="mt-4 space-y-1.5">
              <div className="h-2 w-full overflow-hidden rounded-full bg-black/20">
                <div
                  className="h-full rounded-full bg-white transition-all duration-300"
                  style={{ width: `${tierProgress.progressPercent}%` }}
                />
              </div>
              <div className="flex items-center justify-between gap-2 text-[11px] opacity-90">
                <span className="truncate">
                  {tierProgress.isMaxTier
                    ? 'Bạn đang ở hạng thành viên cao nhất'
                    : `Còn ${formatPoints(tierProgress.pointsToNextTier)} điểm lên ${tierProgress.nextTierLabel}`}
                </span>
                <span className="shrink-0 font-semibold">{tierProgress.progressPercent}%</span>
              </div>
            </div>
          )}
        </section>

        {/* TAB 1: Dynamic Member QR Card */}
        {activeTab === 'card' && (
          <section className="rounded-3xl border border-slate-200/80 bg-white p-5 shadow-xs">
            <div className="text-center">
              <div className="inline-flex items-center gap-1.5 rounded-full bg-slate-100 px-3 py-1 text-xs font-semibold text-slate-700">
                <ShieldCheck className="h-3.5 w-3.5 text-emerald-600" />
                <span>Mã thẻ thành viên bảo mật</span>
              </div>
              <h2 className="mt-2.5 text-base font-bold text-slate-900">
                Đưa mã QR cho thu ngân
              </h2>
              <p className="mt-1 text-xs text-slate-500">
                Dùng để tích điểm hoặc xác nhận thành viên tại quầy
              </p>
            </div>

            <div className="mt-4 flex flex-col items-center">
              {qrError ? (
                <div className="flex h-[216px] w-[216px] flex-col items-center justify-center rounded-2xl border border-rose-200 bg-rose-50 p-4 text-center">
                  <AlertCircle className="h-6 w-6 text-rose-600" />
                  <p className="mt-2 text-xs text-rose-800">{qrError}</p>
                  <button
                    type="button"
                    onClick={() => void refreshDynamicQr()}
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

              {/* 60-second anti-screenshot countdown */}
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
                onClick={() => void refreshDynamicQr()}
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
                  <p className="mt-0.5 font-semibold text-slate-900">
                    1đ / {formatVnd(rules.earnVndPerPoint)}
                  </p>
                </div>
                <div className="rounded-xl bg-slate-50 p-2.5">
                  <p className="text-[11px] text-slate-500">Tổng điểm tích lũy</p>
                  <p className="mt-0.5 font-semibold text-slate-900">
                    {formatPoints(wallet?.lifetimeEarnedPoints ?? 0)} điểm
                  </p>
                </div>
              </div>
            )}
          </section>
        )}

        {/* TAB 2: Reward Catalog */}
        {activeTab === 'rewards' && (
          <section className="space-y-3">
            <div className="flex items-center justify-between px-1">
              <h2 className="text-base font-bold text-slate-900">Danh sách ưu đãi</h2>
              <button
                type="button"
                onClick={() => void loadAuthenticatedData()}
                className="inline-flex items-center gap-1 text-xs font-semibold text-slate-500 hover:text-slate-800"
              >
                <RefreshCw className={`h-3.5 w-3.5 ${portalLoading ? 'animate-spin' : ''}`} />
                <span>Cập nhật</span>
              </button>
            </div>

            {rewards.length === 0 ? (
              <div className="rounded-3xl border border-slate-200/80 bg-white p-8 text-center">
                <Gift className="mx-auto h-9 w-9 text-slate-300" />
                <p className="mt-3 text-sm font-semibold text-slate-700">
                  Chưa có ưu đãi nào đang mở
                </p>
                <p className="mt-1 text-xs text-slate-500">
                  Hãy tích lũy thêm điểm và quay lại sau nhé!
                </p>
              </div>
            ) : (
              <div className="space-y-3">
                {rewards.map((reward) => {
                  const outOfStock =
                    reward.stockRemaining !== null && reward.stockRemaining <= 0;
                  const notEnoughPoints = spendableBalance < reward.pointsCost;
                  const disabled = !reward.active || outOfStock || notEnoughPoints;

                  return (
                    <article
                      key={reward.id}
                      className="rounded-3xl border border-slate-200/80 bg-white p-4 shadow-xs"
                    >
                      <div className="flex items-start gap-3.5">
                        <RewardThumb
                          imageUrl={reward.imageUrl}
                          title={reward.title}
                          brandColor={brandColor}
                        />
                        <div className="min-w-0 flex-1">
                          <h3 className="text-sm font-bold leading-snug text-slate-900 break-words">
                            {reward.title}
                          </h3>
                          {reward.description && (
                            <p className="mt-1 text-xs leading-relaxed text-slate-500 break-words">
                              {reward.description}
                            </p>
                          )}
                          <div className="mt-2 flex flex-wrap items-center gap-2 text-[11px]">
                            <span
                              className="rounded-full px-2.5 py-0.5 font-bold"
                              style={{
                                backgroundColor: `${brandColor}15`,
                                color: brandColor,
                              }}
                            >
                              {formatPoints(reward.pointsCost)} điểm
                            </span>
                            <span className="text-slate-500">
                              Hạn dùng {reward.voucherExpiryDays} ngày
                            </span>
                            {reward.stockRemaining !== null && (
                              <span
                                className={
                                  outOfStock ? 'font-semibold text-rose-600' : 'text-slate-500'
                                }
                              >
                                {outOfStock
                                  ? 'Đã hết lượt'
                                  : `Còn ${reward.stockRemaining} lượt`}
                              </span>
                            )}
                          </div>
                        </div>
                      </div>

                      <div className="mt-3.5 flex items-center justify-end border-t border-slate-100 pt-3">
                        <button
                          type="button"
                          disabled={disabled}
                          onClick={() => openRedeemModal(reward)}
                          className="inline-flex h-10 w-full items-center justify-center rounded-xl px-4 text-xs font-semibold transition disabled:bg-slate-100 disabled:text-slate-400"
                          style={
                            disabled
                              ? undefined
                              : { backgroundColor: brandColor, color: brandContrastText }
                          }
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
        )}

        {/* TAB 3: My Vouchers & Transaction History */}
        {activeTab === 'vouchers' && (
          <section className="space-y-3">
            <div className="grid grid-cols-2 gap-1.5 rounded-2xl bg-slate-200/70 p-1">
              <button
                type="button"
                onClick={() => setVoucherSubTab('vouchers')}
                className={`flex h-9 items-center justify-center gap-1.5 rounded-xl text-xs font-semibold transition ${
                  voucherSubTab === 'vouchers'
                    ? 'bg-white text-slate-900 shadow-xs'
                    : 'text-slate-600'
                }`}
              >
                <Ticket className="h-3.5 w-3.5" />
                <span>Voucher ({vouchers.length})</span>
              </button>
              <button
                type="button"
                onClick={() => setVoucherSubTab('history')}
                className={`flex h-9 items-center justify-center gap-1.5 rounded-xl text-xs font-semibold transition ${
                  voucherSubTab === 'history'
                    ? 'bg-white text-slate-900 shadow-xs'
                    : 'text-slate-600'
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
                  <p className="mt-3 text-sm font-semibold text-slate-700">
                    Bạn chưa có voucher nào
                  </p>
                  <p className="mt-1 text-xs text-slate-500">
                    Chuyển sang mục Đổi quà để dùng điểm nhận ưu đãi.
                  </p>
                  <button
                    type="button"
                    onClick={() => setActiveTab('rewards')}
                    className="mt-4 inline-flex h-10 items-center justify-center rounded-xl px-4 text-xs font-semibold"
                    style={{ backgroundColor: brandColor, color: brandContrastText }}
                  >
                    Khám phá ưu đãi
                  </button>
                </div>
              ) : (
                <div className="space-y-2.5">
                  {vouchers.map((voucher) => {
                    const badge = mapVoucherStatusBadge(
                      voucher.status,
                      voucher.expiresAt,
                      nowMs,
                    );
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
                        onClick={() => {
                          setSelectedVoucher(voucher);
                          setJustRedeemed(false);
                          setCopiedCode(false);
                        }}
                        className="flex w-full items-center justify-between gap-3 rounded-3xl border border-slate-200/80 bg-white p-4 text-left shadow-xs transition hover:border-slate-300"
                      >
                        <div className="min-w-0 flex-1">
                          <div className="flex flex-wrap items-center gap-2">
                            <span
                              className={`inline-flex rounded-full border px-2 py-0.5 text-[11px] font-semibold ${badgeClass}`}
                            >
                              {badge.label}
                            </span>
                            {voucher.expiresAt && (
                              <span className="text-[11px] text-slate-500">
                                HSD: {formatDateVi(voucher.expiresAt)}
                              </span>
                            )}
                          </div>
                          <p className="mt-1.5 truncate text-sm font-bold text-slate-900">
                            {voucher.rewardTitle}
                          </p>
                          <p className="mt-0.5 font-mono text-xs font-semibold tracking-wider text-slate-600">
                            {voucher.code}
                          </p>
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
                <p className="mt-3 text-sm font-semibold text-slate-700">
                  Chưa có giao dịch điểm nào
                </p>
                <p className="mt-1 text-xs text-slate-500">
                  Lịch sử tích điểm và đổi ưu đãi sẽ hiển thị tại đây.
                </p>
              </div>
            ) : (
              <div className="divide-y divide-slate-100 rounded-3xl border border-slate-200/80 bg-white shadow-xs">
                {transactions.map((tx) => {
                  const isIssue = String(tx.type).toUpperCase() === 'ISSUE';
                  const label = mapTransactionLabel(tx);
                  const signedPoints = formatTransactionPoints(tx);

                  return (
                    <div
                      key={tx.transactionId}
                      className="flex items-center justify-between gap-3 px-4 py-3.5"
                    >
                      <div className="flex min-w-0 flex-1 items-center gap-3">
                        <div
                          className={`flex h-9 w-9 shrink-0 items-center justify-center rounded-xl ${
                            isIssue
                              ? 'bg-emerald-50 text-emerald-600'
                              : 'bg-amber-50 text-amber-600'
                          }`}
                        >
                          {isIssue ? (
                            <ArrowDownLeft className="h-4 w-4" />
                          ) : (
                            <ArrowUpRight className="h-4 w-4" />
                          )}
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
                        <p
                          className={`text-sm font-bold tabular-nums ${
                            isIssue ? 'text-emerald-600' : 'text-slate-800'
                          }`}
                        >
                          {signedPoints} điểm
                        </p>
                      </div>
                    </div>
                  );
                })}
              </div>
            )}
          </section>
        )}
      </main>

      {/* Fixed Mobile Bottom Tab Navigation */}
      <nav
        aria-label="Điều hướng hội viên"
        className="fixed inset-x-0 bottom-0 z-30 border-t border-slate-200/90 bg-white/95 backdrop-blur-md"
      >
        <div className="mx-auto grid max-w-md grid-cols-3 pb-[max(0.4rem,env(safe-area-inset-bottom))]">
          <button
            type="button"
            onClick={() => setActiveTab('card')}
            className="flex flex-col items-center justify-center gap-1 py-2 text-[11px] font-semibold transition"
            style={{ color: activeTab === 'card' ? brandColor : '#64748b' }}
          >
            <QrCode className="h-5 w-5" />
            <span>Thẻ thành viên</span>
          </button>

          <button
            type="button"
            onClick={() => setActiveTab('rewards')}
            className="flex flex-col items-center justify-center gap-1 py-2 text-[11px] font-semibold transition"
            style={{ color: activeTab === 'rewards' ? brandColor : '#64748b' }}
          >
            <Gift className="h-5 w-5" />
            <span>Đổi quà</span>
          </button>

          <button
            type="button"
            onClick={() => setActiveTab('vouchers')}
            className="relative flex flex-col items-center justify-center gap-1 py-2 text-[11px] font-semibold transition"
            style={{ color: activeTab === 'vouchers' ? brandColor : '#64748b' }}
          >
            <div className="relative">
              <Ticket className="h-5 w-5" />
              {activeVoucherCount > 0 && (
                <span
                  className="absolute -top-1.5 -right-2.5 flex h-4 min-w-4 items-center justify-center rounded-full px-1 text-[10px] font-bold"
                  style={{ backgroundColor: brandColor, color: brandContrastText }}
                >
                  {activeVoucherCount}
                </span>
              )}
            </div>
            <span>Voucher & Lịch sử</span>
          </button>
        </div>
      </nav>

      {/* Atomic Reward Redemption Confirmation Modal */}
      {redeemTarget && (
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
                <p className="mt-1 text-xs text-slate-500">
                  Điểm sẽ được trừ ngay và tạo mã voucher dùng 1 lần.
                </p>
              </div>
              <button
                type="button"
                onClick={() => setRedeemTarget(null)}
                aria-label="Đóng"
                className="flex h-8 w-8 shrink-0 items-center justify-center rounded-full bg-slate-100 text-slate-600"
              >
                <X className="h-4 w-4" />
              </button>
            </div>

            <div className="mt-4 space-y-2.5 rounded-2xl bg-slate-50 p-4 text-sm">
              <div className="flex items-start justify-between gap-3">
                <span className="text-slate-500">Ưu đãi</span>
                <span className="text-right font-semibold text-slate-900 break-words">
                  {redeemTarget.title}
                </span>
              </div>
              <div className="flex items-center justify-between gap-3">
                <span className="text-slate-500">Số điểm đổi</span>
                <span className="font-bold" style={{ color: brandColor }}>
                  -{formatPoints(redeemTarget.pointsCost)} điểm
                </span>
              </div>
              <div className="flex items-center justify-between gap-3 border-t border-slate-200/80 pt-2">
                <span className="text-slate-500">Điểm còn lại dự kiến</span>
                <span className="font-bold text-slate-900">
                  {formatPoints(Math.max(0, spendableBalance - redeemTarget.pointsCost))} điểm
                </span>
              </div>
            </div>

            {redeemError && (
              <div
                role="alert"
                className="mt-3 flex items-start gap-2 rounded-2xl border border-rose-200 bg-rose-50 px-3.5 py-2.5 text-xs text-rose-800"
              >
                <AlertCircle className="mt-0.5 h-4 w-4 shrink-0 text-rose-600" />
                <span className="min-w-0 flex-1 break-words">{redeemError}</span>
              </div>
            )}

            <div className="mt-5 grid grid-cols-2 gap-2.5">
              <button
                type="button"
                disabled={redeemBusy}
                onClick={() => setRedeemTarget(null)}
                className="h-11 rounded-2xl border border-slate-200 bg-white text-sm font-semibold text-slate-700"
              >
                Hủy
              </button>
              <button
                type="button"
                disabled={redeemBusy}
                onClick={() => void handleConfirmRedeem()}
                className="h-11 rounded-2xl text-sm font-semibold transition disabled:opacity-60"
                style={{ backgroundColor: brandColor, color: brandContrastText }}
              >
                {redeemBusy ? 'Đang xử lý...' : 'Xác nhận đổi'}
              </button>
            </div>
          </div>
        </div>
      )}

      {/* Voucher QR Modal */}
      {selectedVoucher && (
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
                <h2
                  id="voucher-modal-title"
                  className="text-base font-bold text-slate-900 break-words"
                >
                  {selectedVoucher.rewardTitle}
                </h2>
              </div>
              <button
                type="button"
                onClick={() => {
                  setSelectedVoucher(null);
                  setJustRedeemed(false);
                }}
                aria-label="Đóng"
                className="flex h-8 w-8 shrink-0 items-center justify-center rounded-full bg-slate-100 text-slate-600"
              >
                <X className="h-4 w-4" />
              </button>
            </div>

            {(() => {
              const badge = mapVoucherStatusBadge(
                selectedVoucher.status,
                selectedVoucher.expiresAt,
                nowMs,
              );
              const isActive = badge.status === 'ACTIVE';
              return (
                <div className="mt-4 flex flex-col items-center rounded-3xl border border-slate-200/80 bg-slate-50/70 p-5 text-center">
                  <div className={isActive ? '' : 'opacity-45 grayscale'}>
                    <QrCodeSvg
                      value={selectedVoucher.code}
                      size={212}
                      label={`Mã voucher ${selectedVoucher.code}`}
                    />
                  </div>

                  <div className="mt-4 flex items-center justify-center gap-2">
                    <span className="font-mono text-xl font-extrabold tracking-widest text-slate-900">
                      {selectedVoucher.code}
                    </span>
                    <button
                      type="button"
                      onClick={() => void handleCopyVoucherCode(selectedVoucher.code)}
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

                  {selectedVoucher.expiresAt && (
                    <p className="mt-1 text-[11px] font-medium text-slate-500">
                      Hạn sử dụng: {formatDateTimeVi(selectedVoucher.expiresAt)}
                    </p>
                  )}
                </div>
              );
            })()}

            <button
              type="button"
              onClick={() => {
                setSelectedVoucher(null);
                setJustRedeemed(false);
              }}
              className="mt-4 h-11 w-full rounded-2xl text-sm font-semibold"
              style={{ backgroundColor: brandColor, color: brandContrastText }}
            >
              Đóng
            </button>
          </div>
        </div>
      )}
    </div>
  );
}
