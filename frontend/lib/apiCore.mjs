import { parseApiResponse } from './apiError.mjs';
import { handleHttpAuthFailure } from './sessionGuard.mjs';

export function createApiFetcher({ baseUrl = '', getToken, onUnauthorized }) {
  return async function apiFetch(path, init = {}) {
    const token = typeof getToken === 'function' ? getToken() : null;
    const headers = new Headers(init.headers);
    if (init.body && !headers.has('Content-Type')) {
      headers.set('Content-Type', 'application/json');
    }
    if (token && !headers.has('Authorization')) {
      headers.set('Authorization', `Bearer ${token}`);
    }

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
}
