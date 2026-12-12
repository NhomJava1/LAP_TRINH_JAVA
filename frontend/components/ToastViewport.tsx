'use client';

import { useEffect, useState } from 'react';
import { usePathname } from 'next/navigation';
import { AlertCircle, AlertTriangle, CheckCircle2, Info, X } from 'lucide-react';
import { ToastItem, ToastTone, useToastStore } from '@/store/toastStore';

const TONE_STYLES: Record<ToastTone, string> = {
  success: 'border-emerald-300 bg-emerald-50/95 text-emerald-950',
  error: 'border-red-300 bg-red-50/95 text-red-950',
  warning: 'border-amber-300 bg-amber-50/95 text-amber-950',
  info: 'border-sky-300 bg-sky-50/95 text-sky-950',
};

function ToastIcon({ tone }: { tone: ToastTone }) {
  switch (tone) {
    case 'success':
      return <CheckCircle2 size={18} className="mt-0.5 shrink-0 text-emerald-600" aria-hidden="true" />;
    case 'error':
      return <AlertCircle size={18} className="mt-0.5 shrink-0 text-red-600" aria-hidden="true" />;
    case 'warning':
      return <AlertTriangle size={18} className="mt-0.5 shrink-0 text-amber-600" aria-hidden="true" />;
    default:
      return <Info size={18} className="mt-0.5 shrink-0 text-sky-600" aria-hidden="true" />;
  }
}

function ToastCard({ item, onDismiss }: { item: ToastItem; onDismiss: (id: string) => void }) {
  const [paused, setPaused] = useState(false);

  useEffect(() => {
    if (paused) return;
    const timer = window.setTimeout(() => {
      onDismiss(item.id);
    }, item.durationMs);
    return () => window.clearTimeout(timer);
  }, [item.id, item.durationMs, paused, onDismiss]);

  return (
    <div
      data-toast-item="true"
      data-toast-tone={item.tone}
      role={item.tone === 'error' ? 'alert' : 'status'}
      onMouseEnter={() => setPaused(true)}
      onMouseLeave={() => setPaused(false)}
      onFocus={() => setPaused(true)}
      onBlur={() => setPaused(false)}
      className={`pointer-events-auto flex items-start gap-2.5 rounded-xl border px-3.5 py-3 shadow-lg backdrop-blur-md transition-all ${TONE_STYLES[item.tone]}`}
    >
      <ToastIcon tone={item.tone} />
      <span className="min-w-0 flex-1 text-sm font-medium leading-snug break-words">
        {item.message}
      </span>
      <button
        type="button"
        onClick={() => onDismiss(item.id)}
        aria-label="Đóng thông báo"
        className="shrink-0 rounded-lg p-1 text-current/70 hover:bg-black/5 hover:text-current"
      >
        <X size={16} aria-hidden="true" />
      </button>
    </div>
  );
}

export function ToastViewport() {
  const toasts = useToastStore((state) => state.toasts);
  const dismissToast = useToastStore((state) => state.dismissToast);
  const pathname = usePathname();

  useEffect(() => {
    useToastStore.getState().clearToasts();
  }, [pathname]);

  if (toasts.length === 0) {
    return null;
  }

  return (
    <div
      data-toast-viewport="true"
      aria-live="polite"
      className="pointer-events-none fixed inset-x-3 top-[64px] z-[70] flex flex-col gap-2 sm:inset-x-4 md:left-auto md:right-6 md:top-[76px] md:w-[420px]"
    >
      {toasts.map((item) => (
        <ToastCard key={item.id} item={item} onDismiss={dismissToast} />
      ))}
    </div>
  );
}
