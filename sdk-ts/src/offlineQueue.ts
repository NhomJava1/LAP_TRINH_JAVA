import * as crypto from 'node:crypto';
import { mkdir, open, readFile, rename, unlink } from 'node:fs/promises';
import path from 'node:path';
import type { IssueParams, OctaPointClient, RedeemParams } from './client.js';

export type QueuedOperation =
  | {
      idempotencyKey: string;
      type: 'ISSUE';
      params: IssueParams;
      enqueuedAt: string;
    }
  | {
      idempotencyKey: string;
      type: 'REDEEM';
      params: RedeemParams;
      enqueuedAt: string;
    };

export interface FlushResult {
  processed: number;
  remaining: number;
  errors: Array<{ idempotencyKey: string; message: string }>;
}

/** Storage for snapshots owned by a DurableOfflineCreditQueue. */
export interface OfflineQueueStorage {
  load(): Promise<unknown | undefined>;
  /** Atomically replace the full snapshot; a rejected save must not truncate the prior snapshot. */
  save(operations: ReadonlyArray<QueuedOperation>): Promise<void>;
}

interface EncryptedSnapshot {
  version: 1;
  algorithm: 'aes-256-gcm';
  iv: string;
  tag: string;
  ciphertext: string;
}

const SNAPSHOT_AAD = Buffer.from('octapoint-offline-queue:v1', 'utf8');

/**
 * AES-256-GCM file storage. The caller owns the 32-byte encryption key and
 * must keep it separate from this file.
 */
export class EncryptedFileOfflineQueueStorage implements OfflineQueueStorage {
  private readonly key: Buffer;

  constructor(private readonly filePath: string, encryptionKey: Uint8Array) {
    if (encryptionKey.byteLength !== 32) {
      throw new Error('Offline queue encryption key must be exactly 32 bytes');
    }
    this.key = Buffer.from(encryptionKey);
  }

  async load(): Promise<unknown | undefined> {
    let encoded: Buffer;
    try {
      encoded = await readFile(this.filePath);
    } catch (error) {
      if ((error as NodeJS.ErrnoException).code === 'ENOENT') {
        return undefined;
      }
      throw error;
    }

    try {
      const envelope = parseEncryptedSnapshot(encoded);
      const decipher = crypto.createDecipheriv('aes-256-gcm', this.key, Buffer.from(envelope.iv, 'base64'));
      decipher.setAAD(SNAPSHOT_AAD);
      decipher.setAuthTag(Buffer.from(envelope.tag, 'base64'));
      const plaintext = Buffer.concat([
        decipher.update(Buffer.from(envelope.ciphertext, 'base64')),
        decipher.final(),
      ]);
      return JSON.parse(plaintext.toString('utf8')) as unknown;
    } catch (error) {
      throw new Error('Invalid or tampered offline queue snapshot', { cause: error });
    }
  }

  async save(operations: ReadonlyArray<QueuedOperation>): Promise<void> {
    const copy = validateSnapshot(operations);
    const iv = crypto.randomBytes(12);
    const cipher = crypto.createCipheriv('aes-256-gcm', this.key, iv);
    cipher.setAAD(SNAPSHOT_AAD);
    const ciphertext = Buffer.concat([
      cipher.update(Buffer.from(JSON.stringify(copy), 'utf8')),
      cipher.final(),
    ]);
    const envelope: EncryptedSnapshot = {
      version: 1,
      algorithm: 'aes-256-gcm',
      iv: iv.toString('base64'),
      tag: cipher.getAuthTag().toString('base64'),
      ciphertext: ciphertext.toString('base64'),
    };
    const contents = Buffer.from(JSON.stringify(envelope), 'utf8');
    const directory = path.dirname(this.filePath);
    await mkdir(directory, { recursive: true, mode: 0o700 });

    const temporaryPath = path.join(
      directory,
      `.${path.basename(this.filePath)}.${process.pid}.${crypto.randomUUID()}.tmp`,
    );
    let handle: Awaited<ReturnType<typeof open>> | undefined;
    try {
      handle = await open(temporaryPath, 'wx', 0o600);
      await handle.writeFile(contents);
      await handle.chmod(0o600);
      await handle.sync();
      await handle.close();
      handle = undefined;
      await rename(temporaryPath, this.filePath);
    } finally {
      if (handle) {
        await handle.close().catch(() => undefined);
      }
      await unlink(temporaryPath).catch((error: NodeJS.ErrnoException) => {
        if (error.code !== 'ENOENT') throw error;
      });
    }
  }
}

