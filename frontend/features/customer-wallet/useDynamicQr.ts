'use client';

import { useCallback, useEffect, useRef, useState } from 'react';
import { generateMemberQrToken } from '@/lib/customerApi';
import { mapCustomerErrorMessage } from '@/features/customer/contracts.mjs';
import type { DynamicQrResponseDto } from '@/lib/customerApi';
import type { DynamicQrState } from './types';

function applyQrResponse(
  res: DynamicQrResponseDto,
  setQrData: (data: DynamicQrResponseDto) => void,
  setQrExpiresAtMs: (ms: number) => void,
  setQrRemainingSeconds: (seconds: number) => void,
) {
  const ttl = Math.max(10, Number(res.ttlSeconds) || 60);
  const parsedExp = res.expiresAt ? Date.parse(res.expiresAt) : NaN;
  const expiresAtMs = Number.isFinite(parsedExp) ? parsedExp : Date.now() + ttl * 1000;
  setQrData(res);
  setQrExpiresAtMs(expiresAtMs);
  setQrRemainingSeconds(Math.max(1, Math.ceil((expiresAtMs - Date.now()) / 1000)));
}

export function useDynamicQr(tenantSlug: string, sessionId: string, onUnauthorized?: () => void): DynamicQrState {
  const [qrData, setQrData] = useState<DynamicQrResponseDto | null>(null);
  const [qrExpiresAtMs, setQrExpiresAtMs] = useState<number | null>(null);
  const [qrRemainingSeconds, setQrRemainingSeconds] = useState(0);
  const [qrLoading, setQrLoading] = useState(false);
  const [qrError, setQrError] = useState<string | null>(null);
  const qrInFlightRef = useRef(false);

  const refreshDynamicQr = useCallback(async () => {
    if (!tenantSlug || !sessionId || qrInFlightRef.current) return;
    qrInFlightRef.current = true;
    setQrLoading(true);
    setQrError(null);
    try {
      const res = await generateMemberQrToken(tenantSlug);
      applyQrResponse(res, setQrData, setQrExpiresAtMs, setQrRemainingSeconds);
    } catch (err: unknown) {
      const apiErr = err as { status?: number };
      if (apiErr?.status === 401) {
        setQrData(null);
        setQrExpiresAtMs(null);
        onUnauthorized?.();
      } else {
        setQrError(mapCustomerErrorMessage(err));
      }
    } finally {
      qrInFlightRef.current = false;
      setQrLoading(false);
    }
  }, [tenantSlug, sessionId, onUnauthorized]);

  // Initial QR fetch when entering the Member Card tab
  useEffect(() => {
    if (!tenantSlug || !sessionId || qrData || qrLoading || qrError) return;
    let cancelled = false;
    const controller = new AbortController();
    qrInFlightRef.current = true;

    generateMemberQrToken(tenantSlug, controller.signal)
      .then((res) => {
        if (cancelled) return;
        applyQrResponse(res, setQrData, setQrExpiresAtMs, setQrRemainingSeconds);
        setQrError(null);
      })
      .catch((err: unknown) => {
        if (cancelled || controller.signal.aborted) return;
        const apiErr = err as { status?: number };
        if (apiErr?.status === 401) {
          setQrData(null);
          setQrExpiresAtMs(null);
          onUnauthorized?.();
        } else {
          setQrError(mapCustomerErrorMessage(err));
        }
      })
      .finally(() => {
        qrInFlightRef.current = false;
      });

    return () => {
      cancelled = true;
      controller.abort();
    };
  }, [tenantSlug, sessionId, qrData, qrLoading, qrError, onUnauthorized]);

  // Live 60s countdown + auto-refresh when QR expires
  useEffect(() => {
    if (!sessionId || !qrExpiresAtMs) return;
    const interval = window.setInterval(() => {
      const diffSec = Math.max(0, Math.ceil((qrExpiresAtMs - Date.now()) / 1000));
      setQrRemainingSeconds(diffSec);
      if (diffSec <= 0) void refreshDynamicQr();
    }, 1000);
    return () => window.clearInterval(interval);
  }, [sessionId, qrExpiresAtMs, refreshDynamicQr]);

  // Refresh expired QR immediately when returning from background
  useEffect(() => {
    if (!sessionId) return;
    const onVisible = () => {
      if (document.visibilityState === 'visible') {
        if (!qrExpiresAtMs || Date.now() >= qrExpiresAtMs) {
          void refreshDynamicQr();
        }
      }
    };
    document.addEventListener('visibilitychange', onVisible);
    return () => document.removeEventListener('visibilitychange', onVisible);
  }, [sessionId, qrExpiresAtMs, refreshDynamicQr]);

  return { qrData, qrRemainingSeconds, qrLoading, qrError, refreshDynamicQr };
}
