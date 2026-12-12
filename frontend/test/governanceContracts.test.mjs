import test from 'node:test';
import assert from 'node:assert/strict';
import {
  MODULE_GUIDE_BY_CODE,
  buildRbacUpdatePayload,
  merchantModuleStatusMeta,
  moduleStatusMeta,
  normalizeModuleRow,
  presentModuleForMerchant,
} from '../features/governance/contracts.mjs';

test('governance contracts normalize modules and validate RBAC updates', () => {
  assert.deepEqual(moduleStatusMeta('DEPLOYED'), { label: 'Đã triển khai', tone: 'success' });
  const mod = normalizeModuleRow({ moduleCode: 'ONCHAIN_POLICY', status: 'REQUESTED' });
  assert.equal(mod.status, 'REQUESTED');

  const named = normalizeModuleRow({ moduleCode: 'CORE_LEDGER', name: 'Core Ledger' });
  assert.equal(named.displayName, 'Core Ledger');

  assert.deepEqual(
    buildRbacUpdatePayload({ tenantId: 'ten_1', roleName: 'staff', permissionCode: 'issue_credit', granted: true }),
    { tenantId: 'ten_1', roleName: 'STAFF', permissionCode: 'ISSUE_CREDIT', granted: true },
  );
  assert.throws(() => buildRbacUpdatePayload({ tenantId: '', roleName: 'STAFF', permissionCode: 'READ', granted: true }));
});

test('presentModuleForMerchant renders non-tech Vietnamese titles and handles every status cleanly', () => {
  for (const code of Object.keys(MODULE_GUIDE_BY_CODE)) {
    const view = presentModuleForMerchant({ moduleCode: code, status: 'AVAILABLE' });
    assert.ok(view.title.length > 0 && view.title !== code);
    assert.ok(view.summary.length > 10);
    assert.ok(view.whenToUse.length > 10);
    assert.equal(view.canRequest, true);
    assert.equal(view.statusLabel, 'Chưa bật');
  }

  const deployed = presentModuleForMerchant({ moduleCode: 'OFFLINE_POS', status: 'DEPLOYED' });
  assert.deepEqual(merchantModuleStatusMeta('DEPLOYED'), { label: 'Đang bật', tone: 'success' });
  assert.equal(deployed.canRequest, false);
  assert.equal(deployed.href, '/merchant/offline');

  const disabled = presentModuleForMerchant({ moduleCode: 'AI_MCP', status: 'DISABLED' });
  assert.equal(disabled.canRequest, true);
  assert.equal(disabled.requestButtonLabel, 'Yêu cầu bật lại');
  assert.equal(disabled.statusLabel, 'Đã tạm tắt');

  const requested = presentModuleForMerchant({ moduleCode: 'FRAUD_HOLD', status: 'REQUESTED' });
  assert.equal(requested.canRequest, false);
  assert.equal(requested.statusLabel, 'Đang chờ duyệt');

  const fallback = presentModuleForMerchant({
    moduleCode: 'FUTURE_MOD',
    displayName: 'Future Feature',
    description: 'Supports upcoming store tools.',
    status: 'AVAILABLE',
  });
  assert.equal(fallback.title, 'Future Feature');
  assert.equal(fallback.summary, 'Supports upcoming store tools.');
});
