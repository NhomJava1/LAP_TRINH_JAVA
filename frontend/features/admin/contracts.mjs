export function tenantActionLabel(status) {
  switch (status) {
    case 'APPROVED': return 'Duyệt';
    case 'REJECTED': return 'Từ chối';
    case 'SUSPENDED': return 'Tạm khóa';
    default: return 'Không rõ';
  }
}

export function validateGasQuota(raw) {
  const value = Number(raw);
  if (!Number.isSafeInteger(value) || value < 0) {
    throw new Error('Gas quota phải là số nguyên không âm trong giới hạn an toàn.');
  }
  return value;
}

export function auditResultStyle(result) {
  switch (result) {
    case 'SUCCESS': return 'success';
    case 'REJECTED': return 'danger';
    default: return 'neutral';
  }
}

export function settlementStatusStyle(status) {
  switch (status) {
    case 'SETTLED': return 'success';
    case 'PENDING': return 'pending';
    case 'PAUSED_GAS_QUOTA': return 'warning';
    case 'FAILED': return 'danger';
    default: return 'neutral';
  }
}

export function buildFraudReviewRequest({ action, reason, expectedVersion }) {
  const normalizedAction = String(action ?? '').trim().toUpperCase();
  if (!['RELEASE', 'REJECT', 'DISMISS'].includes(normalizedAction)) {
    throw new Error('Hành động xử lý phải là RELEASE, REJECT hoặc DISMISS.');
  }
  const cleanReason = String(reason ?? '').trim();
  if (cleanReason.length < 3) {
    throw new Error('Vui lòng nhập lý do tối thiểu 3 ký tự.');
  }
  const payload = { action: normalizedAction, reason: cleanReason };
  if (expectedVersion !== undefined && expectedVersion !== null) {
    payload.expectedVersion = Number(expectedVersion);
  }
  return payload;
}

export function anomalyStatusStyle(status) {
  switch (status) {
    case 'OPEN':
      return 'warning';
    case 'RELEASED':
    case 'DISMISSED':
      return 'success';
    case 'REJECTED':
      return 'danger';
    default:
      return 'neutral';
  }
}

export function formatMinorCurrency(amountMinor, currency = 'usd') {
  const minor = Number(amountMinor ?? 0);
  const code = String(currency || 'usd').toUpperCase();
  const value = Number.isFinite(minor) ? minor / 100 : 0;
  return `${value.toLocaleString('en-US', { minimumFractionDigits: 2, maximumFractionDigits: 2 })} ${code}`;
}

export function normalizeAdminBillingOverview(raw = {}) {
  const rev = raw?.collectedRevenueByCurrencyMinor ?? {};
  return {
    provider: raw?.provider ?? 'UNAVAILABLE',
    collectedRevenueByCurrencyMinor: rev,
    succeededPaymentsCount: Number(raw?.succeededPaymentsCount ?? 0),
    failedPaymentsCount: Number(raw?.failedPaymentsCount ?? 0),
    totalSubscribedAccounts: Number(raw?.totalSubscribedAccounts ?? 0),
    subscriptionStatusCounts: raw?.subscriptionStatusCounts ?? {},
    invoiceCountsByStatus: raw?.invoiceCountsByStatus ?? {},
  };
}

export const ALLOWED_SUBSCRIPTION_PLANS = ['STARTER', 'GROWTH', 'ENTERPRISE'];

export function buildGrantPlanRequest({ plan, reason }) {
  const normalizedPlan = String(plan ?? '').trim().toUpperCase();
  if (!ALLOWED_SUBSCRIPTION_PLANS.includes(normalizedPlan)) {
    throw new Error('Gói cước phải là STARTER, GROWTH hoặc ENTERPRISE.');
  }
  const cleanReason = typeof reason === 'string' ? reason.trim() : '';
  if (cleanReason.length > 300) {
    throw new Error('Lý do cấp gói tối đa 300 ký tự.');
  }
  return cleanReason ? { plan: normalizedPlan, reason: cleanReason } : { plan: normalizedPlan };
}

export function subscriptionStatusLabel(status) {
  switch (status) {
    case 'ADMIN_GRANTED':
      return 'Admin cấp gói';
    case 'active':
      return 'Đang hoạt động (Stripe)';
    case 'trialing':
      return 'Dùng thử (Stripe)';
    case 'past_due':
      return 'Quá hạn thanh toán';
    case 'CHECKOUT_PENDING':
      return 'Đang chờ Checkout';
    case 'NOT_SUBSCRIBED':
      return 'Chưa đăng ký';
    case 'canceled':
      return 'Đã hủy';
    default:
      return status || 'Chưa đăng ký';
  }
}
