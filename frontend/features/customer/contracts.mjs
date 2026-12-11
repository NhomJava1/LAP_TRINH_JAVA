const VN_LOCAL_MOBILE_RE = /^0[35789]\d{8}$/;
const VN_E164_NO_PLUS_RE = /^84[35789]\d{8}$/;
const VN_E164_RE = /^\+84[35789]\d{8}$/;
const HEX_COLOR_RE = /^#[0-9a-fA-F]{6}$/;

export const DEFAULT_BRAND_COLOR = '#087f70';
export const CUSTOMER_SESSION_STORAGE_PREFIX = 'octapoint.customer.session.';

/**
 * Builds the isolated localStorage key for a tenant's consumer session.
 * Never collides with merchant/admin auth storage.
 */
export function buildCustomerSessionStorageKey(tenantSlug) {
  const clean = typeof tenantSlug === 'string' ? tenantSlug.trim().toLowerCase() : '';
  return `${CUSTOMER_SESSION_STORAGE_PREFIX}${clean || 'default'}`;
}

/**
 * Normalizes a Vietnamese mobile number to +84xxxxxxxxx, matching backend PhoneNormalizer.
 * Returns null if the input is not a valid Vietnamese mobile number.
 */
export function normalizePhoneInput(raw) {
  if (typeof raw !== 'string') return null;
  const compact = raw.trim().replace(/[\s.\-()]+/g, '');
  if (!compact) return null;
  if (VN_E164_RE.test(compact)) return compact;
  if (VN_E164_NO_PLUS_RE.test(compact)) return `+${compact}`;
  if (VN_LOCAL_MOBILE_RE.test(compact)) return `+84${compact.slice(1)}`;
  return null;
}

/**
 * Formats +84912345678 into readable Vietnamese local format (0912 345 678).
 */
export function formatPhoneDisplay(phone) {
  if (typeof phone !== 'string' || !phone.trim()) return '';
  const normalized = normalizePhoneInput(phone);
  if (!normalized) return phone.trim();
  const local = `0${normalized.slice(3)}`;
  return `${local.slice(0, 4)} ${local.slice(4, 7)} ${local.slice(7)}`;
}

/**
 * @param {string | null | undefined} color
 */
export function sanitizeBrandColor(color) {
  if (typeof color === 'string' && HEX_COLOR_RE.test(color.trim())) {
    return color.trim();
  }
  return DEFAULT_BRAND_COLOR;
}

/**
 * Returns accessible text color (#ffffff or #0f172a) for a given #RRGGBB background.
 */
export function getContrastTextColor(hexColor) {
  const clean = sanitizeBrandColor(hexColor).slice(1);
  const r = parseInt(clean.slice(0, 2), 16) / 255;
  const g = parseInt(clean.slice(2, 4), 16) / 255;
  const b = parseInt(clean.slice(4, 6), 16) / 255;
  const toLinear = (c) => (c <= 0.03928 ? c / 12.92 : ((c + 0.055) / 1.055) ** 2.4);
  const luminance = 0.2126 * toLinear(r) + 0.7152 * toLinear(g) + 0.0722 * toLinear(b);
  return luminance > 0.42 ? '#0f172a' : '#ffffff';
}

export function mapTierLabel(tier) {
  switch (String(tier || 'BRONZE').toUpperCase()) {
    case 'GOLD':
      return 'Hạng Vàng';
    case 'SILVER':
      return 'Hạng Bạc';
    case 'BRONZE':
    default:
      return 'Hạng Đồng';
  }
}

/**
 * Computes tier progression metrics matching CustomerWalletService.getWallet.
 */
