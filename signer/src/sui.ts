import { SuiGrpcClient } from '@mysten/sui/grpc';
import { decodeSuiPrivateKey } from '@mysten/sui/cryptography';
import { Ed25519Keypair } from '@mysten/sui/keypairs/ed25519';
import { Transaction } from '@mysten/sui/transactions';
import { config, type SignerConfig } from './config.js';

export type SuiTxConfig = Pick<
  SignerConfig,
  'packageId' | 'moduleName' | 'adminCapId' | 'balanceId' | 'redeemEnabled' | 'anchorEnabled'
>;

export const suiClient = new SuiGrpcClient({
  network: 'testnet',
  baseUrl: config.rpcUrl,
});

function initKeypair(): Ed25519Keypair | null {
  if (!config.privateKey || config.privateKey === 'suiprivkey1_replace_locally') {
    return null;
  }
  try {
    const decoded = decodeSuiPrivateKey(config.privateKey);
    return Ed25519Keypair.fromSecretKey(decoded.secretKey);
  } catch (err) {
    console.warn('Invalid SUI_PRIVATE_KEY; signer running in unconfigured mode:', err instanceof Error ? err.message : err);
    return null;
  }
}

export const keypair = initKeypair();
export const isConfigured =
  keypair !== null &&
  Boolean(config.packageId) &&
  Boolean(config.adminCapId) &&
  Boolean(config.balanceId);

function assertConfigured(): Ed25519Keypair {
  if (!keypair || !config.packageId || !config.adminCapId || !config.balanceId) {
    throw new SignerUnconfiguredError('Signer Sui credentials/object IDs are not configured');
  }
  return keypair;
}

export class SignerUnconfiguredError extends Error {}

export function computeNetGasMist(gasUsed: unknown): number {
  if (!gasUsed || typeof gasUsed !== 'object') {
    return 1_000_000;
  }
  const g = gasUsed as Record<string, unknown>;
  const comp = Number(g.computationCost ?? 0);
  const storage = Number(g.storageCost ?? 0);
  const rebate = Number(g.storageRebate ?? 0);
  if (Number.isNaN(comp) || Number.isNaN(storage) || Number.isNaN(rebate)) {
    return 1_000_000;
  }
  return Math.max(0, comp + storage - rebate);
}

async function executeAndNormalize(signer: Ed25519Keypair, transaction: Transaction) {
  const result = await suiClient.signAndExecuteTransaction({
    signer,
    transaction,
    include: { effects: true, events: true },
  });

  if (result.$kind === 'FailedTransaction') {
    const error = result.FailedTransaction.status.error as unknown;
    const message =
      typeof error === 'string'
        ? error
        : error && typeof error === 'object' && 'message' in error
          ? String(error.message)
          : 'Sui transaction failed';
    throw new Error(message);
  }

  const gasUsed = result.Transaction.effects?.gasUsed;
  return {
    digest: result.Transaction.digest,
    status: 'SETTLED' as const,
    gasUsed,
    gasMist: computeNetGasMist(gasUsed),
  };
}

export function buildIssueTx(amount: bigint, cfg: SuiTxConfig = config): Transaction {
  if (amount <= 0n) throw new Error('amount must be positive');
  const transaction = new Transaction();
  transaction.setGasBudget(10_000_000);
  transaction.moveCall({
    target: `${cfg.packageId}::${cfg.moduleName}::issue`,
    arguments: [
      transaction.object(cfg.adminCapId),
      transaction.object(cfg.balanceId),
      transaction.pure.u64(amount),
    ],
  });
  return transaction;
}

export function buildBatchIssueTx(amounts: bigint[], cfg: SuiTxConfig = config): Transaction {
  if (!amounts.length) throw new Error('amounts must not be empty');
  const transaction = new Transaction();
  transaction.setGasBudget(Math.max(10_000_000, amounts.length * 5_000_000));
  const adminCap = transaction.object(cfg.adminCapId);
  const balanceObj = transaction.object(cfg.balanceId);

  for (const amount of amounts) {
    if (amount <= 0n) throw new Error('every amount must be positive');
    transaction.moveCall({
      target: `${cfg.packageId}::${cfg.moduleName}::issue`,
      arguments: [adminCap, balanceObj, transaction.pure.u64(amount)],
    });
  }
  return transaction;
}