function snapshotOperation(op: QueuedOperation): QueuedOperation {
  if (op.type === 'ISSUE') {
    return { ...op, params: { ...op.params } };
  }
  return { ...op, params: { ...op.params } };
}

/**
 * In-memory FIFO offline queue for store-and-forward POS workflows (FR-26).
 * Preserves each item's idempotencyKey so network retries never double-spend.
 */
export class OfflineCreditQueue {
  private readonly items: QueuedOperation[] = [];
  private inFlightFlush: Promise<FlushResult> | undefined;

  enqueueIssue(params: IssueParams): QueuedOperation {
    const idempotencyKey = params.idempotencyKey ?? crypto.randomUUID();
    const op: QueuedOperation = {
      idempotencyKey,
      type: 'ISSUE',
      params: { ...params, idempotencyKey },
      enqueuedAt: new Date().toISOString(),
    };
    this.items.push(op);
    return snapshotOperation(op);
  }

  enqueueRedeem(params: RedeemParams): QueuedOperation {
    const idempotencyKey = params.idempotencyKey ?? crypto.randomUUID();
    const op: QueuedOperation = {
      idempotencyKey,
      type: 'REDEEM',
      params: { ...params, idempotencyKey },
      enqueuedAt: new Date().toISOString(),
    };
    this.items.push(op);
    return snapshotOperation(op);
  }

  size(): number {
    return this.items.length;
  }

  peekAll(): ReadonlyArray<QueuedOperation> {
    return this.items.map(snapshotOperation);
  }

  /**
   * Delivers the current batch until its first failure. New enqueues wait for
   * the next flush; overlapping calls share this batch's client and report.
   */
  flush(client: Pick<OctaPointClient, 'issue' | 'redeem'>): Promise<FlushResult> {
    if (this.inFlightFlush) {
      return this.inFlightFlush;
    }

    const batch = this.items.slice();
    // Install the shared promise before invoking even a synchronous client.
    this.inFlightFlush = Promise.resolve().then(async () => {
      let processed = 0;
      const errors: FlushResult['errors'] = [];

      for (const op of batch) {
        try {
          if (op.type === 'ISSUE') {
            await client.issue({ ...op.params });
          } else {
            await client.redeem({ ...op.params });
          }
          processed++;
        } catch (err) {
          errors.push({
            idempotencyKey: op.idempotencyKey,
            message: err instanceof Error ? err.message : String(err),
          });
          break;
        }
      }

      // Only remove successful operations, retaining the suffix and late enqueues.
      this.items.splice(0, processed);
      return { processed, remaining: this.items.length, errors };
    }).finally(() => {
      this.inFlightFlush = undefined;
    });
    return this.inFlightFlush;
  }
}

/**
 * Durable FIFO queue for offline POS operations. Enqueues and acknowledgements
 * are persisted before they become visible as committed queue state.
 */
export class DurableOfflineCreditQueue {
  private items: QueuedOperation[];
  private storageWork: Promise<void> = Promise.resolve();
  private inFlightFlush: Promise<FlushResult> | undefined;

  private constructor(private readonly storage: OfflineQueueStorage, initialItems: QueuedOperation[]) {
    this.items = initialItems;
  }

  static async open(storage: OfflineQueueStorage): Promise<DurableOfflineCreditQueue> {
    const stored = await storage.load();
    return new DurableOfflineCreditQueue(storage, validateSnapshot(stored ?? []));
  }

  enqueueIssue(params: IssueParams): Promise<QueuedOperation> {
    const capturedParams = { ...params };
    const idempotencyKey = capturedParams.idempotencyKey ?? crypto.randomUUID();
    const operation: QueuedOperation = {
      idempotencyKey,
      type: 'ISSUE',
      params: { ...capturedParams, idempotencyKey },
      enqueuedAt: new Date().toISOString(),
    };
    return this.withStorage(async () => {
      const next = [...this.items, operation];
      await this.storage.save(snapshotOperations(next));
      this.items = next;
      return snapshotOperation(operation);
    });
  }

  enqueueRedeem(params: RedeemParams): Promise<QueuedOperation> {
    const capturedParams = { ...params };
    const idempotencyKey = capturedParams.idempotencyKey ?? crypto.randomUUID();
    const operation: QueuedOperation = {
      idempotencyKey,
      type: 'REDEEM',
      params: { ...capturedParams, idempotencyKey },
      enqueuedAt: new Date().toISOString(),
    };
    return this.withStorage(async () => {
      const next = [...this.items, operation];
      await this.storage.save(snapshotOperations(next));
      this.items = next;
      return snapshotOperation(operation);
    });
  }

  size(): number {
    return this.items.length;
  }

