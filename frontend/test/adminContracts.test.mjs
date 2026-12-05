import assert from 'node:assert/strict';
import test from 'node:test';
import { tenantActionLabel, validateGasQuota, auditResultStyle } from '../features/admin/contracts.mjs';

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