export function buildRedeemTx(amount: bigint, cfg: SuiTxConfig = config): Transaction {
  if (amount <= 0n) throw new Error('amount must be positive');
  const transaction = new Transaction();
  transaction.setGasBudget(10_000_000);

  if (cfg.redeemEnabled) {
    transaction.moveCall({
      target: `${cfg.packageId}::${cfg.moduleName}::redeem`,
      arguments: [
        transaction.object(cfg.adminCapId),
        transaction.object(cfg.balanceId),
        transaction.pure.u64(amount),
      ],
    });
  } else {
    transaction.moveCall({
      target: `${cfg.packageId}::${cfg.moduleName}::balance`,
      arguments: [transaction.object(cfg.balanceId)],
    });
  }
  return transaction;
}

export function buildAnchorHashTx(batchHash: string, entryCount: number, cfg: SuiTxConfig = config): Transaction {
  if (!batchHash || !/^[0-9a-fA-F]{64}$/.test(batchHash)) {
    throw new Error('batchHash must be a 64-char SHA-256 hex string');
  }
  if (!Number.isSafeInteger(entryCount) || entryCount < 0) {
    throw new Error('entryCount must be a non-negative safe integer');
  }

  const transaction = new Transaction();
  transaction.setGasBudget(10_000_000);

  if (cfg.anchorEnabled) {
    const hashBytes = Array.from(Buffer.from(batchHash, 'hex'));
    transaction.moveCall({
      target: `${cfg.packageId}::${cfg.moduleName}::anchor_ledger_hash`,
      arguments: [
        transaction.object(cfg.adminCapId),
        transaction.object(cfg.balanceId),
        transaction.pure.vector('u8', hashBytes),
        transaction.pure.u64(BigInt(entryCount)),
      ],
    });
  } else {
    transaction.moveCall({
      target: `${cfg.packageId}::${cfg.moduleName}::balance`,
      arguments: [transaction.object(cfg.balanceId)],
    });
  }
  return transaction;
}

export function buildCreateAccountTx(
  tenantId: string,
  customerId: string,
  cfg: SuiTxConfig = config,
): Transaction {
  if (!tenantId || !tenantId.trim()) throw new Error('tenantId is required');
  if (!customerId || !customerId.trim()) throw new Error('customerId is required');

  const transaction = new Transaction();
  transaction.setGasBudget(10_000_000);
  transaction.moveCall({
    target: `${cfg.packageId}::${cfg.moduleName}::create_account`,
    arguments: [
      transaction.object(cfg.adminCapId),
      transaction.pure.vector('u8', Array.from(Buffer.from(tenantId.trim(), 'utf8'))),
      transaction.pure.vector('u8', Array.from(Buffer.from(customerId.trim(), 'utf8'))),
    ],
  });
  return transaction;
}

export function buildSettleIssueTx(
  accountObjectId: string,
  amount: bigint,
  expectedSeq: bigint,
  eventId: string,
  cfg: SuiTxConfig = config,
): Transaction {
  if (!accountObjectId || !accountObjectId.trim()) throw new Error('accountObjectId is required');
  if (amount <= 0n) throw new Error('amount must be positive');
  if (expectedSeq < 0n) throw new Error('expectedSeq must be non-negative');
  if (!eventId || !eventId.trim()) throw new Error('eventId is required');

  const transaction = new Transaction();
  transaction.setGasBudget(10_000_000);
  transaction.moveCall({
    target: `${cfg.packageId}::${cfg.moduleName}::settle_issue`,
    arguments: [
      transaction.object(cfg.adminCapId),
      transaction.object(accountObjectId.trim()),
      transaction.pure.u64(amount),
      transaction.pure.u64(expectedSeq),
      transaction.pure.vector('u8', Array.from(Buffer.from(eventId.trim(), 'utf8'))),
    ],
  });
  return transaction;
}