export function computeTierProgress(wallet = {}) {
  const tier = String(wallet?.tier || 'BRONZE').toUpperCase();
  const lifetime = Math.max(0, Number(wallet?.lifetimeEarnedPoints ?? 0) || 0);
  const silverThreshold = Math.max(
    1,
    Number(wallet?.silverThresholdPoints ?? wallet?.rules?.silverThresholdPoints ?? 500) || 500,
  );
  const goldThreshold = Math.max(
    silverThreshold,
    Number(wallet?.goldThresholdPoints ?? wallet?.rules?.goldThresholdPoints ?? 2000) || 2000,
  );

  let nextTier = wallet?.nextTier !== undefined ? wallet.nextTier : null;
  let pointsToNextTier = wallet?.pointsToNextTier !== undefined ? Number(wallet.pointsToNextTier) : null;
  let progressPercent = wallet?.progressPercent !== undefined ? Number(wallet.progressPercent) : null;

  if (nextTier === null && tier !== 'GOLD' && wallet?.nextTier === undefined) {
    nextTier = tier === 'BRONZE' ? 'SILVER' : 'GOLD';
  }

  if (pointsToNextTier === null || Number.isNaN(pointsToNextTier)) {
    if (tier === 'BRONZE') {
      pointsToNextTier = Math.max(0, silverThreshold - lifetime);
    } else if (tier === 'SILVER') {
      pointsToNextTier = Math.max(0, goldThreshold - lifetime);
    } else {
      pointsToNextTier = 0;
    }
  }

  if (progressPercent === null || Number.isNaN(progressPercent)) {
    if (tier === 'BRONZE') {
      progressPercent = Math.min(100, Math.max(0, Math.round((lifetime * 100) / silverThreshold)));
    } else if (tier === 'SILVER') {
      const span = Math.max(1, goldThreshold - silverThreshold);
      progressPercent = goldThreshold <= silverThreshold
        ? 100
        : Math.min(100, Math.max(0, Math.round(((lifetime - silverThreshold) * 100) / span)));
    } else {
      progressPercent = 100;
    }
  }

  const clampedPercent = Math.min(100, Math.max(0, Math.round(progressPercent)));

  return {
    tier,
    tierLabel: mapTierLabel(tier),
    nextTier: nextTier ? String(nextTier).toUpperCase() : null,
    nextTierLabel: nextTier ? mapTierLabel(nextTier) : null,
    pointsToNextTier: Math.max(0, Math.round(pointsToNextTier)),
    progressPercent: clampedPercent,
    isMaxTier: tier === 'GOLD' || !nextTier,
  };
}

/**
 * Formats seconds as mm:ss (e.g., 60 -> "01:00", 5 -> "00:05").
 */
export function formatCountdown(totalSeconds) {
  const safe = Number.isFinite(Number(totalSeconds)) ? Math.max(0, Math.floor(Number(totalSeconds))) : 0;
  const minutes = Math.floor(safe / 60);
  const seconds = safe % 60;
  return `${String(minutes).padStart(2, '0')}:${String(seconds).padStart(2, '0')}`;
}

/**
 * Maps a voucher status + optional expiresAt timestamp into a consumer badge descriptor.
 * @param {string} status
 * @param {string | null} [expiresAt]
 * @param {number} [nowMs]
 */
export function mapVoucherStatusBadge(status, expiresAt = null, nowMs = Date.now()) {
  let effectiveStatus = String(status || 'UNKNOWN').toUpperCase();
  if (effectiveStatus === 'ACTIVE' && expiresAt) {
    const expiryMs = Date.parse(expiresAt);
    if (Number.isFinite(expiryMs) && expiryMs <= nowMs) {
      effectiveStatus = 'EXPIRED';
    }
  }

  switch (effectiveStatus) {
    case 'ACTIVE':
      return { status: 'ACTIVE', label: 'Chưa sử dụng', tone: 'success' };
    case 'REDEEMED':
      return { status: 'REDEEMED', label: 'Đã sử dụng', tone: 'neutral' };
    case 'EXPIRED':
      return { status: 'EXPIRED', label: 'Hết hạn', tone: 'danger' };
    default:
      return { status: effectiveStatus, label: 'Không xác định', tone: 'neutral' };
  }
}

/**
 * Maps a consumer transaction type or DTO into a clean Vietnamese label.
 */
export function mapTransactionLabel(txOrType) {
  const isObject = txOrType && typeof txOrType === 'object';
  const type = String(isObject ? txOrType.type : txOrType || '').toUpperCase();
  const referenceId = isObject && typeof txOrType.referenceId === 'string' ? txOrType.referenceId : '';

  switch (type) {
    case 'ISSUE':
      return 'Tích điểm';
    case 'REDEEM':
      return referenceId.startsWith('REWARD:') ? 'Đổi ưu đãi' : 'Dùng điểm';
    case 'EXPIRE':
      return 'Điểm hết hạn';
    default:
      return 'Giao dịch điểm';
  }
}

/**
 * @param {string | { type?: string; points?: number; referenceId?: string | null }} txOrType
 * @param {number} [maybePoints]
 */
