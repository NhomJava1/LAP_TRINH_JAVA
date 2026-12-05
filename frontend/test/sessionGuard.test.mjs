import assert from 'node:assert/strict';
import test from 'node:test';
import { handleHttpAuthFailure } from '../lib/sessionGuard.mjs';

test('401 clears session only when active token matches the failed request token', () => {
  let cleared = 0;
  const logout = () => {
    cleared += 1;
  };

  // Stale request from session A arrives after user switched to session B
  handleHttpAuthFailure({ status: 401, requestToken: 'token-A', currentToken: 'token-B', logout });
  assert.equal(cleared, 0);

  // Matching session receives 401 -> clears session
  handleHttpAuthFailure({ status: 401, requestToken: 'token-B', currentToken: 'token-B', logout });
  assert.equal(cleared, 1);
});

test('403 forbidden never triggers logout even when tokens match', () => {
  let cleared = 0;
  handleHttpAuthFailure({
    status: 403,
    requestToken: 'token-B',
    currentToken: 'token-B',
    logout: () => { cleared += 1; },
  });
  assert.equal(cleared, 0);
});
