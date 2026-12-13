'use client';

import type { ReactNode } from 'react';
import { RefreshButton } from '@/components/RefreshButton';

export interface PageHeaderProps {
  title: string;
  subtitle?: ReactNode;
  eyebrow?: ReactNode;
  badge?: ReactNode;
  actions?: ReactNode;
  onRefresh?: () => void;
  refreshing?: boolean;
  refreshDisabled?: boolean;
  refreshLabel?: string;
  refreshMobileLabel?: string;
  refreshClassName?: string;
  className?: string;
  titleClassName?: string;
  subtitleClassName?: string;
}

/**
 * Standard full-width page header with bottom-right refresh/action alignment across PC & mobile.
 */
export function PageHeader({
  title,
  subtitle,
  eyebrow,
  badge,
  actions,
  onRefresh,
  refreshing = false,
  refreshDisabled = false,
  refreshLabel,
  refreshMobileLabel,
  refreshClassName,
  className = '',
  titleClassName = 'text-2xl font-bold text-slate-900',
  subtitleClassName = 'mt-1 text-sm text-slate-500',
}: PageHeaderProps) {
  const hasFooterRow = Boolean(badge || actions || onRefresh);

  return (
    <div className={`space-y-3 ${className}`.trim()}>
      <div className="min-w-0">
        {eyebrow}
        <h1 className={titleClassName}>{title}</h1>
        {subtitle && <p className={subtitleClassName}>{subtitle}</p>}
      </div>
      {hasFooterRow && (
        <div className="flex flex-wrap items-center justify-between gap-2">
          <div className="flex flex-wrap items-center gap-2">
            {badge}
            {actions}
          </div>
          {onRefresh && (
            <RefreshButton
              onClick={onRefresh}
              loading={refreshing}
              disabled={refreshDisabled}
              label={refreshLabel}
              mobileLabel={refreshMobileLabel}
              className={refreshClassName}
            />
          )}
        </div>
      )}
    </div>
  );
}
