import assert from 'node:assert/strict';
import test from 'node:test';
import {
  buildBatchSettlementTx,
  buildCreateTenantCapTx,
  buildCreateTenantPolicyTx,
  type SuiTxConfig,
} from '../src/sui.js';

const CFG: SuiTxConfig = {
  packageId: '0x00000000000000000000000000000000000000000000000000000000000000aa',
  moduleName: 'octapoint',
  adminCapId: '0x00000000000000000000000000000000000000000000000000000000000000bb',
};

const ACC_1 = '0x' + '11'.repeat(32);
const ACC_2 = '0x' + '22'.repeat(32);
const CAP_1 = '0x' + '33'.repeat(32);
const POL_1 = '0x' + '44'.repeat(32);

function moveTargets(tx: ReturnType<typeof buildBatchSettlementTx>): string[] {
  return tx
    .getData()
    .commands.filter((cmd) => cmd.$kind === 'MoveCall')
    .map((cmd) => {
      const mc = cmd.MoveCall!;
      return `${mc.package}::${mc.module}::${mc.function}`;
    });
}

test('buildBatchSettlementTx builds a single PTB for mixed operations across accounts and contiguous sequences', () => {
  const tx = buildBatchSettlementTx([
    { accountObjectId: ACC_1, action: 'ISSUE', amount: 100n, expectedSeq: 0n, eventId: 'evt_1' },
    { accountObjectId: ACC_2, action: 'ISSUE', amount: 50n, expectedSeq: 2n, eventId: 'evt_2' },
    { accountObjectId: ACC_1, action: 'REDEEM', amount: 30n, expectedSeq: 1n, eventId: 'evt_3' },
    {
      accountObjectId: ACC_2,
      action: 'EXPIRE',
      amount: 10n,
      expectedSeq: 3n,
      eventId: 'evt_4',
      tenantCapId: CAP_1,
      tenantPolicyId: POL_1,
    },
  ], CFG);

  assert.deepEqual(moveTargets(tx), [
    `${CFG.packageId}::octapoint::settle_issue`,
    `${CFG.packageId}::octapoint::settle_issue`,
    `${CFG.packageId}::octapoint::settle_redeem`,
    `${CFG.packageId}::octapoint::settle_expire_with_policy`,
  ]);
});

test('buildBatchSettlementTx rejects non-contiguous sequences for the same account', () => {
  assert.throws(() =>
    buildBatchSettlementTx([
      { accountObjectId: ACC_1, action: 'ISSUE', amount: 100n, expectedSeq: 0n, eventId: 'evt_1' },
      { accountObjectId: ACC_1, action: 'REDEEM', amount: 10n, expectedSeq: 5n, eventId: 'evt_2' },
    ], CFG),
  /contiguous sequences/i);
});

test('buildBatchSettlementTx rejects empty or oversized batches', () => {
  assert.throws(() => buildBatchSettlementTx([], CFG));
  const oversized = Array.from({ length: 51 }, (_, i) => ({
    accountObjectId: `0x${String(i + 1).padStart(64, '0')}`,
    action: 'ISSUE' as const,
    amount: 10n,
    expectedSeq: 0n,
    eventId: `evt_${i}`,
  }));
  assert.throws(() => buildBatchSettlementTx(oversized, CFG));
});

test('tenant policy and cap tx builders target Move policy entry points', () => {
  const pkg = CFG.packageId;
  const capTx = buildCreateTenantCapTx('ten_1', ACC_1, CFG);
  assert.deepEqual(moveTargets(capTx), [`${pkg}::octapoint::create_tenant_cap`]);

  const policyTx = buildCreateTenantPolicyTx({
    tenantId: 'ten_1',
    earnVndPerPoint: 1000n,
    redeemValueVndPerPoint: 10n,
    maxSingleIssue: 5000n,
    expiryDays: 365n,
    silverThreshold: 500n,
    goldThreshold: 2000n,
    silverMultiplierBps: 12000n,
    goldMultiplierBps: 15000n,
  }, CFG);
  assert.deepEqual(moveTargets(policyTx), [`${pkg}::octapoint::create_tenant_policy`]);
});
