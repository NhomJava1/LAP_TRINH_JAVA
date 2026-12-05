import type { ReactNode } from 'react';

export type StatusTone = 'success' | 'pending' | 'warning' | 'danger' | 'neutral';

const toneClass: Record<StatusTone, string> = {
  success: 'status-badge status-badge-success',
  pending: 'status-badge status-badge-pending',
  warning: 'status-badge status-badge-warning',
  danger: 'status-badge status-badge-danger',
  neutral: 'status-badge status-badge-neutral',
};

export function StatusBadge({ tone = 'neutral', children }: { tone?: StatusTone; children: ReactNode }) {
  return <span className={toneClass[tone]}>{children}</span>;
}
