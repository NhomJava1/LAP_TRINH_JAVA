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
