import assert from 'node:assert/strict';
import test from 'node:test';
import { isDefinitiveRejection, planSubmission } from '../features/credits/pendingOperation.mjs';

const pending = {
  kind: 'issue',
  customerId: 'C1',
  orderId: 'ORD-1',
  value: 100000,
  idempotencyKey: 'idem-1',
};

test('a second submit while a pending request exists reuses the same idempotency key and payload', () => {
  const plan = planSubmission({ existing: pending, form: { kind: 'issue', customerId: 'C1', orderId: 'ORD-1', value: 100000 } });
  assert.equal(plan.action, 'retry');
  assert.equal(plan.request.idempotencyKey, 'idem-1');
  assert.equal(plan.request.value, 100000);
});

test('a definitive 422 rejection clears pending so a corrected request gets a new key', () => {
  assert.equal(isDefinitiveRejection(422), true);
  assert.equal(isDefinitiveRejection(400), true);
  assert.equal(isDefinitiveRejection(409), true);
  assert.equal(isDefinitiveRejection(500), false);
  assert.equal(isDefinitiveRejection(503), false);
  assert.equal(isDefinitiveRejection(undefined), false);
});

test('a fresh submission mints a new idempotency key from validated form values', () => {
  const plan = planSubmission({ existing: null, form: { kind: 'redeem', customerId: ' C2 ', orderId: ' ORD-2 ', value: 30 } });
  assert.equal(plan.action, 'create');
  assert.equal(plan.request.customerId, 'C2');
  assert.equal(plan.request.orderId, 'ORD-2');
  assert.equal(plan.request.value, 30);
  assert.ok(typeof plan.request.idempotencyKey === 'string' && plan.request.idempotencyKey.length > 0);
});
