import assert from 'node:assert/strict';
import test from 'node:test';
import { connectAuthenticatedSse } from '../lib/sseClient.mjs';

test('authenticated SSE sends the bearer token in a header and dispatches named events', async () => {
  const originalFetch = globalThis.fetch;
  let requestedUrl;
  let requestedHeaders;
  globalThis.fetch = async (input, init) => {
    requestedUrl = String(input);
    requestedHeaders = new Headers(init?.headers);
    const body = new ReadableStream({
      start(controller) {
        controller.enqueue(new TextEncoder().encode(
          'event: connected\r\ndata: {"status":"CONNECTED"}\r\n\r\nevent: settlement-update\ndata: {"id":"evt-1"}\n\n',
        ));
      },
    });
    return new Response(body, {
      status: 200,
      headers: { 'Content-Type': 'text/event-stream' },
    });
  };

  try {
    const events = [];
    const client = connectAuthenticatedSse(
      'https://api.example.test/api/portal/events/stream',
      'jwt-secret-value',
      event => events.push(event),
    );

    await new Promise(resolve => setTimeout(resolve, 0));
    client.close();

    assert.equal(requestedUrl, 'https://api.example.test/api/portal/events/stream');
    assert.equal(requestedHeaders.get('Authorization'), 'Bearer jwt-secret-value');
    assert.deepEqual(events, [
      { event: 'connected', data: '{"status":"CONNECTED"}' },
      { event: 'settlement-update', data: '{"id":"evt-1"}' },
    ]);
  } finally {
    globalThis.fetch = originalFetch;
  }
});

test('authenticated SSE reconnects after the stream closes and stops after close', async () => {
  const originalFetch = globalThis.fetch;
  let requests = 0;
  globalThis.fetch = async () => {
    requests += 1;
    return new Response(null, {
      status: 200,
      headers: { 'Content-Type': 'text/event-stream' },
    });
  };

  try {
    const client = connectAuthenticatedSse('/events', 'jwt', () => {}, () => {}, () => {}, 5);
    await new Promise(resolve => setTimeout(resolve, 100));
    client.close();
    const closedRequestCount = requests;
    await new Promise(resolve => setTimeout(resolve, 20));
    assert.ok(closedRequestCount >= 2);
    assert.equal(requests, closedRequestCount);
  } finally {
    globalThis.fetch = originalFetch;
  }
});
