import assert from 'node:assert/strict';
import test from 'node:test';
import { scopesForDisplay, integrationGuide } from '../features/developers/contracts.mjs';

test('scopesForDisplay formats scope strings for UI', () => {
  assert.deepEqual(scopesForDisplay('ISSUE,REDEEM,READ'), ['ISSUE', 'REDEEM', 'READ']);
  assert.deepEqual(scopesForDisplay('READ'), ['READ']);
  assert.deepEqual(scopesForDisplay(''), []);
});

test('integrationGuide returns non-empty TypeScript SDK snippet and MCP note', () => {
  const guide = integrationGuide();
  assert.ok(guide.tsSdkSnippet.includes('OctaPointClient'));
  assert.ok(guide.tsSdkSnippet.includes('hmac'));
  assert.ok(guide.mcpNote.includes('MCP'));
  assert.ok(guide.checklist.length > 0);
});
