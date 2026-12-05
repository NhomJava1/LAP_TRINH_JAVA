import assert from 'node:assert/strict';
import test from 'node:test';
import { tenantStatusLabel, tenantStatusBadge, tenantStatusNotice } from '../features/auth/contracts.mjs';

test('tenantStatusLabel gives Vietnamese labels for each status', () => {
  assert.equal(tenantStatusLabel('PENDING'), 'Đang chờ duyệt');
  assert.equal(tenantStatusLabel('APPROVED'), 'Đã duyệt');
  assert.equal(tenantStatusLabel('REJECTED'), 'Bị từ chối');
  assert.equal(tenantStatusLabel('SUSPENDED'), 'Đã tạm khóa');
  assert.equal(tenantStatusLabel(null), 'Không xác định');
});

test('tenantStatusBadge maps status to variant classes', () => {
  assert.equal(tenantStatusBadge('PENDING'), 'warning');
  assert.equal(tenantStatusBadge('APPROVED'), 'success');
  assert.equal(tenantStatusBadge('REJECTED'), 'danger');
  assert.equal(tenantStatusBadge('SUSPENDED'), 'danger');
});

test('tenantStatusNotice provides action-oriented text', () => {
  assert.ok(tenantStatusNotice('PENDING').includes('Admin'));
  assert.ok(tenantStatusNotice('REJECTED').includes('liên hệ'));
  assert.ok(tenantStatusNotice('SUSPENDED').includes('tạm khóa'));
  assert.ok(tenantStatusNotice('APPROVED').includes('được duyệt'));
});
