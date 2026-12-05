import test from 'node:test';
import assert from 'node:assert/strict';
import { buildRbacUpdatePayload, moduleStatusMeta, normalizeModuleRow } from '../features/governance/contracts.mjs';

test('governance contracts normalize modules and validate RBAC updates', () => {
  assert.deepEqual(moduleStatusMeta('DEPLOYED'), { label: 'Đã triển khai', tone: 'success' });
  const mod = normalizeModuleRow({ moduleCode: 'ONCHAIN_POLICY', status: 'REQUESTED' });
  assert.equal(mod.status, 'REQUESTED');

  assert.deepEqual(
    buildRbacUpdatePayload({ tenantId: 'ten_1', roleName: 'staff', permissionCode: 'issue_credit', granted: true }),
    { tenantId: 'ten_1', roleName: 'STAFF', permissionCode: 'ISSUE_CREDIT', granted: true },
  );
  assert.throws(() => buildRbacUpdatePayload({ tenantId: '', roleName: 'STAFF', permissionCode: 'READ', granted: true }));
});
