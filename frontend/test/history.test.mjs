import assert from 'node:assert/strict';
import test from 'node:test';
import { explorerTxUrl, transactionsQuery } from '../features/credits/history.mjs';

test('transactionsQuery keeps the active customer filter for refreshes', () => {
  assert.equal(transactionsQuery(''), '/api/portal/transactions');
  assert.equal(transactionsQuery('  C1 '), '/api/portal/transactions?customerId=C1');
  assert.equal(transactionsQuery('C 1&x=1'), '/api/portal/transactions?customerId=C%201%26x%3D1');
});

test('explorerTxUrl only builds links for a known network and a real digest', () => {
  assert.equal(
    explorerTxUrl('digest123', 'testnet'),
    'https://suiscan.xyz/testnet/tx/digest123',
  );
  assert.equal(
    explorerTxUrl('digest123', 'mainnet'),
    'https://suiscan.xyz/mainnet/tx/digest123',
  );
  assert.equal(explorerTxUrl('digest123', undefined), 'https://suiscan.xyz/testnet/tx/digest123');
  assert.equal(explorerTxUrl('digest123', 'devnet'), null);
  assert.equal(explorerTxUrl(null, 'testnet'), null);
  assert.equal(explorerTxUrl('', 'testnet'), null);
  assert.equal(explorerTxUrl('mock_tx_123', 'testnet'), null);
  assert.equal(explorerTxUrl('anchor_123', 'testnet'), null);
});
