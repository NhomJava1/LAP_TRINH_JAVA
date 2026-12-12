import type { ConsumerRuleDto, CustomerSession, CustomerTransactionDto, CustomerWalletDto, DynamicQrResponseDto, PublicTenantDto, RewardDto, VoucherDto } from '@/lib/customerApi';

export type MainTab = 'card' | 'rewards' | 'vouchers';
export type VoucherSubTab = 'vouchers' | 'history';

export type BrandTheme = {
  brandColor: string;
  brandContrastText: string;
};

export type StorefrontContext = BrandTheme & {
  tenant: PublicTenantDto;
  rules: ConsumerRuleDto | null;
};

export type AuthState = {
  authStep: 'phone' | 'otp';
  phoneInput: string;
  normalizedPhone: string;
  challengeId: string;
  otpInput: string;
  displayNameInput: string;
  devOtp: string | null;
  resendCooldown: number;
  authBusy: boolean;
  authError: string | null;
};

export type AuthInputActions = {
  onChangePhone: (value: string) => void;
  onChangeOtp: (value: string) => void;
  onChangeDisplayName: (value: string) => void;
  onBackToPhone: () => void;
};

export type CustomerWalletSession = {
  tenantSlug: string;
  storefront: import('@/lib/customerApi').PublicStorefrontDto | null;
  storefrontLoading: boolean;
  storefrontError: 'not_found' | 'network' | null;
  session: CustomerSession | null;
  authReady: boolean;
  auth: AuthState;
  setAuthError: (message: string | null) => void;
  setPhoneInput: (value: string) => void;
  setOtpInput: (value: string) => void;
  setDisplayNameInput: (value: string) => void;
  backToPhoneStep: () => void;
  activeTab: MainTab;
  setActiveTab: (tab: MainTab) => void;
  voucherSubTab: VoucherSubTab;
  setVoucherSubTab: (tab: VoucherSubTab) => void;
  wallet: CustomerWalletDto | null;
  rewards: RewardDto[];
  vouchers: VoucherDto[];
  transactions: CustomerTransactionDto[];
  portalLoading: boolean;
  portalError: string | null;
  nowMs: number;
  loadAuthenticatedData: () => Promise<void>;
  handleRequestOtp: (event?: { preventDefault: () => void }) => Promise<void>;
  handleVerifyOtp: (event: { preventDefault: () => void }) => Promise<void>;
  handleLogout: () => Promise<void>;
  expireSession: () => void;
  clearSessionSilently: () => void;
};

export type DynamicQrState = {
  qrData: DynamicQrResponseDto | null;
  qrRemainingSeconds: number;
  qrLoading: boolean;
  qrError: string | null;
  refreshDynamicQr: () => Promise<void>;
};