export function formatTransactionPoints(txOrType, maybePoints) {
  const isObject = txOrType && typeof txOrType === 'object';
  const type = String(isObject ? txOrType.type : txOrType || '').toUpperCase();
  const rawPoints = Math.abs(Number(isObject ? txOrType.points : maybePoints) || 0);
  const formatted = rawPoints.toLocaleString('vi-VN');
  if (type === 'ISSUE') return `+${formatted}`;
  if (type === 'REDEEM' || type === 'EXPIRE') return `-${formatted}`;
  return formatted;
}

export function formatPoints(value) {
  const num = Number(value) || 0;
  return num.toLocaleString('vi-VN');
}

export function formatVnd(value) {
  const num = Number(value) || 0;
  return `${num.toLocaleString('vi-VN')}đ`;
}

/**
 * @param {string | null | undefined} isoString
 */
export function formatDateTimeVi(isoString) {
  if (!isoString) return '';
  const time = Date.parse(isoString);
  if (!Number.isFinite(time)) return '';
  return new Intl.DateTimeFormat('vi-VN', {
    day: '2-digit',
    month: '2-digit',
    year: 'numeric',
    hour: '2-digit',
    minute: '2-digit',
  }).format(new Date(time));
}

/**
 * @param {string | null | undefined} isoString
 */
export function formatDateVi(isoString) {
  if (!isoString) return '';
  const time = Date.parse(isoString);
  if (!Number.isFinite(time)) return '';
  return new Intl.DateTimeFormat('vi-VN', {
    day: '2-digit',
    month: '2-digit',
    year: 'numeric',
  }).format(new Date(time));
}

export function createIdempotencyKey() {
  if (typeof globalThis !== 'undefined' && globalThis.crypto?.randomUUID) {
    return `cust-${globalThis.crypto.randomUUID()}`;
  }
  return `cust-${Date.now()}-${Math.random().toString(36).slice(2, 10)}`;
}

/**
 * Maps backend error codes to clean consumer-friendly Vietnamese messages.
 * @param {unknown} error
 */
export function mapCustomerErrorMessage(error) {
  const errObj = error && typeof error === 'object' ? /** @type {{ code?: unknown; message?: unknown }} */ (error) : null;
  const code = typeof errObj?.code === 'string' ? errObj.code : '';
  switch (code) {
    case 'TENANT_NOT_FOUND':
      return 'Cửa hàng không tồn tại hoặc chưa kích hoạt chương trình thành viên.';
    case 'INVALID_PHONE':
      return 'Số điện thoại Việt Nam chưa đúng định dạng (ví dụ: 0912 345 678).';
    case 'OTP_COOLDOWN':
      return 'Vui lòng chờ thêm vài giây trước khi yêu cầu mã OTP mới.';
    case 'INVALID_OTP':
      return 'Mã OTP không chính xác. Vui lòng kiểm tra lại.';
    case 'OTP_EXPIRED':
      return 'Mã OTP đã hết hạn. Vui lòng yêu cầu mã mới.';
    case 'OTP_ALREADY_USED':
      return 'Mã OTP này đã được sử dụng. Vui lòng yêu cầu mã mới.';
    case 'OTP_MAX_ATTEMPTS':
      return 'Bạn đã nhập sai quá số lần cho phép. Vui lòng yêu cầu mã OTP mới.';
    case 'AUTH_ACCOUNT_DISABLED':
      return 'Tài khoản thành viên hiện đang tạm khóa.';
    case 'AUTH_REQUIRED':
      return 'Phiên đăng nhập đã hết hạn. Vui lòng đăng nhập lại.';
    case 'REWARD_INACTIVE':
      return 'Ưu đãi này hiện đã tạm ngừng áp dụng.';
    case 'REWARD_OUT_OF_STOCK':
      return 'Rất tiếc, ưu đãi này vừa hết lượt đổi.';
    case 'INSUFFICIENT_BALANCE':
      return 'Số điểm hiện tại của bạn chưa đủ để đổi ưu đãi này.';
    default:
      if (typeof errObj?.message === 'string' && errObj.message.trim()) {
        return 'Không thể hoàn tất thao tác lúc này. Vui lòng thử lại.';
      }
      return 'Có lỗi kết nối xảy ra. Vui lòng thử lại sau.';
  }
}
