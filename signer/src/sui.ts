import { SuiGrpcClient } from '@mysten/sui/grpc';
import { decodeSuiPrivateKey } from '@mysten/sui/cryptography';
import { Ed25519Keypair } from '@mysten/sui/keypairs/ed25519';
import { Transaction } from '@mysten/sui/transactions';
import { config, type SignerConfig } from './config.js';

export type SuiTxConfig = Pick<
  SignerConfig,
  'packageId' | 'moduleName' | 'adminCapId'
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
function isConfiguredValue(value: string): boolean {
  const normalized = value.trim().toLowerCase();
  return normalized.length > 0 && !normalized.includes('replace') && !normalized.includes('placeholder');
}

export const isConfigured =
  keypair !== null &&
  isConfiguredValue(config.packageId) &&
  isConfiguredValue(config.adminCapId) &&
  config.contractVersion === 'v2';

function assertConfigured(): Ed25519Keypair {
  if (!keypair || !isConfiguredValue(config.packageId) || !isConfiguredValue(config.adminCapId) || config.contractVersion !== 'v2') {
    throw new SignerUnconfiguredError('Signer key, package, AdminCap, and Move v2 configuration are required');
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
    include: { effects: true, events: true, objectTypes: true },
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

  const status = result.Transaction.effects?.status;
  if (status && !status.success) {
    throw new Error(status.error?.message ?? 'Sui transaction execution failed');
  }
  const gasUsed = result.Transaction.effects?.gasUsed;
  return {
    digest: result.Transaction.digest,
    status: 'SETTLED' as const,
    gasUsed,
    gasMist: computeNetGasMist(gasUsed),
    objectTypes: result.Transaction.objectTypes ?? {},
    changedObjects: result.Transaction.effects?.changedObjects ?? [],
  };
}

export function buildAnchorHashTx(
  batchHash: string,
  entryCount: number,
  cfg: SuiTxConfig = config,
  totalBalance: bigint = 0n,
): Transaction {
  if (!batchHash || !/^[0-9a-fA-F]{64}$/.test(batchHash)) {
    throw new Error('batchHash must be a 64-char SHA-256 hex string');
  }
  if (!Number.isSafeInteger(entryCount) || entryCount < 0 || totalBalance < 0n) {
    throw new Error('entryCount must be a non-negative safe integer');
  }

  const transaction = new Transaction();
  transaction.setGasBudget(10_000_000);

  const hashBytes = Array.from(Buffer.from(batchHash, 'hex'));
  transaction.moveCall({
    target: `${cfg.packageId}::${cfg.moduleName}::anchor_accounts_hash`,
    arguments: [
      transaction.object(cfg.adminCapId),
      transaction.pure.vector('u8', hashBytes),
      transaction.pure.u64(BigInt(entryCount)),
      transaction.pure.u64(totalBalance),
    ],
  });
  return transaction;
}

export function buildCreateAccountTx(
  tenantId: string,
  customerId: string,
  initialBalance: bigint = 0n,
  initialSeq: bigint = 0n,
  cfg: SuiTxConfig = config,
): Transaction {
  if (!tenantId || !tenantId.trim()) throw new Error('tenantId is required');
  if (!customerId || !customerId.trim()) throw new Error('customerId is required');
  if (initialBalance < 0n) throw new Error('initialBalance must be non-negative');
  if (initialSeq < 0n) throw new Error('initialSeq must be non-negative');

  const transaction = new Transaction();
  transaction.setGasBudget(10_000_000);
  transaction.moveCall({
    target: `${cfg.packageId}::${cfg.moduleName}::create_credit_account`,
    arguments: [
      transaction.object(cfg.adminCapId),
      transaction.pure.vector('u8', Array.from(Buffer.from(tenantId.trim(), 'utf8'))),
      transaction.pure.vector('u8', Array.from(Buffer.from(customerId.trim(), 'utf8'))),
      transaction.pure.u64(initialBalance),
      transaction.pure.u64(initialSeq),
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

export function buildSettleExpireTx(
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
    target: `${cfg.packageId}::${cfg.moduleName}::settle_expire`,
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

interface OwnedCreditAccount {
  objectId: string;
  balance: bigint;
  sequence: bigint;
  previousTransaction: string | null;
}

async function findOwnedCreditAccount(tenantId: string, customerId: string): Promise<OwnedCreditAccount | null> {
  const signer = assertConfigured();
  const type = `${config.packageId}::${config.moduleName}::CreditAccount`;
  let cursor: string | null = null;
  let found: OwnedCreditAccount | null = null;

  do {
    const page: Awaited<ReturnType<typeof suiClient.listOwnedObjects>> = await suiClient.listOwnedObjects({
      owner: signer.toSuiAddress(),
      type,
      cursor,
      limit: 50,
      include: { json: true, previousTransaction: true },
    });
    for (const object of page.objects) {
      const json = (object as unknown as { json?: Record<string, unknown> | null }).json;
      if (!json ||
        vectorText(json.tenant_id ?? json.tenantId) !== tenantId ||
        vectorText(json.customer_id ?? json.customerId) !== customerId) {
        continue;
      }
      if (found) {
        throw new Error('Multiple Sui CreditAccount objects exist for the same tenant/customer');
      }
      found = {
        objectId: object.objectId,
        balance: BigInt(String(json.balance ?? '0')),
        sequence: BigInt(String(json.seq ?? '0')),
        previousTransaction: object.previousTransaction ?? null,
      };
    }
    cursor = page.hasNextPage ? page.cursor : null;
  } while (cursor !== null);

  return found;
}

export async function createAccount(
  tenantId: string,
  customerId: string,
  initialBalance: bigint = 0n,
  nextSequence: bigint = 0n,
) {
  const existing = await findOwnedCreditAccount(tenantId.trim(), customerId.trim());
  if (existing) {
    if (existing.balance !== initialBalance || existing.sequence !== nextSequence) {
      throw new Error('Existing Sui CreditAccount state differs from the settled ledger baseline');
    }
    return {
      digest: existing.previousTransaction ?? '',
      status: 'SETTLED' as const,
      gasMist: 0,
      accountObjectId: existing.objectId,
      balance: existing.balance.toString(),
      sequence: existing.sequence.toString(),
    };
  }

  const transaction = buildCreateAccountTx(tenantId, customerId, initialBalance, nextSequence);
  const signer = assertConfigured();
  const result = await executeAndNormalize(signer, transaction);
  const expectedType = `${config.packageId}::${config.moduleName}::CreditAccount`;
  const createdId = result.changedObjects.find((object) =>
    object.idOperation === 'Created' &&
    (result.objectTypes[object.objectId] === expectedType || result.objectTypes[object.objectId]?.endsWith('::CreditAccount')),
  )?.objectId;
  if (createdId) {
    return {
      digest: result.digest,
      status: result.status,
      gasMist: result.gasMist,
      accountObjectId: createdId,
      balance: initialBalance.toString(),
      sequence: nextSequence.toString(),
    };
  }

  // Recover the object ID if the Sui node accepted the transaction but omitted object types in effects.
  const recovered = await findOwnedCreditAccount(tenantId.trim(), customerId.trim());
  if (!recovered || recovered.balance !== initialBalance || recovered.sequence !== nextSequence) {
    throw new Error('Could not resolve the created Sui CreditAccount object');
  }
  return {
    digest: result.digest,
    status: result.status,
    gasMist: result.gasMist,
    accountObjectId: recovered.objectId,
    balance: recovered.balance.toString(),
    sequence: recovered.sequence.toString(),
  };
}

export function vectorText(value: unknown): string {
  if (typeof value === 'string') {
    const trimmed = value.trim();
    if (trimmed.length >= 4 && trimmed.length % 4 === 0 && /^[A-Za-z0-9+/]+={0,2}$/.test(trimmed)) {
      const buf = Buffer.from(trimmed, 'base64');
      if (buf.toString('base64') === trimmed) {
        const decoded = buf.toString('utf8');
        const roundTrip = Buffer.from(decoded, 'utf8');
        const isPrintableUtf8 =
          roundTrip.equals(buf) && !/[\x00-\x08\x0b\x0c\x0e-\x1f\x7f\ufffd]/.test(decoded);
        if (isPrintableUtf8) {
          return decoded;
        }
      }
    }
    return value;
  }
  if (Array.isArray(value) && value.every((item) => Number.isInteger(item) && item >= 0 && item <= 255)) {
    return Buffer.from(value).toString('utf8');
  }
  return '';
}

async function findSettlementEvent(eventId: string) {
  const type = `${config.packageId}::${config.moduleName}::SettlementEvent`;
  let before: string | null = null;

  do {
    const page = await suiClient.listEvents({
      filter: { eventType: type },
      before,
      order: 'descending',
      limit: 50,
    });
    const found = page.events.find((event) =>
      event.json !== null && vectorText(event.json.event_id ?? event.json.eventId) === eventId,
    );
    if (found) return found;
    before = page.hasNextPage ? page.endCursor : null;
  } while (before !== null);

  return null;
}

const PROPAGATION_RETRY_DELAYS_MS = [500, 1000, 1500, 2500, 3500];

function isObjectNotFoundError(error: unknown): boolean {
  const message = error instanceof Error ? error.message : String(error ?? '');
  return /object\s+0x[0-9a-f]+\s+not\s+found|objectnotfound|not\s+found/i.test(message);
}

async function getAccountObjectWithRetry(accountObjectId: string) {
  for (let attempt = 0; ; attempt++) {
    try {
      return await suiClient.getObject({
        objectId: accountObjectId,
        include: { json: true, previousTransaction: true },
      });
    } catch (error) {
      if (!isObjectNotFoundError(error) || attempt >= PROPAGATION_RETRY_DELAYS_MS.length) {
        throw error;
      }
      await new Promise((resolve) => setTimeout(resolve, PROPAGATION_RETRY_DELAYS_MS[attempt]));
    }
  }
}

export async function settleAccountEvent(
  action: 'ISSUE' | 'REDEEM' | 'EXPIRE',
  accountObjectId: string,
  amount: bigint,
  expectedSeq: bigint,
  eventId: string,
) {
  const signer = assertConfigured();
  const current = await getAccountObjectWithRetry(accountObjectId);
  const accountSequence = BigInt(String(current.object.json?.seq ?? '0'));

  if (accountSequence !== expectedSeq) {
    const prior = await findSettlementEvent(eventId);
    if (prior) {
      const json = prior.json;
      const priorAction = vectorText(json?.action);
      const priorAmount = BigInt(String(json?.amount ?? '0'));
      const priorSequence = BigInt(String(json?.seq ?? '-1'));
      if (priorAction !== action || priorAmount !== amount || priorSequence !== expectedSeq) {
        throw new Error(`Sui event ID ${eventId} was already used with a different settlement payload`);
      }
      const transaction = await suiClient.getTransaction({
        digest: prior.transactionDigest,
        include: { effects: true },
      });
      if (transaction.$kind === 'Transaction') {
        return {
          digest: transaction.Transaction.digest,
          status: 'SETTLED' as const,
          gasUsed: transaction.Transaction.effects?.gasUsed,
          gasMist: computeNetGasMist(transaction.Transaction.effects?.gasUsed),
        };
      }
    }
    throw new Error(`Sui account sequence mismatch: expected ${expectedSeq}, found ${accountSequence}`);
  }

  const transaction = action === 'ISSUE'
    ? buildSettleIssueTx(accountObjectId, amount, expectedSeq, eventId)
    : action === 'EXPIRE' && packageSupportsSettleExpire
      ? buildSettleExpireTx(accountObjectId, amount, expectedSeq, eventId)
      : buildSettleRedeemTx(accountObjectId, amount, expectedSeq, eventId);
  return executeAndNormalize(signer, transaction);
}

let packageSupportsSettleExpire = true;

export function setPackageCapabilities(caps: { hasSettleExpire?: boolean }): void {
  if (typeof caps.hasSettleExpire === 'boolean') {
    packageSupportsSettleExpire = caps.hasSettleExpire;
  }
}

export async function settleIssue(accountObjectId: string, amount: bigint, expectedSeq: bigint, eventId: string) {
  return settleAccountEvent('ISSUE', accountObjectId, amount, expectedSeq, eventId);
}

export async function settleRedeem(accountObjectId: string, amount: bigint, expectedSeq: bigint, eventId: string) {
  return settleAccountEvent('REDEEM', accountObjectId, amount, expectedSeq, eventId);
}

export async function settleExpire(accountObjectId: string, amount: bigint, expectedSeq: bigint, eventId: string) {
  return settleAccountEvent('EXPIRE', accountObjectId, amount, expectedSeq, eventId);
}

export async function readOnChainBalance() {
  const signer = assertConfigured();
  let total = 0n;
  let accountCount = 0;
  let cursor: string | null = null;
  do {
    const accounts: Awaited<ReturnType<typeof suiClient.listOwnedObjects>> = await suiClient.listOwnedObjects({
      owner: signer.toSuiAddress(),
      type: `${config.packageId}::${config.moduleName}::CreditAccount`,
      cursor,
      limit: 50,
      include: { json: true },
    });
    for (const account of accounts.objects) {
      const json = (account as unknown as { json?: Record<string, unknown> | null }).json;
      if (json?.balance !== undefined && json.balance !== null) {
        total += BigInt(String(json.balance));
      }
    }
    accountCount += accounts.objects.length;
    cursor = accounts.hasNextPage ? accounts.cursor : null;
  } while (cursor !== null);
  return {
    onChainBalance: total.toString(),
    accountCount,
    configured: isConfigured,
  };
}

export interface BatchSettlementOperation {
  accountObjectId: string;
  action: 'ISSUE' | 'REDEEM' | 'EXPIRE';
  amount: bigint;
  expectedSeq: bigint;
  eventId: string;
  tenantCapId?: string;
  tenantPolicyId?: string;
}

export interface TenantPolicyInput {
  tenantId: string;
  earnVndPerPoint: bigint;
  redeemValueVndPerPoint: bigint;
  maxSingleIssue: bigint;
  expiryDays: bigint;
  silverThreshold: bigint;
  goldThreshold: bigint;
  silverMultiplierBps: bigint;
  goldMultiplierBps: bigint;
}

export function buildCreateTenantCapTx(
  tenantId: string,
  recipient: string,
  cfg: SuiTxConfig = config,
): Transaction {
  if (!tenantId || !tenantId.trim()) throw new Error('tenantId is required');
  if (!recipient || !/^0x[0-9a-fA-F]{64}$/.test(recipient.trim())) {
    throw new Error('recipient must be a valid 32-byte Sui address');
  }
  const transaction = new Transaction();
  transaction.setGasBudget(10_000_000);
  transaction.moveCall({
    target: `${cfg.packageId}::${cfg.moduleName}::create_tenant_cap`,
    arguments: [
      transaction.object(cfg.adminCapId),
      transaction.pure.vector('u8', Array.from(Buffer.from(tenantId.trim(), 'utf8'))),
      transaction.pure.address(recipient.trim()),
    ],
  });
  return transaction;
}

export function buildCreateTenantPolicyTx(
  input: TenantPolicyInput,
  cfg: SuiTxConfig = config,
): Transaction {
  if (!input.tenantId || !input.tenantId.trim()) throw new Error('tenantId is required');
  if (input.earnVndPerPoint <= 0n || input.redeemValueVndPerPoint <= 0n || input.expiryDays <= 0n) {
    throw new Error('Policy rates and expiryDays must be positive');
  }
  if (input.maxSingleIssue < 0n || input.silverThreshold < 0n || input.goldThreshold < input.silverThreshold) {
    throw new Error('Invalid policy thresholds');
  }
  if (input.silverMultiplierBps < 10_000n || input.goldMultiplierBps < input.silverMultiplierBps) {
    throw new Error('Invalid policy multiplier basis points');
  }
  const transaction = new Transaction();
  transaction.setGasBudget(10_000_000);
  transaction.moveCall({
    target: `${cfg.packageId}::${cfg.moduleName}::create_tenant_policy`,
    arguments: [
      transaction.object(cfg.adminCapId),
      transaction.pure.vector('u8', Array.from(Buffer.from(input.tenantId.trim(), 'utf8'))),
      transaction.pure.u64(input.earnVndPerPoint),
      transaction.pure.u64(input.redeemValueVndPerPoint),
      transaction.pure.u64(input.maxSingleIssue),
      transaction.pure.u64(input.expiryDays),
      transaction.pure.u64(input.silverThreshold),
      transaction.pure.u64(input.goldThreshold),
      transaction.pure.u64(input.silverMultiplierBps),
      transaction.pure.u64(input.goldMultiplierBps),
    ],
  });
  return transaction;
}

export function buildBatchSettlementTx(
  operations: ReadonlyArray<BatchSettlementOperation>,
  cfg: SuiTxConfig = config,
  supportsSettleExpire: boolean = packageSupportsSettleExpire,
): Transaction {
  if (operations.length === 0 || operations.length > 50) {
    throw new Error('Batch settlement requires between 1 and 50 operations');
  }

  const lastSeqByAccount = new Map<string, bigint>();
  const transaction = new Transaction();
  transaction.setGasBudget(Math.min(100_000_000, 10_000_000 * operations.length));

  for (const op of operations) {
    const accountId = op.accountObjectId?.trim() ?? '';
    const eventId = op.eventId?.trim() ?? '';
    if (!/^0x[0-9a-fA-F]{64}$/.test(accountId)) {
      throw new Error('Each batch operation requires a valid accountObjectId');
    }
    if (op.amount <= 0n || op.expectedSeq < 0n || !eventId) {
      throw new Error('Each batch operation requires positive amount, non-negative expectedSeq, and eventId');
    }
    const prevSeq = lastSeqByAccount.get(accountId);
    if (prevSeq !== undefined && op.expectedSeq !== prevSeq + 1n) {
      throw new Error(`Batch operations for ${accountId} must have contiguous sequences`);
    }
    lastSeqByAccount.set(accountId, op.expectedSeq);

    const fnSuffix = op.action === 'ISSUE'
      ? 'settle_issue'
      : op.action === 'EXPIRE'
        ? (supportsSettleExpire ? 'settle_expire' : 'settle_redeem')
        : 'settle_redeem';
    const hasPolicy = Boolean(op.tenantCapId && op.tenantPolicyId);
    if (hasPolicy) {
      transaction.moveCall({
        target: `${cfg.packageId}::${cfg.moduleName}::${fnSuffix}_with_policy`,
        arguments: [
          transaction.object(op.tenantCapId!.trim()),
          transaction.object(op.tenantPolicyId!.trim()),
          transaction.object(accountId),
          transaction.pure.u64(op.amount),
          transaction.pure.u64(op.expectedSeq),
          transaction.pure.vector('u8', Array.from(Buffer.from(eventId, 'utf8'))),
        ],
      });
    } else {
      transaction.moveCall({
        target: `${cfg.packageId}::${cfg.moduleName}::${fnSuffix}`,
        arguments: [
          transaction.object(cfg.adminCapId),
          transaction.object(accountId),
          transaction.pure.u64(op.amount),
          transaction.pure.u64(op.expectedSeq),
          transaction.pure.vector('u8', Array.from(Buffer.from(eventId, 'utf8'))),
        ],
      });
    }
  }

  return transaction;
}

export async function settleBatch(operations: ReadonlyArray<BatchSettlementOperation>) {
  const signer = assertConfigured();
  const transaction = buildBatchSettlementTx(operations);
  const result = await executeAndNormalize(signer, transaction);
  return {
    digest: result.digest,
    status: 'SETTLED' as const,
    gasUsed: result.gasUsed,
    gasMist: result.gasMist,
    operationCount: operations.length,
    results: operations.map((op) => ({
      eventId: op.eventId,
      accountObjectId: op.accountObjectId,
      digest: result.digest,
      status: 'SETTLED' as const,
    })),
  };
}

export async function provisionTenantPolicy(input: TenantPolicyInput) {
  const signer = assertConfigured();
  const recipient = signer.toSuiAddress();
  const capTx = buildCreateTenantCapTx(input.tenantId, recipient);
  const capRes = await executeAndNormalize(signer, capTx);
  const capType = `${config.packageId}::${config.moduleName}::TenantCap`;
  const capObjectId = capRes.changedObjects.find((obj) =>
    obj.idOperation === 'Created' && (capRes.objectTypes[obj.objectId] === capType || capRes.objectTypes[obj.objectId]?.endsWith('::TenantCap')),
  )?.objectId ?? '';

  const policyTx = buildCreateTenantPolicyTx(input);
  const policyRes = await executeAndNormalize(signer, policyTx);
  const policyType = `${config.packageId}::${config.moduleName}::TenantPolicy`;
  const policyObjectId = policyRes.changedObjects.find((obj) =>
    obj.idOperation === 'Created' && (policyRes.objectTypes[obj.objectId] === policyType || policyRes.objectTypes[obj.objectId]?.endsWith('::TenantPolicy')),
  )?.objectId ?? '';

  return {
    tenantId: input.tenantId.trim(),
    capObjectId,
    policyObjectId,
    capDigest: capRes.digest,
    policyDigest: policyRes.digest,
    gasMist: capRes.gasMist + policyRes.gasMist,
  };
}

export async function listChainAccounts(tenantIdFilter?: string) {
  const signer = assertConfigured();
  const accounts: Array<{
    objectId: string;
    tenantId: string;
    customerId: string;
    balance: string;
    sequence: string;
  }> = [];
  let cursor: string | null = null;
  do {
    const page: Awaited<ReturnType<typeof suiClient.listOwnedObjects>> = await suiClient.listOwnedObjects({
      owner: signer.toSuiAddress(),
      type: `${config.packageId}::${config.moduleName}::CreditAccount`,
      cursor,
      limit: 50,
      include: { json: true },
    });
    for (const object of page.objects) {
      const json = (object as unknown as { json?: Record<string, unknown> | null }).json;
      if (!json) continue;
      const tenantId = vectorText(json.tenant_id ?? json.tenantId);
      const customerId = vectorText(json.customer_id ?? json.customerId);
      if (tenantIdFilter && tenantId !== tenantIdFilter) continue;
      accounts.push({
        objectId: object.objectId,
        tenantId,
        customerId,
        balance: String(json.balance ?? '0'),
        sequence: String(json.seq ?? '0'),
      });
    }
    cursor = page.hasNextPage ? page.cursor : null;
  } while (cursor !== null);

  return {
    network: config.network,
    packageId: config.packageId,
    moduleName: config.moduleName,
    accounts,
  };
}

export async function readTreasuryStatus(enokiConfigured: boolean) {
  const signer = assertConfigured();
  const owner = signer.toSuiAddress();
  const bal = await suiClient.getBalance({ owner, coinType: '0x2::sui::SUI' });
  const balanceRecord = bal as unknown as { balance?: { balance?: string }; totalBalance?: string };
  const suiBalanceMist = String(balanceRecord.balance?.balance ?? balanceRecord.totalBalance ?? '0');
  return {
    network: config.network,
    packageId: config.packageId,
    signerAddress: owner,
    suiBalanceMist,
    enokiConfigured,
    sponsorProvider: enokiConfigured ? 'ENOKI' : 'SIGNER_DIRECT',
    lastUpdatedAt: new Date().toISOString(),
  };
}

export async function anchorHash(batchHash: string, entryCount: number) {
  const balance = await readOnChainBalance();
  const transaction = buildAnchorHashTx(batchHash, entryCount, config, BigInt(balance.onChainBalance));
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
