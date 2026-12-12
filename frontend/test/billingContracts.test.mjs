import assert from 'node:assert/strict';
import test from 'node:test';
import {
  billingModeLabel,
  checkoutUrlFor,
  classifyInvoiceStatus,
  formatCountdownSeconds,
  formatCurrencyMinor,
  isPlanSelectable,
  planChangeState,
  planPlanChangeRequest,
  remainingCheckoutSeconds,
} from '../features/billing/contracts.mjs';

test('planPlanChangeRequest reuses idempotency key on retry for same plan and mints new key when plan changes', () => {
  const first = planPlanChangeRequest({ existing: null, targetPlan: 'GROWTH' });
  assert.equal(first.plan, 'GROWTH');
  assert.ok(first.idempotencyKey.startsWith('plan_'));

  const retry = planPlanChangeRequest({ existing: first, targetPlan: 'GROWTH' });
  assert.equal(retry.idempotencyKey, first.idempotencyKey);

  const switched = planPlanChangeRequest({ existing: first, targetPlan: 'ENTERPRISE' });
  assert.equal(switched.plan, 'ENTERPRISE');
  assert.notEqual(switched.idempotencyKey, first.idempotencyKey);
});

test('billing mode label distinguishes STRIPE from UNAVAILABLE without claiming payment', () => {
  assert.equal(billingModeLabel('STRIPE'), 'Thanh toán qua Stripe');
  assert.equal(billingModeLabel('UNAVAILABLE'), 'Thanh toán chưa khả dụng');
  assert.equal(billingModeLabel(null), 'Chưa có thông tin thanh toán');
});

test('checkout URL must be an absolute https URL before it is opened', () => {
  assert.equal(checkoutUrlFor('https://checkout.stripe.com/c/pay/cs_test_1'), 'https://checkout.stripe.com/c/pay/cs_test_1');
  assert.equal(checkoutUrlFor('http://checkout.stripe.com/c/pay/cs_test_1'), null);
  assert.equal(checkoutUrlFor('javascript:alert(1)'), null);
  assert.equal(checkoutUrlFor('/relative/checkout'), null);
  assert.equal(checkoutUrlFor(null), null);
});

test('invoice status classification keeps unknown statuses neutral', () => {
  assert.equal(classifyInvoiceStatus('paid'), 'success');
  assert.equal(classifyInvoiceStatus('failed'), 'danger');
  assert.equal(classifyInvoiceStatus('past_due'), 'warning');
  assert.equal(classifyInvoiceStatus('canceled'), 'neutral');
  assert.equal(classifyInvoiceStatus('open'), 'pending');
  assert.equal(classifyInvoiceStatus('something_else'), 'neutral');
});

test('minor-unit formatting follows currency decimals', () => {
  assert.equal(formatCurrencyMinor(150000, 'vnd'), '150.000 ₫');
  assert.equal(formatCurrencyMinor(2900, 'usd'), '$29.00');
  assert.equal(formatCurrencyMinor(500, 'jpy'), '¥500');
  assert.equal(formatCurrencyMinor(null, 'usd'), '—');
});

test('plan change state distinguishes pending checkout, invalid checkout URL, and completed change', () => {
  assert.deepEqual(
    planChangeState({ status: 'CHECKOUT_PENDING', checkoutUrl: 'https://checkout.stripe.com/x' }),
    { kind: 'checkout', url: 'https://checkout.stripe.com/x' },
  );
  assert.deepEqual(
    planChangeState({ status: 'CHECKOUT_PENDING', checkoutUrl: 'http://insecure.test/x' }),
    { kind: 'invalid_checkout_url' },
  );
  assert.deepEqual(planChangeState({ status: 'active', changed: true }), { kind: 'changed' });
  assert.deepEqual(planChangeState({ status: 'active', changed: false }), { kind: 'unchanged' });
});

test('isPlanSelectable allows subscribing to STARTER when NOT_SUBSCRIBED and disables active current plan', () => {
  assert.equal(
    isPlanSelectable({
      plan: 'STARTER',
      currentPlan: 'STARTER',
      subscriptionStatus: 'NOT_SUBSCRIBED',
      canChange: true,
      busy: false,
    }),
    true,
  );
  assert.equal(
    isPlanSelectable({
      plan: 'STARTER',
      currentPlan: 'STARTER',
      subscriptionStatus: 'active',
      canChange: true,
      busy: false,
    }),
    false,
  );
  assert.equal(
    isPlanSelectable({
      plan: 'GROWTH',
      currentPlan: 'STARTER',
      subscriptionStatus: 'active',
      canChange: true,
      busy: false,
    }),
    true,
  );
  assert.equal(
    isPlanSelectable({
      plan: 'GROWTH',
      currentPlan: 'GROWTH',
      subscriptionStatus: 'ADMIN_GRANTED',
      canChange: true,
      busy: false,
    }),
    false,
  );
  assert.equal(
    isPlanSelectable({
      plan: 'ENTERPRISE',
      currentPlan: 'GROWTH',
      subscriptionStatus: 'ADMIN_GRANTED',
      canChange: true,
      busy: false,
    }),
    true,
  );
});

test('remainingCheckoutSeconds and formatCountdownSeconds compute 5-minute countdown safely', () => {
  const baseMs = Date.parse('2026-12-11T16:00:00.000Z');
  assert.equal(remainingCheckoutSeconds('2026-12-11T16:05:00.000Z', baseMs), 300);
  assert.equal(remainingCheckoutSeconds('2026-12-11T15:59:50.000Z', baseMs), 0);
  assert.equal(remainingCheckoutSeconds(null, baseMs), null);
  assert.equal(remainingCheckoutSeconds('not-a-date', baseMs), null);

  assert.equal(formatCountdownSeconds(300), '05:00');
  assert.equal(formatCountdownSeconds(59), '00:59');
  assert.equal(formatCountdownSeconds(0), '00:00');
  assert.equal(formatCountdownSeconds(-5), '00:00');
});
