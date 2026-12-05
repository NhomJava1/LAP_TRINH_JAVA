const SUPPORTED_NETWORKS = ['testnet', 'mainnet'];

export function transactionsQuery(customerId) {
  const filter = String(customerId ?? '').trim();
  return filter ? `/api/portal/transactions?customerId=${encodeURIComponent(filter)}`
    : '/api/portal/transactions';
}

export function explorerTxUrl(digest, network = 'testnet') {
  if (!digest || typeof digest !== 'string' || digest.trim().length === 0) return null;
  const net = String(network ?? '').trim().toLowerCase();
  const clean = digest.trim();
  if (/^(mock|anchor|placeholder)_/i.test(clean)) return null;
  if (!SUPPORTED_NETWORKS.includes(net)) return null;
  return `https://suiscan.xyz/${net}/tx/${clean}`;
}
