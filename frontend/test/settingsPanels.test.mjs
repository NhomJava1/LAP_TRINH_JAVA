import assert from 'node:assert/strict';
import test from 'node:test';
import { collectPanelResults } from '../features/settings/panels.mjs';

test('one panel failure preserves successful data from other settings panels', async () => {
  const result = await collectPanelResults({
    webhook: Promise.resolve({ webhookUrl: 'https://merchant.test/hook', hasSecret: true }),
    deliveries: Promise.reject(new Error('delivery unavailable')),
    staff: Promise.resolve([{ id: 'u1', email: 'staff@example.test' }]),
  });
  assert.equal(result.webhook.value.webhookUrl, 'https://merchant.test/hook');
  assert.equal(result.deliveries.error.message, 'delivery unavailable');
  assert.equal(result.staff.value[0].id, 'u1');
});
