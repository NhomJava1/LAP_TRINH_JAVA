import assert from 'node:assert/strict';
import test from 'node:test';
import { parseNonNegativeSafeInteger } from '../src/validation.js';

test('anchor entry counts accept non-negative safe integers and digit strings', () => {
  assert.equal(parseNonNegativeSafeInteger(0), 0);
  assert.equal(parseNonNegativeSafeInteger(42), 42);
  assert.equal(parseNonNegativeSafeInteger('42'), 42);
  assert.equal(parseNonNegativeSafeInteger(' 42 '), 42);
});

test('anchor entry counts reject negative, fractional, unsafe, and non-numeric values', () => {
  for (const value of [-1, 1.5, Number.MAX_SAFE_INTEGER + 1, Infinity, NaN, '1.5', '9007199254740992', '', null, true]) {
    assert.equal(parseNonNegativeSafeInteger(value), null, `expected ${String(value)} to be rejected`);
  }
});
