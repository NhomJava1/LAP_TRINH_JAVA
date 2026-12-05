import assert from 'node:assert/strict';
import test from 'node:test';
import {
  OctaPointWebhookListener,
  createWebhookHandler,
  hmacSha256Hex,
  type WebhookEventPayload,
} from '../src/index.js';

function signWebhook(secret: string, timestamp: string, rawBody: string): string {
  return hmacSha256Hex(secret, `${timestamp}.${rawBody}`);
}

test('webhook listener verifies signature, invokes handler, and deduplicates repeated deliveries', async () => {
  const secret = 'whsec_test_secret_123';
  const received: WebhookEventPayload[] = [];
  const listener = new OctaPointWebhookListener({
    webhookSecret: secret,
    toleranceSeconds: 300,
    dedupTtlSeconds: 60,
    onEvent(event) {
      received.push(event);
      return { statusCode: 202, body: { accepted: true, eventType: event.eventType } };
    },
  });

  const ts = String(Math.floor(Date.now() / 1000));
  const rawBody = JSON.stringify({
    deliveryId: 'whdel_001',
    eventId: 'evt_001',
    eventType: 'CREDIT_ISSUED',
    tenantId: 'ten_1',
    data: { points: 50 },
  });
  const headers = {
    'x-op-webhook-timestamp': ts,
    'X-OP-Webhook-Signature': signWebhook(secret, ts, rawBody),
  };

  const first = await listener.handleRaw(rawBody, headers);
  assert.equal(first.statusCode, 202);
  assert.equal(first.payload.accepted, true);
  assert.equal(received.length, 1);

  const duplicate = await listener.handleRaw(rawBody, headers);
  assert.equal(duplicate.statusCode, 200);
  assert.equal(duplicate.payload.deduplicated, true);
  assert.equal(received.length, 1);
});

test('webhook listener rejects tampered or expired signatures with 401', async () => {
  const secret = 'whsec_test_secret_456';
  let called = 0;
  const listener = new OctaPointWebhookListener({
    webhookSecret: secret,
    toleranceSeconds: 60,
    onEvent() {
      called += 1;
    },
  });

  const nowSec = Math.floor(Date.now() / 1000);
  const rawBody = JSON.stringify({ deliveryId: 'whdel_bad', eventType: 'CREDIT_REDEEMED' });

  const tampered = await listener.handleRaw(rawBody, {
    'X-OP-Webhook-Timestamp': String(nowSec),
    'X-OP-Webhook-Signature': 'deadbeef'.repeat(8),
  });
  assert.equal(tampered.statusCode, 401);
  assert.equal(tampered.payload.error, 'INVALID_WEBHOOK_SIGNATURE');

  const staleTs = String(nowSec - 600);
  const stale = await listener.handleRaw(rawBody, {
    'X-OP-Webhook-Timestamp': staleTs,
    'X-OP-Webhook-Signature': signWebhook(secret, staleTs, rawBody),
  });
  assert.equal(stale.statusCode, 401);
  assert.equal(called, 0);
});

test('webhook listener serves live HTTP POST requests and createWebhookHandler delegates cleanly', async (t) => {
  const secret = 'whsec_live_http_789';
  const events: WebhookEventPayload[] = [];
  const listener = new OctaPointWebhookListener({
    webhookSecret: secret,
    onEvent(event) {
      events.push(event);
    },
  });
  t.after(async () => {
    await listener.close();
  });

  assert.equal(typeof createWebhookHandler({ webhookSecret: secret, onEvent() {} }), 'function');

  const bound = await listener.listen(0, '127.0.0.1');
  const ts = String(Math.floor(Date.now() / 1000));
  const payload = JSON.stringify({ deliveryId: 'whdel_http_1', eventType: 'SETTLEMENT_CONFIRMED' });

  const okRes = await fetch(bound.url, {
    method: 'POST',
    headers: {
      'Content-Type': 'application/json',
      'X-OP-Webhook-Timestamp': ts,
      'X-OP-Webhook-Signature': signWebhook(secret, ts, payload),
    },
    body: payload,
  });
  assert.equal(okRes.status, 200);
  const okJson = (await okRes.json()) as { received: boolean; deduplicated: boolean };
  assert.equal(okJson.received, true);
  assert.equal(okJson.deduplicated, false);
  assert.equal(events.length, 1);

  const methodErr = await fetch(bound.url, { method: 'GET' });
  assert.equal(methodErr.status, 405);
});
