import { createServer, type IncomingMessage, type Server, type ServerResponse } from 'node:http';
import { verifyWebhookSignature } from './hmac.js';

export interface WebhookEventPayload {
  eventId?: string;
  deliveryId?: string;
  eventType?: string;
  tenantId?: string;
  timestamp?: string;
  data?: Record<string, unknown>;
  [key: string]: unknown;
}

export interface WebhookHandlerResult {
  statusCode?: number;
  body?: unknown;
}

export interface WebhookListenerOptions {
  webhookSecret: string;
  toleranceSeconds?: number;
  dedupTtlSeconds?: number;
  maxBodyBytes?: number;
  onEvent: (
    event: WebhookEventPayload,
    rawBody: string,
  ) => Promise<WebhookHandlerResult | void> | WebhookHandlerResult | void;
}

export interface RawWebhookOutcome {
  statusCode: number;
  payload: Record<string, unknown>;
}

const DEFAULT_MAX_BODY_BYTES = 1_048_576;
const DEFAULT_DEDUP_TTL_SECONDS = 300;

export class OctaPointWebhookListener {
  private readonly seenEvents = new Map<string, number>();
  private server: Server | null = null;

  constructor(private readonly options: WebhookListenerOptions) {
    if (!options.webhookSecret) {
      throw new Error('webhookSecret is required for OctaPointWebhookListener');
    }
  }

  async handleRaw(
    rawBody: string | Buffer,
    headers: IncomingMessage['headers'] | Record<string, string | string[] | undefined>,
  ): Promise<RawWebhookOutcome> {
    const timestamp = readHeader(headers, 'x-op-webhook-timestamp');
    const signature = readHeader(headers, 'x-op-webhook-signature');
    if (!timestamp || !signature) {
      return {
        statusCode: 401,
        payload: { error: 'MISSING_WEBHOOK_HEADERS', message: 'Webhook timestamp and signature headers are required' },
      };
    }

    const valid = verifyWebhookSignature({
      webhookSecret: this.options.webhookSecret,
      timestamp,
      rawBody,
      signature,
      toleranceSeconds: this.options.toleranceSeconds,
    });
    if (!valid) {
      return {
        statusCode: 401,
        payload: { error: 'INVALID_WEBHOOK_SIGNATURE', message: 'Webhook signature verification failed' },
      };
    }

    const rawText = Buffer.isBuffer(rawBody) ? rawBody.toString('utf8') : rawBody;
    let event: WebhookEventPayload;
    try {
      const parsed = JSON.parse(rawText) as unknown;
      if (typeof parsed !== 'object' || parsed === null || Array.isArray(parsed)) {
        return {
          statusCode: 400,
          payload: { error: 'INVALID_WEBHOOK_PAYLOAD', message: 'Webhook JSON body must be an object' },
        };
      }
      event = parsed as WebhookEventPayload;
    } catch {
      return {
        statusCode: 400,
        payload: { error: 'INVALID_JSON', message: 'Malformed webhook JSON payload' },
      };
    }

    const nowMs = Date.now();
    this.pruneExpired(nowMs);
    const dedupKey = firstNonBlank(event.deliveryId, event.eventId);
    if (dedupKey && this.seenEvents.has(dedupKey)) {
      return {
        statusCode: 200,
        payload: { received: true, deduplicated: true, deliveryId: dedupKey },
      };
    }

    const result = await this.options.onEvent(event, rawText);
    if (dedupKey) {
      const ttlSeconds = this.options.dedupTtlSeconds ?? DEFAULT_DEDUP_TTL_SECONDS;
      this.seenEvents.set(dedupKey, nowMs + Math.max(1, ttlSeconds) * 1000);
    }

    const responseBody =
      result && typeof result.body === 'object' && result.body !== null && !Array.isArray(result.body)
        ? (result.body as Record<string, unknown>)
        : { received: true, deduplicated: false };

    return {
      statusCode: result?.statusCode ?? 200,
      payload: responseBody,
    };
  }

