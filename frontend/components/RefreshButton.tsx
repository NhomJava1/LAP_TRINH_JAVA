'use client';

import { RefreshCw } from 'lucide-react';

interface RefreshButtonProps {
  onClick: () => void;
  loading?: boolean;
  disabled?: boolean;
  label?: string;
  mobileLabel?: string;
  className?: string;
}

export function RefreshButton({
  onClick,
  loading = false,
  disabled = false,
  label = 'Làm mới',
  mobileLabel = 'Làm mới',
  className = '',
}: RefreshButtonProps) {
  const isDisabled = disabled || loading;

  return (
    <button
      type="button"
      data-refresh-button="true"
      onClick={onClick}
      disabled={isDisabled}
      aria-label={label}
      className={`ml-auto inline-flex shrink-0 items-center justify-center gap-1.5 rounded-lg border border-slate-300 bg-white px-2.5 py-2 text-xs font-medium text-slate-700 hover:bg-slate-50 active:scale-95 whitespace-nowrap disabled:opacity-60 min-h-[40px] sm:px-3 sm:text-sm ${className}`.trim()}
    >
      <RefreshCw size={15} className={loading ? 'animate-spin' : undefined} aria-hidden="true" />
      <span className="sm:hidden">{mobileLabel}</span>
      <span className="hidden sm:inline">{label}</span>
    </button>
  );
}
