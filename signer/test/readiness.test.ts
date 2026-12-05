import assert from 'node:assert/strict';
import test from 'node:test';
import { REQUIRED_FUNCTIONS, verifyContractFunctions } from '../src/readiness.js';

test('readiness checks every required v2 function', async () => {
  const checked: string[] = [];
  await verifyContractFunctions(async name => { checked.push(name); });
  assert.deepEqual(checked, [...REQUIRED_FUNCTIONS]);
});

test('readiness rejects a legacy package or unavailable RPC', async () => {
  await assert.rejects(verifyContractFunctions(async () => {
    throw new Error('not found');
  }), /incompatible: create_credit_account/);
});

import { detectPackageCapabilities } from '../src/readiness.js';

test('detectPackageCapabilities accepts v2 package without settle_expire or policy functions', async () => {
  const caps = await detectPackageCapabilities(async (name) => {
    if (name === 'settle_expire' || name === 'create_tenant_cap' || name === 'create_tenant_policy') {
      throw new Error(`Function not found: ${name}`);
    }
    return { name };
  });
  assert.deepEqual(caps, { hasSettleExpire: false, hasTenantPolicy: false });

  await assert.rejects(
    detectPackageCapabilities(async (name) => {
      if (name === 'settle_issue') throw new Error('missing');
      return { name };
    }),
    /incompatible: settle_issue/,
  );
});
