import { parseApiResponse } from './apiError.mjs';
import { handleHttpAuthFailure } from './sessionGuard.mjs';

export function createApiFetcher({ baseUrl = '', getToken, onUnauthorized }) {
  const inFlightGets = new Map();

  return async function apiFetch(path, init = {}) {
    const token = typeof getToken === 'function' ? getToken() : null;
    const method = (init.method ?? 'GET').toUpperCase();
    const headers = new Headers(init.headers);
    if (init.body && !headers.has('Content-Type')) {
      headers.set('Content-Type', 'application/json');
    }
    if (token && !headers.has('Authorization')) {
      headers.set('Authorization', `Bearer ${token}`);
    }

    const canDedupe = method === 'GET' && !init.body && !init.signal;
    let dedupeKey = null;
    if (canDedupe) {
      const headerEntries = Array.from(headers.entries())
        .sort(([a], [b]) => a.localeCompare(b))
        .map(([k, v]) => `${k}:${v}`)
        .join('|');
      dedupeKey = `${baseUrl}${path}::${token ?? ''}::${headerEntries}`;
      const existing = inFlightGets.get(dedupeKey);
      if (existing) {
        return existing;
      }
    }

    const execute = async () => {
      const response = await fetch(`${baseUrl}${path}`, {
        ...init,
        headers,
        signal: init.signal ?? undefined,
      });

      const parsed = await parseApiResponse(response);
      if (!response.ok) {
        handleHttpAuthFailure({
          status: response.status,
          requestToken: token,
          currentToken: typeof getToken === 'function' ? getToken() : null,
          logout: () => onUnauthorized?.(token),
        });
        throw parsed;
      }

      return parsed;
    };

    if (!dedupeKey) {
      return execute();
    }

    const promise = execute().finally(() => {
      inFlightGets.delete(dedupeKey);
    });
    inFlightGets.set(dedupeKey, promise);
    return promise;
  };
}
