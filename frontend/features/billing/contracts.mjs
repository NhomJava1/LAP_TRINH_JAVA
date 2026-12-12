import { formatCurrencyMinor } from '../../lib/formatters.mjs';

export { formatCurrencyMinor };

export function billingModeLabel(mode) {
  switch (mode) {
    case 'STRIPE': return 'Thanh toán qua Stripe';
    case 'UNAVAILABLE': return 'Thanh toán chưa khả dụng';
    default: return 'Chưa có thông tin thanh toán';
  }
}

export function checkoutUrlFor(url) {
  if (!url || typeof url !== 'string') return null;
  try {
    const parsed = new URL(url);
    if (parsed.protocol !== 'https:') return null;
    return parsed.toString();
  } catch {
    return null;
  }
}

export function classifyInvoiceStatus(status) {
  switch (status) {
    case 'paid': return 'success';
    case 'failed': return 'danger';
    case 'past_due': return 'warning';
    case 'canceled': return 'neutral';
    case 'open': return 'pending';
    default: return 'neutral';
  }
}

function newPlanChangeKey() {
  if (typeof globalThis !== 'undefined' && globalThis.crypto?.randomUUID) {
    return `plan_${globalThis.crypto.randomUUID()}`;
  }
  return `plan_${Date.now()}_${Math.random().toString(36).slice(2, 10)}`;
}

export function planPlanChangeRequest({ existing, targetPlan }) {
  if (existing && existing.plan === targetPlan) {
    return { plan: targetPlan, idempotencyKey: existing.idempotencyKey };
  }
  return { plan: targetPlan, idempotencyKey: newPlanChangeKey() };
}

export function planChangeState(state) {
  if (!state || typeof state !== 'object') return { kind: 'unknown' };
  if (state.status === 'CHECKOUT_PENDING' && state.checkoutUrl) {
    const safeUrl = checkoutUrlFor(state.checkoutUrl);
    return safeUrl ? { kind: 'checkout', url: safeUrl } : { kind: 'invalid_checkout_url' };
  }
  if (state.changed === true) return { kind: 'changed' };
  return { kind: 'unchanged' };
}

export function isPlanSelectable({ plan, currentPlan, subscriptionStatus, canChange, busy }) {
  if (!canChange || busy) return false;
  const normalized = String(subscriptionStatus ?? '').toLowerCase();
  const hasSubscribedPlan = ['active', 'trialing', 'past_due', 'checkout_pending', 'admin_granted'].includes(normalized);
  if (plan === currentPlan && hasSubscribedPlan) {
    return false;
  }
  return true;
}

export function remainingCheckoutSeconds(checkoutExpiresAt, nowMs = Date.now()) {
  if (!checkoutExpiresAt || typeof checkoutExpiresAt !== 'string') return null;
  const expiresMs = Date.parse(checkoutExpiresAt);
  if (Number.isNaN(expiresMs)) return null;
  return Math.max(0, Math.ceil((expiresMs - nowMs) / 1000));
}

export function formatCountdownSeconds(totalSeconds) {
  if (totalSeconds === null || totalSeconds === undefined || Number.isNaN(Number(totalSeconds))) {
    return '00:00';
  }
  const safeSeconds = Math.max(0, Math.floor(Number(totalSeconds)));
  const minutes = Math.floor(safeSeconds / 60);
  const seconds = safeSeconds % 60;
  return `${String(minutes).padStart(2, '0')}:${String(seconds).padStart(2, '0')}`;
}
