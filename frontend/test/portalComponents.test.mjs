import assert from 'node:assert/strict';
import test from 'node:test';
import { statusToneFor } from '../features/credits/statusTone.mjs';

test('status tone helper maps every known status and keeps unknown neutral', () => {
  assert.equal(statusToneFor('SETTLED'), 'success');
  assert.equal(statusToneFor('PENDING'), 'pending');
  assert.equal(statusToneFor('PAUSED_GAS_QUOTA'), 'warning');
  assert.equal(statusToneFor('FAILED'), 'danger');
  assert.equal(statusToneFor('WHATEVER'), 'neutral');
});