  async handleRequest(req: IncomingMessage, res: ServerResponse): Promise<void> {
    if ((req.method ?? 'GET').toUpperCase() !== 'POST') {
      sendJson(res, 405, { error: 'METHOD_NOT_ALLOWED', message: 'Only POST webhook deliveries are accepted' });
      return;
    }

    const maxBytes = this.options.maxBodyBytes ?? DEFAULT_MAX_BODY_BYTES;
    try {
      const rawBody = await readRequestBody(req, maxBytes);
      const outcome = await this.handleRaw(rawBody, req.headers);
      sendJson(res, outcome.statusCode, outcome.payload);
    } catch (error) {
      if (error instanceof PayloadTooLargeError) {
        sendJson(res, 413, { error: 'PAYLOAD_TOO_LARGE', message: error.message });
        return;
      }
      sendJson(res, 500, {
        error: 'WEBHOOK_HANDLER_ERROR',
        message: error instanceof Error ? error.message : 'Unexpected webhook processing error',
      });
    }
  }

  listen(port = 0, host = '127.0.0.1'): Promise<{ port: number; host: string; url: string }> {
    if (this.server) {
      throw new Error('Webhook listener server is already running');
    }
    const server = createServer((req, res) => {
      void this.handleRequest(req, res);
    });
    this.server = server;
    return new Promise((resolve, reject) => {
      server.once('error', reject);
      server.listen(port, host, () => {
        server.off('error', reject);
        const address = server.address();
        if (!address || typeof address === 'string') {
          reject(new Error('Failed to determine bound webhook listener port'));
          return;
        }
        resolve({
          port: address.port,
          host: address.address,
          url: `http://${host}:${address.port}/webhook`,
        });
      });
    });
  }

  close(): Promise<void> {
    const server = this.server;
    this.server = null;
    if (!server) {
      return Promise.resolve();
    }
    return new Promise((resolve, reject) => {
      server.close((err) => {
        if (err) reject(err);
        else resolve();
      });
    });
  }

  private pruneExpired(nowMs: number): void {
    for (const [key, expiresAtMs] of this.seenEvents.entries()) {
      if (expiresAtMs <= nowMs) {
        this.seenEvents.delete(key);
      }
    }
  }
}

export function createWebhookHandler(
  options: WebhookListenerOptions,
): (req: IncomingMessage, res: ServerResponse) => Promise<void> {
  const listener = new OctaPointWebhookListener(options);
  return (req, res) => listener.handleRequest(req, res);
}

class PayloadTooLargeError extends Error {}

function readRequestBody(req: IncomingMessage, maxBytes: number): Promise<Buffer> {
  return new Promise((resolve, reject) => {
    const chunks: Buffer[] = [];
    let total = 0;
    req.on('data', (chunk: Buffer | string) => {
      const buf = Buffer.isBuffer(chunk) ? chunk : Buffer.from(chunk, 'utf8');
      total += buf.length;
      if (total > maxBytes) {
        req.destroy();
        reject(new PayloadTooLargeError(`Webhook body exceeds ${maxBytes} bytes`));
        return;
      }
      chunks.push(buf);
    });
    req.on('end', () => resolve(Buffer.concat(chunks)));
    req.on('error', reject);
  });
}

function sendJson(res: ServerResponse, statusCode: number, body: Record<string, unknown>): void {
  const json = JSON.stringify(body);
  res.writeHead(statusCode, {
    'Content-Type': 'application/json',
    'Content-Length': Buffer.byteLength(json),
  });
  res.end(json);
}

function readHeader(
  headers: IncomingMessage['headers'] | Record<string, string | string[] | undefined>,
  targetName: string,
): string | undefined {
  const target = targetName.toLowerCase();
  for (const [key, value] of Object.entries(headers)) {
    if (key.toLowerCase() === target) {
      if (Array.isArray(value)) {
        return value[0];
      }
      return value;
    }
  }
  return undefined;
}

function firstNonBlank(a: unknown, b: unknown): string | undefined {
  if (typeof a === 'string' && a.trim().length > 0) return a.trim();
  if (typeof b === 'string' && b.trim().length > 0) return b.trim();
  return undefined;
}
