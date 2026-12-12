import assert from 'node:assert/strict';
import test from 'node:test';
import {
  validateStoreSlug,
  normalizeVoucherCode,
  extractOpqrToken,
  buildRewardPayload,
  validateBrandColor,
  buildBrandingPayload,
} from '../features/rewards/contracts.mjs';

test('validateStoreSlug enforces pattern and reserved list', () => {
  assert.deepEqual(validateStoreSlug(null), { ok: false, error: 'Slug is required' });
  assert.deepEqual(validateStoreSlug(''), { ok: false, error: 'Slug cannot be empty' });
  assert.deepEqual(validateStoreSlug('ab'), { ok: false, error: 'Slug must be 3-50 characters: lowercase letters, numbers, hyphens only' });
  assert.deepEqual(validateStoreSlug('store@name'), { ok: false, error: 'Slug must be 3-50 characters: lowercase letters, numbers, hyphens only' });
  assert.deepEqual(validateStoreSlug('api'), { ok: false, error: 'Slug is reserved: api' });
  assert.deepEqual(validateStoreSlug('  my-store  '), { ok: true, value: 'my-store', error: null });
  assert.deepEqual(validateStoreSlug('shop-123'), { ok: true, value: 'shop-123', error: null });
  assert.deepEqual(validateStoreSlug('a'.repeat(51)), { ok: false, error: 'Slug must be 3-50 characters: lowercase letters, numbers, hyphens only' });
});

test('normalizeVoucherCode uppercases and validates OP-XXXX-XXXX pattern', () => {
  assert.deepEqual(normalizeVoucherCode(null), { ok: false, error: 'Voucher code is required', value: '' });
  assert.deepEqual(normalizeVoucherCode(''), { ok: false, error: 'Voucher code cannot be empty', value: '' });
  assert.deepEqual(normalizeVoucherCode('op-abcd-1234'), { ok: true, value: 'OP-ABCD-1234', error: null });
  assert.deepEqual(normalizeVoucherCode('  OP-ABCD-1234  '), { ok: true, value: 'OP-ABCD-1234', error: null });
  assert.deepEqual(normalizeVoucherCode('OP-ABC-1234'), { ok: false, error: 'Invalid format. Expected OP-XXXX-XXXX', value: 'OP-ABC-1234' });
  assert.deepEqual(normalizeVoucherCode('OP-ABCD1234'), { ok: false, error: 'Invalid format. Expected OP-XXXX-XXXX', value: 'OP-ABCD1234' });
});

test('buildRewardPayload only includes provided fields and coerces types', () => {
  assert.deepEqual(buildRewardPayload({}), {});
  assert.deepEqual(buildRewardPayload({ title: 'Test', pointsCost: '100', stockTotal: '5', active: 'true' }), { title: 'Test', pointsCost: 100, stockTotal: 5, active: true });
  assert.deepEqual(buildRewardPayload({ description: '', imageUrl: 'https://x/y', voucherExpiryDays: '7' }), { description: '', imageUrl: 'https://x/y', voucherExpiryDays: 7 });
  assert.deepEqual(buildRewardPayload({ stockRemaining: '0' }), { stockRemaining: 0 });
});

test('validateBrandColor accepts valid hex and null/empty, rejects invalid', () => {
  assert.deepEqual(validateBrandColor(null), { ok: true, value: null, error: null });
  assert.deepEqual(validateBrandColor(''), { ok: true, value: null, error: null });
  assert.deepEqual(validateBrandColor('#0f766e'), { ok: true, value: '#0f766e', error: null });
  assert.deepEqual(validateBrandColor('#ABCDEF'), { ok: true, value: '#ABCDEF', error: null });
  assert.deepEqual(validateBrandColor('#abc'), { ok: false, error: 'Brand color must be a 6-digit hex color (e.g. #0f766e)', value: '#abc' });
  assert.deepEqual(validateBrandColor('0f766e'), { ok: false, error: 'Brand color must be a 6-digit hex color (e.g. #0f766e)', value: '0f766e' });
  assert.deepEqual(validateBrandColor('#zzzzzz'), { ok: false, error: 'Brand color must be a 6-digit hex color (e.g. #0f766e)', value: '#zzzzzz' });
});

test('buildBrandingPayload includes only defined fields', () => {
  assert.deepEqual(buildBrandingPayload({}), {});
  assert.deepEqual(buildBrandingPayload({ slug: 'shop', brandColor: '#0f766e', logoUrl: 'https://img' }), { slug: 'shop', brandColor: '#0f766e', logoUrl: 'https://img' });
  assert.deepEqual(buildBrandingPayload({ slug: undefined, brandColor: '#123456' }), { brandColor: '#123456' });
});

test('extractOpqrToken extracts and validates OPQR1 tokens cleanly', () => {
  assert.equal(extractOpqrToken(null).ok, false);
  assert.equal(extractOpqrToken('').ok, false);
  assert.equal(extractOpqrToken('OP-ABCD-1234').ok, false);
  assert.deepEqual(
    extractOpqrToken('  OPQR1.dGVuXzEyMyr.c2lnXzQ1Ng==  ').ok,
    false,
  );
  assert.deepEqual(
    extractOpqrToken('  OPQR1.dGVuXzEyM3wweDA.c2lnXzQ1Ng_-  '),
    { ok: true, value: 'OPQR1.dGVuXzEyM3wweDA.c2lnXzQ1Ng_-', error: null },
  );
  assert.deepEqual(
    extractOpqrToken('member:OPQR1.abc_123.xyz-789!'),
    { ok: true, value: 'OPQR1.abc_123.xyz-789', error: null },
  );
});