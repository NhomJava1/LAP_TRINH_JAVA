/**
 * @typedef {{ event: string, data: string }} SseEvent
 * @typedef {{ close: () => void }} SseConnection
 */

/**
 * Open an authenticated SSE stream without putting the JWT in the URL.
 * @param {string} url
 * @param {string} token
 * @param {(event: SseEvent) => void} onEvent
 * @param {() => void} [onOpen]
 * @param {(error: unknown) => void} [onError]
 * @param {number} [reconnectDelayMs]
 * @returns {SseConnection}
 */
export function connectAuthenticatedSse(
  url,
  token,
  onEvent,
  onOpen = () => {},
  onError = () => {},
  reconnectDelayMs = 1000,
) {
  const controller = new AbortController();
  let closed = false;
  let retryTimer = null;

  const dispatch = (event, data) => {
    if (data.length > 0 || event !== 'message') {
      onEvent({ event, data });
    }
  };

  const consume = async (response) => {
    if (!response.body) return;
    const reader = response.body.getReader();
    const decoder = new TextDecoder();
    let buffer = '';
    let event = 'message';
    let data = [];

    const flush = () => {
      dispatch(event, data.join('\n'));
      event = 'message';
      data = [];
    };

    while (!closed) {
      const result = await reader.read();
      if (result.done) {
        buffer += decoder.decode();
        break;
      }
      buffer += decoder.decode(result.value, { stream: true });
      let newline;
      while ((newline = buffer.indexOf('\n')) >= 0) {
        const line = buffer.slice(0, newline).replace(/\r$/, '');
        buffer = buffer.slice(newline + 1);
        if (line === '') {
          flush();
        } else if (line.startsWith('event:')) {
          event = line.slice(6).trim();
        } else if (line.startsWith('data:')) {
          data.push(line.slice(5).replace(/^ /, ''));
        }
      }
    }

    if (buffer.length > 0) {
      const line = buffer.replace(/\r$/, '');
      if (line.startsWith('event:')) event = line.slice(6).trim();
      if (line.startsWith('data:')) data.push(line.slice(5).replace(/^ /, ''));
    }
    if (data.length > 0) flush();
  };

  const connect = async () => {
    if (closed) return;
    try {
      const response = await fetch(url, {
        headers: {
          Accept: 'text/event-stream',
          Authorization: `Bearer ${token}`,
          'Cache-Control': 'no-cache',
        },
        signal: controller.signal,
      });
      if (!response.ok) throw new Error(`SSE request failed with status ${response.status}`);
      onOpen();
      await consume(response);
    } catch (error) {
      if (closed || error?.name === 'AbortError') return;
      onError(error);
    }
    if (!closed) {
      retryTimer = setTimeout(connect, reconnectDelayMs);
    }
  };

  void connect();
  return {
    close() {
      closed = true;
      if (retryTimer !== null) clearTimeout(retryTimer);
      controller.abort();
    },
  };
}
