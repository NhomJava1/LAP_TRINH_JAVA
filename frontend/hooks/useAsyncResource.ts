'use client';

import { Dispatch, SetStateAction, useCallback, useEffect, useRef, useState } from 'react';

export interface UseAsyncResourceOptions<T> {
  initialData: T;
  immediate?: boolean;
  fallbackError?: string;
}

export interface AsyncResourceState<T> {
  data: T;
  setData: Dispatch<SetStateAction<T>>;
  loading: boolean;
  hasLoaded: boolean;
  error: string | null;
  setError: Dispatch<SetStateAction<string | null>>;
  reload: () => Promise<T | undefined>;
}

/**
 * Reusable client data-loader hook with race-condition protection across rapid reloads.
 */
export function useAsyncResource<T>(
  loader: () => Promise<T>,
  options: UseAsyncResourceOptions<T>,
): AsyncResourceState<T> {
  const { initialData, immediate = true, fallbackError = 'Không thể tải dữ liệu.' } = options;
  const [data, setData] = useState<T>(initialData);
  const [loading, setLoading] = useState<boolean>(immediate);
  const [hasLoaded, setHasLoaded] = useState<boolean>(false);
  const [error, setError] = useState<string | null>(null);
  const requestIdRef = useRef(0);
  const loaderRef = useRef(loader);
  useEffect(() => {
    loaderRef.current = loader;
  }, [loader]);

  const reload = useCallback(async () => {
    const requestId = ++requestIdRef.current;
    setLoading(true);
    setError(null);
    try {
      const next = await loaderRef.current();
      if (requestId === requestIdRef.current) {
        setData(next);
        setHasLoaded(true);
      }
      return next;
    } catch (err) {
      if (requestId === requestIdRef.current) {
        setError(err instanceof Error ? err.message : fallbackError);
      }
      return undefined;
    } finally {
      if (requestId === requestIdRef.current) {
        setLoading(false);
      }
    }
  }, [fallbackError]);

  useEffect(() => {
    if (!immediate) return;
    const timer = window.setTimeout(() => {
      void reload();
    }, 0);
    return () => window.clearTimeout(timer);
  }, [immediate, reload]);

  return {
    data,
    setData,
    loading,
    hasLoaded,
    error,
    setError,
    reload,
  };
}