export function buildSettleRedeemTx(
  accountObjectId: string,
  amount: bigint,
  expectedSeq: bigint,
  eventId: string,
  cfg: SuiTxConfig = config,
): Transaction {
  if (!accountObjectId || !accountObjectId.trim()) throw new Error('accountObjectId is required');
  if (amount <= 0n) throw new Error('amount must be positive');
  if (expectedSeq < 0n) throw new Error('expectedSeq must be non-negative');
  if (!eventId || !eventId.trim()) throw new Error('eventId is required');

  const transaction = new Transaction();
  transaction.setGasBudget(10_000_000);
  transaction.moveCall({
    target: `${cfg.packageId}::${cfg.moduleName}::settle_redeem`,
    arguments: [
      transaction.object(cfg.adminCapId),
      transaction.object(accountObjectId.trim()),
      transaction.pure.u64(amount),
      transaction.pure.u64(expectedSeq),
      transaction.pure.vector('u8', Array.from(Buffer.from(eventId.trim(), 'utf8'))),
    ],
  });
  return transaction;
}

export async function issue(amount: bigint) {
  const transaction = buildIssueTx(amount);
  const signer = assertConfigured();
  return executeAndNormalize(signer, transaction);
}

export async function batchIssue(amounts: bigint[]) {
  const transaction = buildBatchIssueTx(amounts);
  const signer = assertConfigured();
  const normalized = await executeAndNormalize(signer, transaction);
  return {
    ...normalized,
    count: amounts.length,
  };
}

export async function redeem(amount: bigint) {
  const transaction = buildRedeemTx(amount);
  const signer = assertConfigured();
  return executeAndNormalize(signer, transaction);
}

export async function createAccount(tenantId: string, customerId: string) {
  const transaction = buildCreateAccountTx(tenantId, customerId);
  const signer = assertConfigured();
  return executeAndNormalize(signer, transaction);
}

export async function settleIssue(accountObjectId: string, amount: bigint, expectedSeq: bigint, eventId: string) {
  const transaction = buildSettleIssueTx(accountObjectId, amount, expectedSeq, eventId);
  const signer = assertConfigured();
  return executeAndNormalize(signer, transaction);
}

export async function settleRedeem(accountObjectId: string, amount: bigint, expectedSeq: bigint, eventId: string) {
  const transaction = buildSettleRedeemTx(accountObjectId, amount, expectedSeq, eventId);
  const signer = assertConfigured();
  return executeAndNormalize(signer, transaction);
}

export async function readOnChainBalance() {
  if (!isConfigured) {
    throw new SignerUnconfiguredError('Signer Sui credentials/object IDs are not configured');
  }
  const res = await suiClient.getObject({
    objectId: config.balanceId,
    include: { json: true, content: true },
  });
  const obj = res.object;
  let onChainBalance: string | null = null;

  if (obj.json && typeof obj.json.amount !== 'undefined') {
    onChainBalance = String(obj.json.amount);
  } else if (obj.content && obj.content.length >= 40) {
    const view = new DataView(obj.content.buffer, obj.content.byteOffset + 32, 8);
    onChainBalance = view.getBigUint64(0, true).toString();
  }

  return {
    balanceId: config.balanceId,
    onChainBalance: onChainBalance !== null ? Number(onChainBalance) : null,
    version: obj.version,
    configured: isConfigured,
  };
}

export async function anchorHash(batchHash: string, entryCount: number) {
  const transaction = buildAnchorHashTx(batchHash, entryCount);
  const signer = assertConfigured();
  const result = await executeAndNormalize(signer, transaction);
  return {
    digest: result.digest,
    status: 'ANCHORED' as const,
    batchHash,
    entryCount,
    gasUsed: result.gasUsed,
    gasMist: result.gasMist,
  };
}
