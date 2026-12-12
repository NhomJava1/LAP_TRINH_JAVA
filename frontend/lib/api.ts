import { createApiFetcher } from './apiCore.mjs';
import { ApiError, parseApiResponse } from './apiError.mjs';
import { useAuthStore } from '@/store/autoStore';

const publicApiUrl =
  typeof process !== 'undefined' && process.env
    ? process.env.NEXT_PUBLIC_API_URL
    : undefined;

const internalServerApiUrl =
  typeof process !== 'undefined' && process.env
    ? process.env.INTERNAL_API_URL
    : undefined;

export const API_BASE = publicApiUrl
  ? publicApiUrl.replace(/\/+$/, '')
  : typeof window !== 'undefined'
    ? ''
    : (internalServerApiUrl || 'http://127.0.0.1:8080').replace(/\/+$/, '');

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
