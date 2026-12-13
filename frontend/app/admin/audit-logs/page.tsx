'use client';

import { EmptyState } from '@/components/EmptyState';
import { FeedbackBanner } from '@/components/FeedbackBanner';
import { PageHeader } from '@/components/PageHeader';
import { StatusBadge, type StatusTone } from '@/components/StatusBadge';
import { auditResultStyle } from '@/features/admin/contracts.mjs';
import { useAsyncResource } from '@/hooks/useAsyncResource';
import { API_BASE, apiFetch } from '@/lib/api';
import { formatDateTime } from '@/lib/formatters';
import { useAuthStore } from '@/store/autoStore';

interface AuditLogItem {
  id: string;
  tenantId: string | null;
  actor: string;
  actorRole: string | null;
  action: string;
  targetType: string | null;
  targetId: string | null;
  result: string;
  details: string | null;
  correlationId: string | null;
  createdAt: string | null;
}

export default function AdminAuditLogsPage() {
  const { token } = useAuthStore();

  const { data: logs, loading, error, setError, reload } = useAsyncResource<AuditLogItem[]>(
    () => apiFetch<AuditLogItem[]>('/api/admin/audit-logs'),
    {
      initialData: [],
      fallbackError: 'Không thể tải audit logs',
    },
  );

  const exportLogs = async (format: 'csv' | 'json') => {
    setError(null);
    try {
      const res = await fetch(`${API_BASE}/api/admin/audit-logs/export?format=${format}`, {
        headers: token ? { Authorization: `Bearer ${token}` } : {},
      });
      if (!res.ok) throw new Error(`HTTP ${res.status}`);
      const blob = await res.blob();
      const url = URL.createObjectURL(blob);
      const anchor = document.createElement('a');
      anchor.href = url;
      anchor.download = `audit-logs.${format}`;
      anchor.click();
      URL.revokeObjectURL(url);
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Xuất audit logs thất bại.');
    }
  };

  return (
    <div className="admin-audit-page max-w-6xl mx-auto space-y-6">
      <PageHeader
        title="Audit Logs Hệ thống"
        subtitle="Truy vết các thao tác quản trị, phát hành/thu hồi API key, chữ ký sai và replay attack (FR-15)."
        actions={
          <>
            <button
              type="button"
              onClick={() => void exportLogs('csv')}
              className="min-h-[38px] px-3 py-1.5 rounded-lg border border-slate-300 bg-white text-sm hover:bg-slate-50 whitespace-nowrap"
            >
              Xuất CSV
            </button>
            <button
              type="button"
              onClick={() => void exportLogs('json')}
              className="min-h-[38px] px-3 py-1.5 rounded-lg border border-slate-300 bg-white text-sm hover:bg-slate-50 whitespace-nowrap"
            >
              Xuất JSON
            </button>
          </>
        }
        onRefresh={() => void reload()}
        refreshing={loading}
        refreshClassName="admin-audit-refresh"
      />

      <FeedbackBanner tone="error" message={error} onDismiss={() => setError(null)} />

      {loading ? (
        <div className="admin-audit-state">Đang tải...</div>
      ) : logs.length === 0 ? (
        <div className="admin-audit-state">
          <EmptyState title="Chưa có bản ghi audit nào." />
        </div>
      ) : (
        <div className="admin-audit-cards" aria-label="Bản ghi nhật ký kiểm toán">
          {logs.map((log) => (
            <article key={log.id} className="admin-audit-card">
              <div className="admin-audit-card-heading">
                <div className="admin-audit-timestamp">
                  <span>Thời gian</span>
                  <time dateTime={log.createdAt ?? undefined}>
                    {formatDateTime(log.createdAt, '-')}
                  </time>
                </div>
                <StatusBadge
                  tone={auditResultStyle(log.result) as StatusTone}
                  className="admin-audit-result"
                >
                  {log.result}
                </StatusBadge>
              </div>
              <dl className="admin-audit-fields">
                <div>
                  <dt>Actor / Vai trò</dt>
                  <dd>
                    <span>{log.actor}</span>
                    <span>{log.actorRole || '-'}</span>
                  </dd>
                </div>
                <div>
                  <dt>Hành động</dt>
                  <dd>{log.action}</dd>
                </div>
                <div className="admin-audit-target">
                  <dt>Đối tượng</dt>
                  <dd>
                    <span>{log.targetType || '-'}</span>
                    <span>{log.targetId || '-'}</span>
                  </dd>
                </div>
                <div className="admin-audit-details">
                  <dt>Chi tiết</dt>
                  <dd>{log.details || '-'}</dd>
                </div>
              </dl>
            </article>
          ))}
        </div>
      )}

      <div
        className="admin-audit-table-scroll bg-white border border-slate-200 rounded-xl overflow-x-auto shadow-sm"
        role="region"
        aria-label="Bảng nhật ký kiểm toán"
        tabIndex={0}
      >
        <table className="w-full min-w-[760px] text-left text-xs">
          <thead className="bg-slate-50 border-b border-slate-200 text-slate-600">
            <tr>
              <th className="p-3.5 font-semibold">Thời gian</th>
              <th className="p-3.5 font-semibold">Actor</th>
              <th className="p-3.5 font-semibold">Hành động</th>
              <th className="p-3.5 font-semibold">Đối tượng</th>
              <th className="p-3.5 font-semibold">Kết quả</th>
              <th className="p-3.5 font-semibold">Chi tiết</th>
            </tr>
          </thead>
          <tbody>
            {loading ? (
              <tr>
                <td colSpan={6} className="p-6 text-center text-slate-500">
                  Đang tải...
                </td>
              </tr>
            ) : logs.length === 0 ? (
              <tr>
                <td colSpan={6} className="p-6 text-center text-slate-500">
                  Chưa có bản ghi audit nào.
                </td>
              </tr>
            ) : (
              logs.map((log) => (
                <tr key={log.id} className="border-b border-slate-100 hover:bg-slate-50">
                  <td className="p-3.5 text-slate-500 whitespace-nowrap">
                    {formatDateTime(log.createdAt, '-')}
                  </td>
                  <td className="p-3.5">
                    <div className="font-medium text-slate-900">{log.actor}</div>
                    <div className="text-slate-400">{log.actorRole || '-'}</div>
                  </td>
                  <td className="p-3.5 font-mono font-semibold text-slate-800 break-all">{log.action}</td>
                  <td className="p-3.5 font-mono text-slate-600 break-all">
                    {log.targetType}: {log.targetId || '-'}
                  </td>
                  <td className="p-3.5">
                    <StatusBadge tone={auditResultStyle(log.result) as StatusTone}>
                      {log.result}
                    </StatusBadge>
                  </td>
                  <td className="p-3.5 text-slate-600 max-w-sm truncate" title={log.details || ''}>
                    {log.details || '-'}
                  </td>
                </tr>
              ))
            )}
          </tbody>
        </table>
      </div>
    </div>
  );
}
