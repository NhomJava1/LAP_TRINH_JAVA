'use client';

import { useEffect, useRef } from 'react';
import { AlertCircle, AlertTriangle, CheckCircle2, Info, X } from 'lucide-react';
import { shouldShowFloatingToast } from '@/features/ui/toastContracts.mjs';
import { ToastTone, useToastStore } from '@/store/toastStore';

interface FeedbackBannerProps {
  tone: ToastTone;
  message: string | null | undefined;
  onDismiss?: () => void;
  className?: string;
}

const BANNER_STYLES: Record<ToastTone, string> = {
  success: 'border-emerald-200 bg-emerald-50 text-emerald-800',
  error: 'border-red-200 bg-red-50 text-red-800',
  warning: 'border-amber-200 bg-amber-50 text-amber-900',
  info: 'border-blue-200 bg-blue-50 text-blue-900',
};

function BannerIcon({ tone }: { tone: ToastTone }) {
  switch (tone) {
    case 'success':
      return <CheckCircle2 size={17} className="mt-0.5 shrink-0 text-emerald-600" aria-hidden="true" />;
    case 'error':
      return <AlertCircle size={17} className="mt-0.5 shrink-0 text-red-600" aria-hidden="true" />;
    case 'warning':
      return <AlertTriangle size={17} className="mt-0.5 shrink-0 text-amber-600" aria-hidden="true" />;
    default:
      return <Info size={17} className="mt-0.5 shrink-0 text-blue-600" aria-hidden="true" />;
  }
}

export function FeedbackBanner({ tone, message, onDismiss, className = '' }: FeedbackBannerProps) {
  const bannerRef = useRef<HTMLDivElement>(null);

  useEffect(() => {
    const cleanMessage = typeof message === 'string' ? message.trim() : '';
    if (!cleanMessage || typeof window === 'undefined') return;
    const rect = bannerRef.current?.getBoundingClientRect();
    if (
      shouldShowFloatingToast({
        viewportWidth: window.innerWidth,
        scrollY: window.scrollY,
        bannerRectTop: rect?.top,
        bannerRectBottom: rect?.bottom,
        viewportHeight: window.innerHeight,
      })
    ) {
      useToastStore.getState().pushToast({ tone, message: cleanMessage });
    }
  }, [message, tone]);

  if (!message || !message.trim()) {
    return null;
  }

  return (
    <div
      ref={bannerRef}
      role={tone === 'error' ? 'alert' : 'status'}
      className={`flex items-start gap-2.5 rounded-lg border p-3.5 text-sm ${BANNER_STYLES[tone]} ${className}`.trim()}
    >
      <BannerIcon tone={tone} />
      <span className="min-w-0 flex-1 break-words">{message}</span>
      {onDismiss && (
        <button
          type="button"
          onClick={onDismiss}
          aria-label="Đóng thông báo"
          className="shrink-0 rounded-md p-0.5 text-current/70 hover:bg-black/5 hover:text-current"
        >
          <X size={15} aria-hidden="true" />
        </button>
      )}
    </div>
  );
}
