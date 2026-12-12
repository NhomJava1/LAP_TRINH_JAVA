import assert from 'node:assert/strict';
import test from 'node:test';
import {
  buildCustomerSessionStorageKey,
  computeTierProgress,
  DEFAULT_BRAND_COLOR,
  formatCountdown,
  formatPhoneDisplay,
  formatTransactionPoints,
  getContrastTextColor,
  mapCustomerErrorMessage,
  mapTransactionLabel,
  mapVoucherStatusBadge,
  normalizePhoneInput,
  sanitizeBrandColor,
} from '../features/customer/contracts.mjs';

test('normalizePhoneInput normalizes valid Vietnamese mobile numbers to +84 format', () => {
  assert.equal(normalizePhoneInput('0912345678'), '+84912345678');
  assert.equal(normalizePhoneInput('038.123.4567'), '+84381234567');
  assert.equal(normalizePhoneInput('84 70 123 4567'), '+84701234567');
  assert.equal(normalizePhoneInput('+84 56-123-4567'), '+84561234567');
  assert.equal(normalizePhoneInput('0123456789'), null);
  assert.equal(normalizePhoneInput('09123456'), null);
  assert.equal(normalizePhoneInput(''), null);
  assert.equal(normalizePhoneInput(null), null);
});

test('formatPhoneDisplay formats +84 numbers into readable local spacing', () => {
  assert.equal(formatPhoneDisplay('+84912345678'), '0912 345 678');
  assert.equal(formatPhoneDisplay('0987654321'), '0987 654 321');
});

test('buildCustomerSessionStorageKey isolates customer sessions per tenant slug', () => {
  const keyA = buildCustomerSessionStorageKey('Highlands-Q1');
  const keyB = buildCustomerSessionStorageKey('phuc-long');
  assert.equal(keyA, 'octapoint.customer.session.highlands-q1');
  assert.equal(keyB, 'octapoint.customer.session.phuc-long');
  assert.notEqual(keyA, keyB);
});

test('computeTierProgress handles BRONZE, SILVER, and GOLD tiers accurately', () => {
  const bronze = computeTierProgress({
    tier: 'BRONZE',
    lifetimeEarnedPoints: 250,
    silverThresholdPoints: 500,
    goldThresholdPoints: 2000,
  });
  assert.equal(bronze.tierLabel, 'Hạng Đồng');
  assert.equal(bronze.nextTierLabel, 'Hạng Bạc');
  assert.equal(bronze.pointsToNextTier, 250);
  assert.equal(bronze.progressPercent, 50);
  assert.equal(bronze.isMaxTier, false);

  const silver = computeTierProgress({
    tier: 'SILVER',
    nextTier: 'GOLD',
    pointsToNextTier: 750,
    progressPercent: 50,
    lifetimeEarnedPoints: 1250,
  });
  assert.equal(silver.tierLabel, 'Hạng Bạc');
  assert.equal(silver.nextTierLabel, 'Hạng Vàng');
  assert.equal(silver.pointsToNextTier, 750);
  assert.equal(silver.progressPercent, 50);
  assert.equal(silver.isMaxTier, false);

  const gold = computeTierProgress({
    tier: 'GOLD',
    nextTier: null,
    pointsToNextTier: 0,
    progressPercent: 100,
  });
  assert.equal(gold.tierLabel, 'Hạng Vàng');
  assert.equal(gold.isMaxTier, true);
  assert.equal(gold.progressPercent, 100);
});

test('formatCountdown formats seconds cleanly as mm:ss', () => {
  assert.equal(formatCountdown(60), '01:00');
  assert.equal(formatCountdown(59), '00:59');
  assert.equal(formatCountdown(5), '00:05');
  assert.equal(formatCountdown(0), '00:00');
  assert.equal(formatCountdown(-12), '00:00');
  assert.equal(formatCountdown(Number.NaN), '00:00');
});

test('mapVoucherStatusBadge detects expired ACTIVE vouchers client-side', () => {
  const now = Date.parse('2026-06-01T10:00:00Z');
  const active = mapVoucherStatusBadge('ACTIVE', '2026-06-10T10:00:00Z', now);
  assert.equal(active.status, 'ACTIVE');
  assert.equal(active.tone, 'success');

  const pastDue = mapVoucherStatusBadge('ACTIVE', '2026-05-31T23:59:59Z', now);
  assert.equal(pastDue.status, 'EXPIRED');
  assert.equal(pastDue.tone, 'danger');

  const redeemed = mapVoucherStatusBadge('REDEEMED', '2026-06-10T10:00:00Z', now);
  assert.equal(redeemed.status, 'REDEEMED');
  assert.equal(redeemed.tone, 'neutral');
});

test('mapTransactionLabel & formatTransactionPoints handle consumer transaction types', () => {
  assert.equal(mapTransactionLabel({ type: 'ISSUE', points: 120 }), 'Tích điểm');
  assert.equal(formatTransactionPoints({ type: 'ISSUE', points: 120 }), '+120');

  assert.equal(
    mapTransactionLabel({ type: 'REDEEM', referenceId: 'REWARD:rew_1', points: 100 }),
    'Đổi ưu đãi',
  );
  assert.equal(mapTransactionLabel('REDEEM'), 'Dùng điểm');
  assert.equal(formatTransactionPoints('REDEEM', 100), '-100');

  assert.equal(mapTransactionLabel('EXPIRE'), 'Điểm hết hạn');
  assert.equal(formatTransactionPoints('EXPIRE', 50), '-50');
});

test('sanitizeBrandColor & getContrastTextColor handle hex validation and contrast', () => {
  assert.equal(sanitizeBrandColor('#e11d48'), '#e11d48');
  assert.equal(sanitizeBrandColor('invalid'), DEFAULT_BRAND_COLOR);
  assert.equal(getContrastTextColor('#0f172a'), '#ffffff');
  assert.equal(getContrastTextColor('#fef08a'), '#0f172a');
});

test('mapCustomerErrorMessage hides technical/blockchain jargon from consumers', () => {
  const forbidden = /\b(sui|blockchain|web3|gas|move|wallet|on-chain|onchain)\b/i;
  const codes = [
    'TENANT_NOT_FOUND',
    'INVALID_PHONE',
    'OTP_COOLDOWN',
    'INVALID_OTP',
    'OTP_EXPIRED',
    'OTP_ALREADY_USED',
    'OTP_MAX_ATTEMPTS',
    'AUTH_ACCOUNT_DISABLED',
    'AUTH_REQUIRED',
    'REWARD_INACTIVE',
    'REWARD_OUT_OF_STOCK',
    'INSUFFICIENT_BALANCE',
    'UNKNOWN_CODE',
  ];

  for (const code of codes) {
    const msg = mapCustomerErrorMessage({ code, message: 'raw error' });
    assert.ok(msg.length > 0);
    assert.equal(forbidden.test(msg), false, `Message for ${code} contained forbidden term: ${msg}`);
  }
});
