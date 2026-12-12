import { createApiFetcher } from './apiCore.mjs';
import { ApiError } from './apiError.mjs';
import { buildCustomerSessionStorageKey } from '@/features/customer/contracts.mjs';

const publicApiUrl =
  typeof process !== 'undefined' && process.env
    ? process.env.NEXT_PUBLIC_API_URL
    : undefined;

const internalServerApiUrl =
  typeof process !== 'undefined' && process.env
    ? process.env.INTERNAL_API_URL
    : undefined;

export const API_BASE = publicApiUrl
  ? publicApiUrl.replace(/\/+$/, '')
  : typeof window !== 'undefined'
    ? ''
    : (internalServerApiUrl || 'http://127.0.0.1:8080').replace(/\/+$/, '');

export interface PublicTenantDto {
  id: string;
  name: string;
  slug: string;
  brandColor: string | null;
  logoUrl: string | null;
}

export interface ConsumerRuleDto {
  earnVndPerPoint: number;
  redeemValueVndPerPoint: number;
  pointExpiryDays: number;
  silverThresholdPoints: number;
  goldThresholdPoints: number;
  silverMultiplier: number;
  goldMultiplier: number;
}

export interface RewardDto {
  id: string;
  tenantId: string;
  title: string;
  description: string | null;
  pointsCost: number;
  imageUrl: string | null;
  stockTotal: number | null;
  stockRemaining: number | null;
  voucherExpiryDays: number;
  active: boolean;
  createdAt: string | null;
  updatedAt: string | null;
}

export interface PublicStorefrontDto {
  tenant: PublicTenantDto;
  rules: ConsumerRuleDto;
  rewards: RewardDto[];
}

export interface CustomerProfileDto {
  id?: string;
  accountId?: string | null;
  customerId: string;
  phone: string;
  displayName: string | null;
  tenantId?: string;
  tenantSlug?: string;
}

export interface CustomerSession {
  token: string;
  customer: CustomerProfileDto;
}

export interface OtpChallengeResponseDto {
  challengeId: string;
  expiresInSeconds: number;
  devOtp?: string;
}

export interface AuthVerifyResponseDto {
  token: string;
  customer: CustomerProfileDto;
}

export interface CustomerWalletDto {
  customer: CustomerProfileDto;
  tenant: PublicTenantDto;
  balance: number;
  spendableBalance: number;
  lifetimeEarnedPoints: number;
  tier: string;
  nextTier: string | null;
  pointsToNextTier: number;
  progressPercent: number;
  rules: ConsumerRuleDto;
}

export interface DynamicQrResponseDto {
  qrToken: string;
  expiresAt: string;
  ttlSeconds: number;
}

export interface VoucherDto {
  id: string;
  tenantId: string;
  customerId: string;
  rewardId: string;
  rewardTitle: string;
  code: string;
  pointsSpent: number;
  ledgerTxId: string;
  status: 'ACTIVE' | 'REDEEMED' | 'EXPIRED' | string;
  expiresAt: string | null;
  redeemedAt: string | null;
  redeemedBy: string | null;
  createdAt: string | null;
  remainingBalance?: number;
  balance?: number;
}

export interface CustomerTransactionDto {
  transactionId: string;
  type: string;
  points: number;
  amountVnd: number | null;
  referenceId: string | null;
  appliedTier: string | null;
  expiresAt: string | null;
  createdAt: string | null;
}

export function getCustomerSessionKey(tenantSlug: string): string {
  return buildCustomerSessionStorageKey(tenantSlug);
}

export function loadCustomerSession(tenantSlug: string): CustomerSession | null {
  if (typeof window === 'undefined') return null;
  try {
    const raw = window.localStorage.getItem(getCustomerSessionKey(tenantSlug));
    if (!raw) return null;
    const parsed = JSON.parse(raw) as Partial<CustomerSession>;
    if (!parsed || typeof parsed.token !== 'string' || !parsed.token.trim()) {
      return null;
    }
    if (!parsed.customer || typeof parsed.customer !== 'object') {
      return null;
    }
    return {
      token: parsed.token,
      customer: parsed.customer,
    };
  } catch {
    return null;
  }
}

export function saveCustomerSession(tenantSlug: string, session: CustomerSession): void {
  if (typeof window === 'undefined') return;
  try {
    window.localStorage.setItem(getCustomerSessionKey(tenantSlug), JSON.stringify(session));
  } catch {
    // Ignore storage quota or private browsing write failures
  }
}

export function clearCustomerSession(tenantSlug: string): void {
  if (typeof window === 'undefined') return;
  try {
    window.localStorage.removeItem(getCustomerSessionKey(tenantSlug));
  } catch {
    // Ignore storage access errors
  }
}

