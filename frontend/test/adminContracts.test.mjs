import assert from 'node:assert/strict';
import test from 'node:test';
import {
  auditResultStyle,
  buildGrantPlanRequest,
  subscriptionStatusLabel,
  tenantActionLabel,
  validateGasQuota,
} from '../features/admin/contracts.mjs';

test('tenant actions are explicit and quota rejects unsafe integers', () => {
  assert.equal(tenantActionLabel('APPROVED'), 'Duyệt');
  assert.equal(tenantActionLabel('REJECTED'), 'Từ chối');
  assert.equal(tenantActionLabel('SUSPENDED'), 'Tạm khóa');
  assert.equal(validateGasQuota('1000'), 1000);
  assert.throws(() => validateGasQuota('9007199254740992'));
  assert.throws(() => validateGasQuota('-1'));
});

test('audit result style stays neutral for unknown results', () => {
  assert.equal(auditResultStyle('SUCCESS'), 'success');
  assert.equal(auditResultStyle('REJECTED'), 'danger');
  assert.equal(auditResultStyle('UNKNOWN'), 'neutral');
});

test('buildGrantPlanRequest validates plan and trims optional reason', () => {
  assert.deepEqual(buildGrantPlanRequest({ plan: ' growth ', reason: '  Pilot partner  ' }), {
    plan: 'GROWTH',
    reason: 'Pilot partner',
  });
  assert.deepEqual(buildGrantPlanRequest({ plan: 'STARTER', reason: '   ' }), {
    plan: 'STARTER',
  });
  assert.throws(() => buildGrantPlanRequest({ plan: 'PLATINUM', reason: '' }));
  assert.throws(() => buildGrantPlanRequest({ plan: 'ENTERPRISE', reason: 'a'.repeat(301) }));
});

test('subscriptionStatusLabel formats ADMIN_GRANTED and Stripe statuses cleanly', () => {
  assert.equal(subscriptionStatusLabel('ADMIN_GRANTED'), 'Admin cấp gói');
  assert.equal(subscriptionStatusLabel('active'), 'Đang hoạt động (Stripe)');
  assert.equal(subscriptionStatusLabel('CHECKOUT_PENDING'), 'Đang chờ Checkout');
  assert.equal(subscriptionStatusLabel('NOT_SUBSCRIBED'), 'Chưa đăng ký');
});
