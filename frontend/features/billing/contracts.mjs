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
  return `plan_${crypto.randomUUID()}`;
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
  const hasSubscribedPlan = ['active', 'trialing', 'past_due', 'checkout_pending'].includes(normalized);
  if (plan === currentPlan && hasSubscribedPlan) {
    return false;
  }
  return true;
}
