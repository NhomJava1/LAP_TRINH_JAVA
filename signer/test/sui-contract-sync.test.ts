import assert from 'node:assert/strict';
import test from 'node:test';
import {
  buildAnchorHashTx,
  buildCreateAccountTx,
  buildSettleIssueTx,
  buildSettleRedeemTx,
  buildSettleExpireTx,
  type SuiTxConfig,
} from '../src/sui.js';

const CFG: SuiTxConfig = {
  packageId: '0x00000000000000000000000000000000000000000000000000000000000000aa',
  moduleName: 'octapoint',
  adminCapId: '0x00000000000000000000000000000000000000000000000000000000000000bb',
};

function moveTargets(tx: ReturnType<typeof buildAnchorHashTx>): string[] {
  return tx
    .getData()
    .commands.filter((cmd) => cmd.$kind === 'MoveCall')
    .map((cmd) => {
      const mc = cmd.MoveCall!;
      return `${mc.package}::${mc.module}::${mc.function}`;
    });
}

test('v2 builders target the CreditAccount Move entry points', () => {
  const pkg = CFG.packageId;
  assert.deepEqual(moveTargets(buildAnchorHashTx('a'.repeat(64), 12, CFG, 150n)), [
    `${pkg}::octapoint::anchor_accounts_hash`,
  ]);
  assert.deepEqual(moveTargets(buildCreateAccountTx('ten_1', 'C1', 50n, 2n, CFG)), [
    `${pkg}::octapoint::create_credit_account`,
  ]);
  assert.deepEqual(
    moveTargets(buildSettleIssueTx('0x00000000000000000000000000000000000000000000000000000000000000dd', 50n, 0n, 'evt_1', CFG)),
    [`${pkg}::octapoint::settle_issue`],
  );
  assert.deepEqual(
    moveTargets(buildSettleRedeemTx('0x00000000000000000000000000000000000000000000000000000000000000dd', 20n, 1n, 'evt_2', CFG)),
    [`${pkg}::octapoint::settle_redeem`],
  );
});

test('expiry settlement uses a distinct on-chain entry point', () => {
  const pkg = CFG.packageId;
  assert.deepEqual(
    moveTargets(buildSettleExpireTx(
      '0x00000000000000000000000000000000000000000000000000000000000000dd', 20n, 2n, 'evt_expire', CFG,
    )),
    [`${pkg}::octapoint::settle_expire`],
  );
});

test('v2 builders validate invalid inputs', () => {
  assert.throws(() => buildAnchorHashTx('not-a-hash', 1, CFG));
  assert.throws(() => buildAnchorHashTx('a'.repeat(64), -1, CFG));
  assert.throws(() => buildCreateAccountTx('', 'C1', 0n, 0n, CFG));
  assert.throws(() => buildCreateAccountTx('ten_1', 'C1', -1n, 0n, CFG));
  assert.throws(() => buildSettleIssueTx('0xdd', 10n, -1n, 'evt_1', CFG));
});