export function getCustomerToken(tenantSlug: string): string | null {
  return loadCustomerSession(tenantSlug)?.token ?? null;
}

const publicFetch = createApiFetcher({
  baseUrl: API_BASE,
  getToken: () => null,
  onUnauthorized: () => {},
});

function createTenantCustomerFetcher(tenantSlug: string) {
  return createApiFetcher({
    baseUrl: API_BASE,
    getToken: () => getCustomerToken(tenantSlug),
    onUnauthorized: () => {
      clearCustomerSession(tenantSlug);
    },
  });
}

export async function fetchPublicStorefront(
  tenantSlug: string,
  signal?: AbortSignal,
): Promise<PublicStorefrontDto> {
  return publicFetch(`/api/public/c/${encodeURIComponent(tenantSlug)}`, {
    method: 'GET',
    signal,
  }) as Promise<PublicStorefrontDto>;
}

export async function requestCustomerOtp(
  tenantSlug: string,
  phone: string,
): Promise<OtpChallengeResponseDto> {
  return publicFetch(`/api/public/c/${encodeURIComponent(tenantSlug)}/auth/request-otp`, {
    method: 'POST',
    body: JSON.stringify({ phone }),
  }) as Promise<OtpChallengeResponseDto>;
}

export async function verifyCustomerOtp(
  tenantSlug: string,
  payload: { challengeId: string; code: string; displayName?: string },
): Promise<AuthVerifyResponseDto> {
  const res = (await publicFetch(
    `/api/public/c/${encodeURIComponent(tenantSlug)}/auth/verify-otp`,
    {
      method: 'POST',
      body: JSON.stringify(payload),
    },
  )) as AuthVerifyResponseDto;

  if (res?.token && res?.customer) {
    saveCustomerSession(tenantSlug, {
      token: res.token,
      customer: res.customer,
    });
  }
  return res;
}

export async function logoutCustomer(tenantSlug: string): Promise<void> {
  const fetcher = createTenantCustomerFetcher(tenantSlug);
  try {
    if (getCustomerToken(tenantSlug)) {
      await fetcher('/api/customer/auth/logout', { method: 'POST' });
    }
  } catch {
    // Always clear local session even if token was already expired/revoked
  } finally {
    clearCustomerSession(tenantSlug);
  }
}

export async function fetchCustomerWallet(
  tenantSlug: string,
  signal?: AbortSignal,
): Promise<CustomerWalletDto> {
  const fetcher = createTenantCustomerFetcher(tenantSlug);
  return fetcher('/api/customer/wallet', { method: 'GET', signal }) as Promise<CustomerWalletDto>;
}

export async function generateMemberQrToken(
  tenantSlug: string,
  signal?: AbortSignal,
): Promise<DynamicQrResponseDto> {
  const fetcher = createTenantCustomerFetcher(tenantSlug);
  return fetcher('/api/customer/qr-token', {
    method: 'POST',
    signal,
  }) as Promise<DynamicQrResponseDto>;
}

export async function fetchCustomerRewards(
  tenantSlug: string,
  signal?: AbortSignal,
): Promise<RewardDto[]> {
  const fetcher = createTenantCustomerFetcher(tenantSlug);
  return fetcher('/api/customer/rewards', { method: 'GET', signal }) as Promise<RewardDto[]>;
}

export async function fetchCustomerVouchers(
  tenantSlug: string,
  signal?: AbortSignal,
): Promise<VoucherDto[]> {
  const fetcher = createTenantCustomerFetcher(tenantSlug);
  return fetcher('/api/customer/vouchers', { method: 'GET', signal }) as Promise<VoucherDto[]>;
}

export async function fetchCustomerTransactions(
  tenantSlug: string,
  page = 0,
  size = 50,
  signal?: AbortSignal,
): Promise<CustomerTransactionDto[]> {
  const fetcher = createTenantCustomerFetcher(tenantSlug);
  return fetcher(`/api/customer/transactions?page=${page}&size=${size}`, {
    method: 'GET',
    signal,
  }) as Promise<CustomerTransactionDto[]>;
}

export async function redeemCustomerReward(
  tenantSlug: string,
  rewardId: string,
  idempotencyKey: string,
): Promise<VoucherDto> {
  const fetcher = createTenantCustomerFetcher(tenantSlug);
  return fetcher(`/api/customer/rewards/${encodeURIComponent(rewardId)}/redeem`, {
    method: 'POST',
    headers: {
      'Idempotency-Key': idempotencyKey,
    },
  }) as Promise<VoucherDto>;
}

export { ApiError };