  peekAll(): ReadonlyArray<QueuedOperation> {
    return snapshotOperations(this.items);
  }

  flush(client: Pick<OctaPointClient, 'issue' | 'redeem'>): Promise<FlushResult> {
    if (this.inFlightFlush) {
      return this.inFlightFlush;
    }

    const running = Promise.resolve().then(() => this.flushBatch(client));
    this.inFlightFlush = running.finally(() => {
      this.inFlightFlush = undefined;
    });
    return this.inFlightFlush;
  }

  private async flushBatch(client: Pick<OctaPointClient, 'issue' | 'redeem'>): Promise<FlushResult> {
    const batch = await this.withStorage(async () => this.items.map(snapshotOperation));
    let processed = 0;
    const errors: FlushResult['errors'] = [];

    for (const operation of batch) {
      try {
        if (operation.type === 'ISSUE') {
          await client.issue({ ...operation.params });
        } else {
          await client.redeem({ ...operation.params });
        }
      } catch (error) {
        errors.push({ idempotencyKey: operation.idempotencyKey, message: errorMessage(error) });
        break;
      }

      try {
        await this.withStorage(async () => {
          const current = this.items[0];
          if (!current || current.idempotencyKey !== operation.idempotencyKey || current.type !== operation.type) {
            throw new Error('Durable offline queue changed during flush');
          }
          const next = this.items.slice(1);
          await this.storage.save(snapshotOperations(next));
          this.items = next;
        });
        processed++;
      } catch (error) {
        errors.push({ idempotencyKey: operation.idempotencyKey, message: errorMessage(error) });
        break;
      }
    }

    return { processed, remaining: this.size(), errors };
  }

  private withStorage<T>(work: () => Promise<T>): Promise<T> {
    const result = this.storageWork.then(work);
    this.storageWork = result.then(() => undefined, () => undefined);
    return result;
  }
}

function snapshotOperations(operations: ReadonlyArray<QueuedOperation>): QueuedOperation[] {
  return operations.map(snapshotOperation);
}

function errorMessage(error: unknown): string {
  return error instanceof Error ? error.message : String(error);
}

function parseEncryptedSnapshot(encoded: Buffer): EncryptedSnapshot {
  const parsed: unknown = JSON.parse(encoded.toString('utf8'));
  if (!isRecord(parsed)
    || Object.keys(parsed).sort().join(',') !== 'algorithm,ciphertext,iv,tag,version'
    || parsed.version !== 1
    || parsed.algorithm !== 'aes-256-gcm'
    || typeof parsed.iv !== 'string'
    || typeof parsed.tag !== 'string'
    || typeof parsed.ciphertext !== 'string') {
    throw new Error('Malformed encrypted snapshot');
  }

  const iv = strictBase64(parsed.iv);
  const tag = strictBase64(parsed.tag);
  strictBase64(parsed.ciphertext);
  if (iv.length !== 12 || tag.length !== 16) {
    throw new Error('Malformed encrypted snapshot');
  }
  return parsed as unknown as EncryptedSnapshot;
}

function strictBase64(value: string): Buffer {
  if (!value || !/^(?:[A-Za-z0-9+/]{4})*(?:[A-Za-z0-9+/]{2}==|[A-Za-z0-9+/]{3}=)?$/.test(value)) {
    throw new Error('Malformed encrypted snapshot');
  }
  const decoded = Buffer.from(value, 'base64');
  if (decoded.toString('base64') !== value) {
    throw new Error('Malformed encrypted snapshot');
  }
  return decoded;
}

function validateSnapshot(snapshot: unknown): QueuedOperation[] {
  if (!Array.isArray(snapshot)) {
    throw new Error('Malformed offline queue snapshot');
  }

  return snapshot.map((value) => {
    if (!isRecord(value)
      || Object.keys(value).sort().join(',') !== 'enqueuedAt,idempotencyKey,params,type'
      || typeof value.idempotencyKey !== 'string'
      || value.idempotencyKey.length === 0
      || typeof value.enqueuedAt !== 'string'
      || !Number.isFinite(Date.parse(value.enqueuedAt))
      || !isRecord(value.params)
      || value.params.idempotencyKey !== value.idempotencyKey
      || typeof value.params.customerId !== 'string'
      || value.params.customerId.length === 0) {
      throw new Error('Malformed offline queue snapshot');
    }

    if (value.type === 'ISSUE'
      && allowedParams(value.params, ['amountVnd', 'customerId', 'idempotencyKey', 'orderId'])
      && typeof value.params.amountVnd === 'number'
      && Number.isFinite(value.params.amountVnd)
      && optionalString(value.params.orderId)) {
      return snapshotOperation(value as unknown as QueuedOperation);
    }
    if (value.type === 'REDEEM'
      && allowedParams(value.params, ['customerId', 'idempotencyKey', 'orderId', 'pointsToRedeem'])
      && typeof value.params.pointsToRedeem === 'number'
      && Number.isFinite(value.params.pointsToRedeem)
      && optionalString(value.params.orderId)) {
      return snapshotOperation(value as unknown as QueuedOperation);
    }
    throw new Error('Malformed offline queue snapshot');
  });
}

