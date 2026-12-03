import * as crypto from 'node:crypto';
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
