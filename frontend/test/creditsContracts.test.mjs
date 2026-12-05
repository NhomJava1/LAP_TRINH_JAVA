import assert from 'node:assert/strict';
import test from 'node:test';
import { classifySettlementStatus, settlementLabel, transactionTypeLabel } from '../features/credits/contracts.mjs';

test('unknown settlement status stays neutral instead of defaulting to success', () => {
  assert.equal(classifySettlementStatus('SETTLED'), 'success');
  assert.equal(classifySettlementStatus('PENDING'), 'pending');
  assert.equal(classifySettlementStatus('FAILED'), 'danger');
  assert.equal(classifySettlementStatus('PAUSED_GAS_QUOTA'), 'warning');
  assert.equal(classifySettlementStatus('SOMETHING_NEW'), 'neutral');
  assert.equal(classifySettlementStatus(null), 'neutral');
});

test('EXPIRE is not labelled as a redemption', () => {
  assert.equal(transactionTypeLabel('ISSUE'), 'Cấp điểm');
  assert.equal(transactionTypeLabel('REDEEM'), 'Đổi điểm');
  assert.equal(transactionTypeLabel('EXPIRE'), 'Hết hạn');
  assert.equal(transactionTypeLabel('UNKNOWN_TYPE'), 'UNKNOWN_TYPE');
});

test('settlement label reflects the raw status from Core', () => {
  assert.equal(settlementLabel('SETTLED'), 'Đã đối soát trên chuỗi');
  assert.equal(settlementLabel('PENDING'), 'Đang chờ đối soát');
  assert.notEqual(settlementLabel('SETTLED'), settlementLabel('PENDING'));
});
