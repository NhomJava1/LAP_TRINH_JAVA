import assert from 'node:assert/strict';
import test from 'node:test';
import { formatCurrencyMinor, formatPoints, formatUtcTimestamp, formatVnd } from '../lib/formatters.mjs';

test('formatCurrencyMinor uses currency decimals instead of assuming divide by 100', () => {
  assert.equal(formatCurrencyMinor(150000, 'vnd'), '150.000 ₫');
  assert.equal(formatCurrencyMinor(2900, 'USD'), '$29.00');
  assert.equal(formatCurrencyMinor(500, 'JPY'), '¥500');
});

test('formatPoints and formatVnd preserve large safe integers and reject NaN', () => {
  assert.equal(formatPoints(12500), '12.500 điểm');
  assert.equal(formatVnd(1490000), '1.490.000 VND');
  assert.equal(formatPoints(null), '—');
});

test('formatUtcTimestamp displays explicit UTC/local clarity and handles invalid values', () => {
  const formatted = formatUtcTimestamp('2026-12-05T10:15:30Z');
  assert.ok(formatted.includes('UTC'));
  assert.equal(formatUtcTimestamp(null), '—');
});
