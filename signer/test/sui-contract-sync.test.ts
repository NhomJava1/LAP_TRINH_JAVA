import assert from 'node:assert/strict';
import test from 'node:test';
import {
  buildAnchorHashTx,
  buildBatchIssueTx,
  buildCreateAccountTx,
  buildIssueTx,
  buildRedeemTx,
  buildSettleIssueTx,
  buildSettleRedeemTx,
  type SuiTxConfig,
} from '../src/sui.js';

const V1_CFG: SuiTxConfig = {
  packageId: '0x00000000000000000000000000000000000000000000000000000000000000aa',
  moduleName: 'octapoint',
  adminCapId: '0x00000000000000000000000000000000000000000000000000000000000000bb',
  balanceId: '0x00000000000000000000000000000000000000000000000000000000000000cc',
  redeemEnabled: true,
  anchorEnabled: true,
};

const V0_CFG: SuiTxConfig = {
  ...V1_CFG,
  redeemEnabled: false,
  anchorEnabled: false,
};

function moveTargets(tx: ReturnType<typeof buildIssueTx>): string[] {
  return tx
    .getData()
    .commands.filter((cmd) => cmd.$kind === 'MoveCall')
    .map((cmd) => {
      const mc = cmd.MoveCall!;
      return `${mc.package}::${mc.module}::${mc.function}`;
    });
}

test('v1 builders target exact Move functions matching octapoint.move', () => {
  const pkg = V1_CFG.packageId;

  assert.deepEqual(moveTargets(buildIssueTx(100n, V1_CFG)), [`${pkg}::octapoint::issue`]);
  assert.deepEqual(moveTargets(buildBatchIssueTx([10n, 20n, 30n], V1_CFG)), [
    `${pkg}::octapoint::issue`,
    `${pkg}::octapoint::issue`,
    `${pkg}::octapoint::issue`,
  ]);
  assert.deepEqual(moveTargets(buildRedeemTx(50n, V1_CFG)), [`${pkg}::octapoint::redeem`]);
  assert.deepEqual(
    moveTargets(buildAnchorHashTx('a'.repeat(64), 12, V1_CFG)),
    [`${pkg}::octapoint::anchor_ledger_hash`],
  );
  assert.deepEqual(
    moveTargets(buildCreateAccountTx('ten_1', 'C1', V1_CFG)),
    [`${pkg}::octapoint::create_account`],
  );
  assert.deepEqual(
    moveTargets(buildSettleIssueTx('0x00000000000000000000000000000000000000000000000000000000000000dd', 50n, 0n, 'evt_1', V1_CFG)),
    [`${pkg}::octapoint::settle_issue`],
  );
  assert.deepEqual(
    moveTargets(buildSettleRedeemTx('0x00000000000000000000000000000000000000000000000000000000000000dd', 20n, 1n, 'evt_2', V1_CFG)),
    [`${pkg}::octapoint::settle_redeem`],
  );
});

test('v0 fallback builders call balance when redeemEnabled/anchorEnabled are false', () => {
  const pkg = V0_CFG.packageId;
  assert.deepEqual(moveTargets(buildRedeemTx(50n, V0_CFG)), [`${pkg}::octapoint::balance`]);
  assert.deepEqual(
    moveTargets(buildAnchorHashTx('b'.repeat(64), 3, V0_CFG)),
    [`${pkg}::octapoint::balance`],
  );
});

test('builders validate invalid inputs', () => {
  assert.throws(() => buildIssueTx(0n, V1_CFG));
  assert.throws(() => buildRedeemTx(-1n, V1_CFG));
  assert.throws(() => buildBatchIssueTx([], V1_CFG));
  assert.throws(() => buildAnchorHashTx('not-a-hash', 1, V1_CFG));
  assert.throws(() => buildAnchorHashTx('a'.repeat(64), -1, V1_CFG));
  assert.throws(() => buildCreateAccountTx('', 'C1', V1_CFG));
  assert.throws(() => buildSettleIssueTx('0xdd', 10n, -1n, 'evt_1', V1_CFG));
});
