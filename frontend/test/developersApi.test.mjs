import assert from 'node:assert/strict';
import test from 'node:test';
import { API_KEY_SCOPE_OPTIONS, buildCreateApiKeyBody, formatScopes, isReadyToTransact } from '../features/developers/api.mjs';

test('scope options include full SDK and MCP read-only', () => {
  assert.ok(API_KEY_SCOPE_OPTIONS.some((o) => o.value === 'ISSUE,REDEEM,READ'));
  assert.ok(API_KEY_SCOPE_OPTIONS.some((o) => o.value === 'READ'));
});

test('create body normalizes missing name and keeps scopes', () => {
  assert.deepEqual(buildCreateApiKeyBody({ name: '', scopes: 'READ' }), { name: 'Merchant Key', scopes: 'READ' });
});

test('formatScopes drops empty segments', () => {
  assert.equal(formatScopes('ISSUE,,READ'), 'ISSUE, READ');
  assert.equal(formatScopes(''), '');
});

test('isReadyToTransact requires APPROVED merchant owner', () => {
  assert.equal(isReadyToTransact({ role: 'MERCHANT', tenantStatus: 'APPROVED' }), true);
  assert.equal(isReadyToTransact({ role: 'STAFF', tenantStatus: 'APPROVED' }), false);
  assert.equal(isReadyToTransact({ role: 'MERCHANT', tenantStatus: 'PENDING' }), false);
});
