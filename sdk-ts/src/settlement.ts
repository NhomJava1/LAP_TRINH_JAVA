export interface SettlementRecord {
  transactionId: string;
  settlementStatus: string;
  txDigest?: string | null;
}

/** Poll only the transactions created by this run; fail closed on missing evidence. */
export async function waitForSettlement<T extends SettlementRecord>(
  readHistory: () => Promise<T[]>,
  transactionIds: string[],
  { timeoutMs = 120_000, intervalMs = 2500 } = {},
): Promise<T[]> {
  if (!transactionIds.length || transactionIds.some(id => !id) ||
      !Number.isFinite(timeoutMs) || timeoutMs <= 0 ||
      !Number.isFinite(intervalMs) || intervalMs <= 0) {
    throw new Error('Transaction IDs and positive finite polling durations are required');
  }
  const deadline = Date.now() + timeoutMs;
  do {
    const history = await readHistory();
    const requested = transactionIds.map(id => history.find(row => row.transactionId === id));
    const failed = requested.find(row => row?.settlementStatus === 'FAILED');
    if (failed) throw new Error(`Settlement FAILED for ${failed.transactionId}`);
    if (requested.every(row => row?.settlementStatus === 'SETTLED' && row.txDigest?.trim())) {
      return requested as T[];
    }
    const remaining = deadline - Date.now();
    if (remaining <= 0) break;
    await new Promise(resolve => setTimeout(resolve, Math.min(intervalMs, remaining)));
  } while (Date.now() < deadline);
  throw new Error(`Timed out waiting for SETTLED transactions with digests: ${transactionIds.join(', ')}`);
}