function allowedParams(params: Record<string, unknown>, allowed: string[]): boolean {
  return Object.keys(params).every((key) => allowed.includes(key));
}

function optionalString(value: unknown): boolean {
  return value === undefined || typeof value === 'string';
}

function isRecord(value: unknown): value is Record<string, unknown> {
  return typeof value === 'object' && value !== null && !Array.isArray(value);
}

export interface OfflineBalanceSnapshot {
  snapshotId: string;
  tenantId: string;
  customerId: string;
  deviceId: string;
  spendableBalance: number;
  offlineSpendCap: number;
  version: number;
  asOf: string;
  expiresAt: string;
  signatureHex: string;
}

export type OfflineAuthorizationCode =
  | 'MISSING_SNAPSHOT'
  | 'SNAPSHOT_EXPIRED'
  | 'CUSTOMER_MISMATCH'
  | 'OFFLINE_CAP_EXCEEDED'
  | 'INVALID_POINTS';

export class OfflineAuthorizationError extends Error {
  constructor(
    public readonly code: OfflineAuthorizationCode,
    message: string,
  ) {
    super(message);
    this.name = 'OfflineAuthorizationError';
  }
}

export interface OfflineBalanceCheck {
  valid: boolean;
  reason?: OfflineAuthorizationCode;
  spendableBalance: number;
  offlineSpendCap: number;
  pendingRedeemPoints: number;
  remainingCap: number;
  snapshot?: OfflineBalanceSnapshot;
}

export interface OfflineSyncBatchResultItem {
  operationId: string;
  idempotencyKey: string;
  status: 'ACCEPTED' | 'REJECTED' | 'CONFLICT';
  reasonCode?: string | null;
  ledgerTransactionId?: string | null;
  settlementStatus?: string | null;
}

export interface OfflineSyncBatchResponse {
  batchId: string;
  snapshotId: string;
  deviceId: string;
  submittedCount: number;
  acceptedCount: number;
  rejectedCount: number;
  conflictCount: number;
  results: OfflineSyncBatchResultItem[];
}

export interface OfflineSyncClientPort {
  syncOfflineBatch(params: {
    deviceId: string;
    snapshotId: string;
    operations: Array<Record<string, unknown>>;
  }): Promise<OfflineSyncBatchResponse>;
}

export class OfflinePosManager {
  private readonly snapshotsByKey = new Map<string, OfflineBalanceSnapshot>();
  private readonly snapshotsById = new Map<string, OfflineBalanceSnapshot>();

  constructor(private readonly queue: OfflineCreditQueue | DurableOfflineCreditQueue) {}

  setSnapshot(snapshot: OfflineBalanceSnapshot): void {
    this.snapshotsById.set(snapshot.snapshotId, snapshot);
    this.snapshotsByKey.set(`${snapshot.deviceId}:${snapshot.customerId}`, snapshot);
  }

  getSnapshot(customerId: string, deviceId?: string): OfflineBalanceSnapshot | undefined {
    if (deviceId) {
      return this.snapshotsByKey.get(`${deviceId}:${customerId}`);
    }
    for (const snapshot of this.snapshotsById.values()) {
      if (snapshot.customerId === customerId) {
        return snapshot;
      }
    }
    return undefined;
  }

