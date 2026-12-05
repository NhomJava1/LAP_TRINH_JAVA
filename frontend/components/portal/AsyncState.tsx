import type { ReactNode } from 'react';

type AsyncStateProps = {
  loading?: boolean;
  error?: string | null;
  empty?: boolean;
  unavailable?: boolean;
  children: ReactNode;
  loadingLabel?: string;
  emptyLabel?: string;
  unavailableLabel?: string;
};

export function AsyncState({
  loading = false,
  error,
  empty = false,
  unavailable = false,
  children,
  loadingLabel = 'Đang tải…',
  emptyLabel = 'Chưa có dữ liệu.',
  unavailableLabel = 'Dữ liệu hiện chưa khả dụng.',
}: AsyncStateProps) {
  if (loading) return <div role="status" className="portal-state">{loadingLabel}</div>;
  if (error) return <div role="alert" className="portal-state portal-state-error">{error}</div>;
  if (unavailable) return <div role="status" className="portal-state portal-state-warning">{unavailableLabel}</div>;
  if (empty) return <div className="portal-state">{emptyLabel}</div>;
  return <>{children}</>;
}
