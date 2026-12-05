import { createApiFetcher } from './apiCore.mjs';
import { ApiError, parseApiResponse } from './apiError.mjs';
import { useAuthStore } from '@/store/autoStore';

export const API_BASE = (
  typeof process !== 'undefined' && process.env
    ? process.env.NEXT_PUBLIC_API_URL
    : undefined
) || 'http://localhost:8080';

const rawApiFetch = createApiFetcher({
  baseUrl: API_BASE,
  getToken: () => useAuthStore.getState().token,
  onUnauthorized: () => {
    useAuthStore.getState().logout();
  },
});

export async function apiFetch<T = unknown>(
  path: string,
  init: RequestInit = {},
): Promise<T> {
  return rawApiFetch(path, init) as Promise<T>;
}

export { ApiError, parseApiResponse };

export default apiFetch;