  checkOfflineBalance(customerId: string, now: Date = new Date(), deviceId?: string): OfflineBalanceCheck {
    const snapshot = this.getSnapshot(customerId, deviceId);
    const pendingRedeemPoints = this.queue
      .peekAll()
      .filter((op) => op.type === 'REDEEM' && op.params.customerId === customerId)
      .reduce(
        (sum, op) => sum + ('pointsToRedeem' in op.params ? Number(op.params.pointsToRedeem ?? 0) : 0),
        0,
      );

    if (!snapshot) {
      return {
        valid: false,
        reason: 'MISSING_SNAPSHOT',
        spendableBalance: 0,
        offlineSpendCap: 0,
        pendingRedeemPoints,
        remainingCap: 0,
      };
    }

    if (snapshot.customerId !== customerId) {
      return {
        valid: false,
        reason: 'CUSTOMER_MISMATCH',
        spendableBalance: snapshot.spendableBalance,
        offlineSpendCap: snapshot.offlineSpendCap,
        pendingRedeemPoints,
        remainingCap: 0,
        snapshot,
      };
    }

    const expiresAtMs = Date.parse(snapshot.expiresAt);
    if (!Number.isFinite(expiresAtMs) || now.getTime() >= expiresAtMs) {
      return {
        valid: false,
        reason: 'SNAPSHOT_EXPIRED',
        spendableBalance: snapshot.spendableBalance,
        offlineSpendCap: snapshot.offlineSpendCap,
        pendingRedeemPoints,
        remainingCap: 0,
        snapshot,
      };
    }

    const remainingCap = Math.max(0, snapshot.offlineSpendCap - pendingRedeemPoints);
    return {
      valid: remainingCap > 0,
      reason: remainingCap > 0 ? undefined : 'OFFLINE_CAP_EXCEEDED',
      spendableBalance: snapshot.spendableBalance,
      offlineSpendCap: snapshot.offlineSpendCap,
      pendingRedeemPoints,
      remainingCap,
      snapshot,
    };
  }

  async enqueueSafeRedeem(
    params: {
      customerId: string;
      pointsToRedeem: number;
      orderId?: string;
      idempotencyKey?: string;
      deviceId?: string;
    },
    now: Date = new Date(),
  ): Promise<{ operation: unknown; remainingCapAfter: number; snapshotId: string }> {
    if (!Number.isInteger(params.pointsToRedeem) || params.pointsToRedeem <= 0) {
      throw new OfflineAuthorizationError('INVALID_POINTS', 'pointsToRedeem must be a positive integer');
    }

    const status = this.checkOfflineBalance(params.customerId, now, params.deviceId);
    if (!status.snapshot) {
      throw new OfflineAuthorizationError(
        status.reason ?? 'MISSING_SNAPSHOT',
        `No offline balance snapshot available for customer ${params.customerId}`,
      );
    }
    if (!status.valid && status.reason && status.reason !== 'OFFLINE_CAP_EXCEEDED') {
      throw new OfflineAuthorizationError(
        status.reason,
        `Offline snapshot is not usable (${status.reason})`,
      );
    }
    if (params.pointsToRedeem > status.remainingCap) {
      throw new OfflineAuthorizationError(
        'OFFLINE_CAP_EXCEEDED',
        `Requested ${params.pointsToRedeem} points exceeds remaining offline cap ${status.remainingCap}`,
      );
    }

    const operation = await this.queue.enqueueRedeem({
      customerId: params.customerId,
      pointsToRedeem: params.pointsToRedeem,
      orderId: params.orderId,
      idempotencyKey: params.idempotencyKey,
    });
    return {
      operation,
      remainingCapAfter: status.remainingCap - params.pointsToRedeem,
      snapshotId: status.snapshot.snapshotId,
    };
  }

  async syncBatch(
    client: OfflineSyncClientPort,
    deviceId: string,
    snapshotId: string,
  ): Promise<OfflineSyncBatchResponse> {
    const queued = this.queue.peekAll();
    if (queued.length === 0) {
      return {
        batchId: 'empty',
        snapshotId,
        deviceId,
        submittedCount: 0,
        acceptedCount: 0,
        rejectedCount: 0,
        conflictCount: 0,
        results: [],
      };
    }

    const operations = queued.map((op) => ({
      operationId: op.idempotencyKey,
      idempotencyKey: op.idempotencyKey,
      type: op.type,
      customerId: op.params.customerId,
      orderId: op.params.orderId,
      amountVnd: op.type === 'ISSUE' && 'amountVnd' in op.params ? op.params.amountVnd : undefined,
      pointsToRedeem:
        op.type === 'REDEEM' && 'pointsToRedeem' in op.params ? op.params.pointsToRedeem : undefined,
      enqueuedAt: new Date().toISOString(),
    }));

    const response = await client.syncOfflineBatch({ deviceId, snapshotId, operations });
    const handledKeys = new Set(queued.map((op) => op.idempotencyKey));
    await this.queue.flush({
      async issue(p) {
        if (!p.idempotencyKey || !handledKeys.has(p.idempotencyKey)) {
          throw new Error('UNSYNCED_NEW_OPERATION');
        }
      },
      async redeem(p) {
        if (!p.idempotencyKey || !handledKeys.has(p.idempotencyKey)) {
          throw new Error('UNSYNCED_NEW_OPERATION');
        }
      },
    });
    return response;
  }
}
