'use client';

import { useCallback, useEffect, useState } from 'react';
import {
  clearCustomerSession, fetchCustomerRewards, fetchCustomerTransactions, fetchCustomerVouchers,
  fetchCustomerWallet, fetchPublicStorefront, loadCustomerSession, logoutCustomer,
  requestCustomerOtp, verifyCustomerOtp,
} from '@/lib/customerApi';
import { mapCustomerErrorMessage, normalizePhoneInput } from '@/features/customer/contracts.mjs';
import type { CustomerSession, CustomerTransactionDto, CustomerWalletDto, PublicStorefrontDto, RewardDto, VoucherDto } from '@/lib/customerApi';
import type { AuthState, CustomerWalletSession, MainTab, VoucherSubTab } from './types';

export function useCustomerWalletSession(tenantSlug: string): CustomerWalletSession {
  const [storefront, setStorefront] = useState<PublicStorefrontDto | null>(null);
  const [storefrontLoading, setStorefrontLoading] = useState(true);
  const [storefrontError, setStorefrontError] = useState<'not_found' | 'network' | null>(null);
  const [session, setSession] = useState<CustomerSession | null>(() => loadCustomerSession(tenantSlug));
  const authReady = true;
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
  const [activeTab, setActiveTab] = useState<MainTab>('card');
  const [voucherSubTab, setVoucherSubTab] = useState<VoucherSubTab>('vouchers');
  const [wallet, setWallet] = useState<CustomerWalletDto | null>(null);
  const [rewards, setRewards] = useState<RewardDto[]>([]);
  const [vouchers, setVouchers] = useState<VoucherDto[]>([]);
  const [transactions, setTransactions] = useState<CustomerTransactionDto[]>([]);
  const [portalLoading, setPortalLoading] = useState(false);
  const [portalError, setPortalError] = useState<string | null>(null);
  const [nowMs, setNowMs] = useState(0);

  const expireSession = useCallback(() => {
    clearCustomerSession(tenantSlug);
    setSession(null);
    setWallet(null);
    setAuthError('Phiên đăng nhập đã hết hạn. Vui lòng đăng nhập lại.');
  }, [tenantSlug]);

  const clearSessionSilently = useCallback(() => {
    clearCustomerSession(tenantSlug);
    setSession(null);
    setWallet(null);
  }, [tenantSlug]);

  useEffect(() => {
    if (!tenantSlug) return;
    let cancelled = false;
    const controller = new AbortController();
    fetchPublicStorefront(tenantSlug, controller.signal).then((data) => {
      if (cancelled) return;
      setStorefront(data);
      setRewards(Array.isArray(data.rewards) ? data.rewards : []);
    }).catch((err: unknown) => {
      if (cancelled) return;
      const apiErr = err as { status?: number; code?: string };
      setStorefrontError(apiErr?.status === 404 || apiErr?.code === 'TENANT_NOT_FOUND' ? 'not_found' : 'network');
    }).finally(() => { if (!cancelled) setStorefrontLoading(false); });
    return () => { cancelled = true; controller.abort(); };
  }, [tenantSlug]);

  const loadAuthenticatedData = useCallback(async () => {
    if (!tenantSlug || !session?.token) return;
    setPortalLoading(true);
    setPortalError(null);
    try {
      const [walletRes, rewardsRes, vouchersRes, txRes] = await Promise.all([
        fetchCustomerWallet(tenantSlug), fetchCustomerRewards(tenantSlug), fetchCustomerVouchers(tenantSlug),
        fetchCustomerTransactions(tenantSlug, 0, 50),
      ]);
      setWallet(walletRes);
      setRewards(Array.isArray(rewardsRes) ? rewardsRes : []);
      setVouchers(Array.isArray(vouchersRes) ? vouchersRes : []);
      setTransactions(Array.isArray(txRes) ? txRes : []);
      setNowMs(Date.now());
    } catch (err: unknown) {
      if ((err as { status?: number })?.status === 401) expireSession();
      else setPortalError(mapCustomerErrorMessage(err));
    } finally { setPortalLoading(false); }
  }, [tenantSlug, session?.token, expireSession]);

  useEffect(() => {
    if (!tenantSlug || !session?.token || !storefront) return;
    let cancelled = false;
    const controller = new AbortController();
    Promise.all([
      fetchCustomerWallet(tenantSlug, controller.signal), fetchCustomerRewards(tenantSlug, controller.signal),
      fetchCustomerVouchers(tenantSlug, controller.signal), fetchCustomerTransactions(tenantSlug, 0, 50, controller.signal),
    ]).then(([walletRes, rewardsRes, vouchersRes, txRes]) => {
      if (cancelled) return;
      setWallet(walletRes); setRewards(Array.isArray(rewardsRes) ? rewardsRes : []);
      setVouchers(Array.isArray(vouchersRes) ? vouchersRes : []); setTransactions(Array.isArray(txRes) ? txRes : []);
      setPortalError(null); setNowMs(Date.now());
    }).catch((err: unknown) => {
      if (cancelled || controller.signal.aborted) return;
      if ((err as { status?: number })?.status === 401) expireSession();
      else setPortalError(mapCustomerErrorMessage(err));
    });
    return () => { cancelled = true; controller.abort(); };
  }, [tenantSlug, session?.token, storefront, expireSession]);

  useEffect(() => {
    if (resendCooldown <= 0) return;
    const timer = window.setInterval(() => setResendCooldown((prev) => prev <= 1 ? 0 : prev - 1), 1000);
    return () => window.clearInterval(timer);
  }, [resendCooldown]);

  const handleRequestOtp = async (event?: { preventDefault: () => void }) => {
    event?.preventDefault(); setAuthError(null);
    const normalized = normalizePhoneInput(phoneInput);
    if (!normalized) { setAuthError('Vui lòng nhập số điện thoại di động Việt Nam hợp lệ (ví dụ: 0912 345 678).'); return; }
    setAuthBusy(true);
    try {
      const res = await requestCustomerOtp(tenantSlug, normalized);
      setNormalizedPhone(normalized); setChallengeId(res.challengeId); setDevOtp(res.devOtp ?? null);
      setOtpInput(''); setAuthStep('otp'); setResendCooldown(30);
    } catch (err: unknown) { setAuthError(mapCustomerErrorMessage(err)); }
    finally { setAuthBusy(false); }
  };

  const handleVerifyOtp = async (event: { preventDefault: () => void }) => {
    event.preventDefault(); setAuthError(null);
    const cleanOtp = otpInput.replace(/\s+/g, '');
    if (cleanOtp.length < 4) { setAuthError('Vui lòng nhập đầy đủ mã xác thực OTP.'); return; }
    setAuthBusy(true);
    try {
      const res = await verifyCustomerOtp(tenantSlug, { challengeId, code: cleanOtp, displayName: displayNameInput.trim() || undefined });
      setSession({ token: res.token, customer: res.customer }); setActiveTab('card');
      setOtpInput(''); setDevOtp(null);
    } catch (err: unknown) { setAuthError(mapCustomerErrorMessage(err)); }
    finally { setAuthBusy(false); }
  };

  const handleLogout = async () => {
    await logoutCustomer(tenantSlug); setSession(null); setWallet(null); setVouchers([]); setTransactions([]);
    setAuthStep('phone'); setOtpInput(''); setDevOtp(null); setAuthError(null);
  };

  const auth: AuthState = { authStep, phoneInput, normalizedPhone, challengeId, otpInput, displayNameInput, devOtp, resendCooldown, authBusy, authError };
  return {
    tenantSlug, storefront, storefrontLoading, storefrontError, session, authReady, auth,
    setAuthError, setPhoneInput, setOtpInput, setDisplayNameInput,
    backToPhoneStep: () => { setAuthStep('phone'); setAuthError(null); setDevOtp(null); },
    activeTab, setActiveTab, voucherSubTab, setVoucherSubTab, wallet, rewards, vouchers, transactions,
    portalLoading, portalError, nowMs, loadAuthenticatedData, handleRequestOtp, handleVerifyOtp, handleLogout, expireSession, clearSessionSilently,
  };
}
