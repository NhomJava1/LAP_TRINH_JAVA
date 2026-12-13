'use client';

import { useRef, useState } from 'react';
import { EmptyState } from '@/components/EmptyState';
import { FeedbackBanner } from '@/components/FeedbackBanner';
import { PageHeader } from '@/components/PageHeader';
import { StatusBadge, type StatusTone } from '@/components/StatusBadge';
import {
  buildRbacUpdatePayload,
  moduleStatusMeta,
  normalizeModuleRow,
  presentModuleForMerchant,
} from '@/features/governance/contracts.mjs';
import { useAsyncResource } from '@/hooks/useAsyncResource';
import { apiFetch } from '@/lib/api';
import { formatNumber } from '@/lib/formatters';

interface TenantItem {
  id: string;
  name: string;
  status: string;
}

interface RbacMatrixResponse {
  tenantId: string | null;
  roles: string[];
  permissions: string[];
  matrix: Record<string, Record<string, boolean>>;
}

interface GovernanceState {
  modules: ReturnType<typeof normalizeModuleRow>[];
  rbac: RbacMatrixResponse | null;
}

function moduleTone(tone: string): StatusTone {
  switch (tone) {
    case 'success':
      return 'success';
    case 'pending':
    case 'warning':
      return 'warning';
    default:
      return 'neutral';
  }
}

export default function AdminModulesAndRbacPage() {
  const [tenants, setTenants] = useState<TenantItem[]>([]);
  const [selectedTenantId, setSelectedTenantId] = useState('');
  const selectedTenantIdRef = useRef('');
  const initializedRef = useRef(false);
  const [busy, setBusy] = useState(false);
  const [message, setMessage] = useState<string | null>(null);

  const { data, setData, loading, error, setError, reload } = useAsyncResource<GovernanceState>(
    async () => {
      if (!initializedRef.current) {
        const [tenantList, modList, rbacRes] = await Promise.all([
          apiFetch<TenantItem[]>('/api/admin/tenants'),
          apiFetch<Record<string, unknown>[]>('/api/admin/modules'),
          apiFetch<RbacMatrixResponse>('/api/admin/rbac/matrix'),
        ]);
        initializedRef.current = true;
        setTenants(tenantList);
        const firstId = tenantList[0]?.id ?? '';
        selectedTenantIdRef.current = firstId;
        setSelectedTenantId(firstId);
        return {
          modules: modList.map(normalizeModuleRow),
          rbac: rbacRes,
        };
      }

      const tenantFilter = selectedTenantIdRef.current;
      const modPath = tenantFilter
        ? `/api/admin/modules?tenantId=${encodeURIComponent(tenantFilter)}`
        : '/api/admin/modules';
      const rbacPath = tenantFilter
        ? `/api/admin/rbac/matrix?tenantId=${encodeURIComponent(tenantFilter)}`
        : '/api/admin/rbac/matrix';
      const [mods, rbacRes] = await Promise.all([
        apiFetch<Record<string, unknown>[]>(modPath),
        apiFetch<RbacMatrixResponse>(rbacPath),
      ]);
      return {
        modules: mods.map(normalizeModuleRow),
        rbac: rbacRes,
      };
    },
    {
      initialData: { modules: [], rbac: null },
      fallbackError: 'Không thể tải danh sách module & RBAC.',
    },
  );

  const { modules, rbac } = data;

  const handleModuleAction = async (tenantId: string, moduleCode: string, action: 'deploy' | 'disable') => {
    setBusy(true);
    setError(null);
    setMessage(null);
    try {
      await apiFetch(`/api/admin/tenants/${encodeURIComponent(tenantId)}/modules/${encodeURIComponent(moduleCode)}/${action}`, {
        method: 'POST',
      });
      setMessage(`Đã ${action === 'deploy' ? 'triển khai' : 'tạm tắt'} module ${moduleCode} cho ${tenantId}.`);
      await reload();
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Cập nhật trạng thái module thất bại.');
    } finally {
      setBusy(false);
    }
  };

  const handleTogglePermission = async (roleName: string, permissionCode: string, granted: boolean) => {
    if (!selectedTenantId) {
      setError('Vui lòng chọn 1 Merchant cụ thể trước khi chỉnh sửa ma trận RBAC.');
      return;
    }
    setBusy(true);
    setError(null);
    setMessage(null);
    try {
      const payload = buildRbacUpdatePayload({
        tenantId: selectedTenantId,
        roleName,
        permissionCode,
        granted,
      });
      const updated = await apiFetch<RbacMatrixResponse>('/api/admin/rbac/matrix', {
        method: 'PUT',
        body: JSON.stringify(payload),
      });
      setData((prev) => ({ ...prev, rbac: updated }));
      setMessage(`Đã cập nhật quyền ${permissionCode} cho vai trò ${roleName} (${selectedTenantId}).`);
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Cập nhật ma trận RBAC thất bại.');
    } finally {
      setBusy(false);
    }
  };

  return (
    <div className="max-w-6xl mx-auto space-y-6">
      <PageHeader
        title="Triển khai Module Động & Ma trận RBAC"
        subtitle="Phê duyệt / triển khai module theo từng Tenant (bao gồm ONCHAIN_POLICY trên Sui) và phân quyền chi tiết."
        actions={
          <select
            value={selectedTenantId}
            onChange={(e) => {
              const next = e.target.value;
              selectedTenantIdRef.current = next;
              setSelectedTenantId(next);
              void reload();
            }}
            className="w-full sm:w-auto max-w-full min-w-0 px-3 py-1.5 border border-slate-300 rounded text-sm bg-white"
          >
            <option value="">Tất cả Merchant</option>
            {tenants.map((t) => (
              <option key={t.id} value={t.id}>
                {t.name} ({t.id})
              </option>
            ))}
          </select>
        }
        onRefresh={() => void reload()}
        refreshing={loading}
      />

      <FeedbackBanner tone="error" message={error} onDismiss={() => setError(null)} />
      <FeedbackBanner tone="success" message={message} onDismiss={() => setMessage(null)} />

      {loading ? (
        <div className="text-sm text-slate-500">Đang tải danh sách module & phân quyền...</div>
      ) : (
        <>
          <div className="bg-white border border-slate-200 rounded-md overflow-hidden">
            <div className="px-5 py-3 border-b border-slate-200 bg-slate-50 font-semibold text-sm text-slate-900">
              Danh mục Module theo Merchant ({formatNumber(modules.length)})
            </div>

            <div className="md:hidden divide-y divide-slate-100">
              {modules.length === 0 ? (
                <div className="p-4">
                  <EmptyState title="Không có module nào." />
                </div>
              ) : (
                modules.map((m) => {
                  const meta = moduleStatusMeta(m.status);
                  const view = presentModuleForMerchant(m);
                  const tenantId = m.tenantId ?? selectedTenantId;
                  return (
                    <article key={`${tenantId}-${m.moduleCode}-card`} className="p-4 space-y-2.5 min-w-0">
                      <div className="flex items-start justify-between gap-2">
                        <div className="min-w-0">
                          <div className="font-semibold text-slate-900 break-words">{view.title}</div>
                          <div className="font-mono text-[11px] text-slate-400 break-all">{m.moduleCode}</div>
                          <div className="text-xs text-slate-600 break-words mt-0.5">{m.tenantName ?? tenantId}</div>
                          <div className="text-xs font-mono text-slate-400 break-all">{tenantId}</div>
                        </div>
                        <StatusBadge tone={moduleTone(meta.tone)} className="shrink-0">
                          {meta.label}
                        </StatusBadge>
                      </div>
                      <p className="text-xs text-slate-600 break-words">{view.summary}</p>
                      <div className="text-xs font-mono text-slate-500 break-all">
                        Sui Object: {m.suiPolicyObjectId ?? m.suiCapObjectId ?? '-'}
                      </div>
                      <div className="flex flex-wrap gap-2 pt-1">
                        {tenantId && m.status !== 'DEPLOYED' && (
                          <button
                            type="button"
                            disabled={busy}
                            onClick={() => handleModuleAction(tenantId, m.moduleCode, 'deploy')}
                            className="min-h-[38px] px-3 py-1.5 rounded bg-teal-700 text-white text-xs hover:bg-teal-800 disabled:opacity-60 whitespace-nowrap"
                          >
                            Triển khai
                          </button>
                        )}
                        {tenantId && m.status === 'DEPLOYED' && (
                          <button
                            type="button"
                            disabled={busy}
                            onClick={() => handleModuleAction(tenantId, m.moduleCode, 'disable')}
                            className="min-h-[38px] px-3 py-1.5 rounded border border-slate-300 text-slate-700 text-xs hover:bg-slate-50 disabled:opacity-60 whitespace-nowrap"
                          >
                            Tạm tắt
                          </button>
                        )}
                      </div>
                    </article>
                  );
                })
              )}
            </div>

            <div className="hidden md:block overflow-x-auto">
              <table className="w-full min-w-[760px] text-left border-collapse text-sm">
                <thead>
                  <tr className="border-b border-slate-200 text-xs text-slate-500 uppercase">
                    <th className="py-2.5 px-4">Merchant</th>
                    <th className="py-2.5 px-4">Module</th>
                    <th className="py-2.5 px-4">Trạng thái</th>
                    <th className="py-2.5 px-4">Sui Object</th>
                    <th className="py-2.5 px-4 text-right">Thao tác</th>
                  </tr>
                </thead>
                <tbody className="divide-y divide-slate-100">
                  {modules.length === 0 ? (
                    <tr>
                      <td colSpan={5} className="p-6 text-center text-sm text-slate-500">
                        Không có module nào.
                      </td>
                    </tr>
                  ) : (
                    modules.map((m) => {
                      const meta = moduleStatusMeta(m.status);
                      const view = presentModuleForMerchant(m);
                      const tenantId = m.tenantId ?? selectedTenantId;
                      return (
                        <tr key={`${tenantId}-${m.moduleCode}`} className="hover:bg-slate-50">
                          <td className="py-2.5 px-4 text-xs">
                            <div className="font-medium text-slate-900 break-words">{m.tenantName ?? tenantId}</div>
                            <div className="font-mono text-slate-400 break-all">{tenantId}</div>
                          </td>
                          <td className="py-2.5 px-4">
                            <div className="font-semibold text-slate-900">{view.title}</div>
                            <div className="font-mono text-[11px] text-slate-400">{m.moduleCode}</div>
                            <div className="text-xs text-slate-600 max-w-md break-words mt-0.5">{view.summary}</div>
                          </td>
                          <td className="py-2.5 px-4 text-xs">
                            <StatusBadge tone={moduleTone(meta.tone)}>{meta.label}</StatusBadge>
                          </td>
                          <td className="py-2.5 px-4 font-mono text-xs text-slate-500 truncate max-w-[160px]">
                            {m.suiPolicyObjectId ?? m.suiCapObjectId ?? '-'}
                          </td>
                          <td className="py-2.5 px-4 text-right">
                            <div className="flex justify-end gap-2">
                              {tenantId && m.status !== 'DEPLOYED' && (
                                <button
                                  type="button"
                                  disabled={busy}
                                  onClick={() => handleModuleAction(tenantId, m.moduleCode, 'deploy')}
                                  className="px-2.5 py-1 rounded bg-teal-700 text-white text-xs hover:bg-teal-800 disabled:opacity-60 whitespace-nowrap"
                                >
                                  Triển khai
                                </button>
                              )}
                              {tenantId && m.status === 'DEPLOYED' && (
                                <button
                                  type="button"
                                  disabled={busy}
                                  onClick={() => handleModuleAction(tenantId, m.moduleCode, 'disable')}
                                  className="px-2.5 py-1 rounded border border-slate-300 text-slate-700 text-xs hover:bg-slate-50 disabled:opacity-60 whitespace-nowrap"
                                >
                                  Tạm tắt
                                </button>
                              )}
                            </div>
                          </td>
                        </tr>
                      );
                    })
                  )}
                </tbody>
              </table>
            </div>
          </div>

          {rbac && (
            <div className="min-w-0 bg-white border border-slate-200 rounded-md p-5 space-y-3">
              <div className="flex flex-wrap items-center justify-between gap-2">
                <h2 className="text-base font-semibold text-slate-900">
                  Ma trận Phân quyền (RBAC) {selectedTenantId ? `— ${selectedTenantId}` : '— Mặc định Hệ thống'}
                </h2>
                {!selectedTenantId && (
                  <span className="text-xs text-amber-700">Chọn 1 Merchant ở góc trên để bật/tắt quyền theo Tenant</span>
                )}
              </div>
              <div className="overflow-x-auto">
                <table className="w-full min-w-[480px] text-left border-collapse text-xs">
                  <thead>
                    <tr className="border-b border-slate-200 text-slate-500 uppercase">
                      <th className="py-2 px-3">Permission</th>
                      {rbac.roles.map((role) => (
                        <th key={role} className="py-2 px-3 text-center">{role}</th>
                      ))}
                    </tr>
                  </thead>
                  <tbody className="divide-y divide-slate-100">
                    {rbac.permissions.map((perm) => (
                      <tr key={perm}>
                        <td className="py-2 px-3 font-mono text-slate-800 whitespace-nowrap">{perm}</td>
                        {rbac.roles.map((role) => {
                          const checked = Boolean(rbac.matrix?.[role]?.[perm]);
                          const editable = Boolean(selectedTenantId) && role !== 'ADMIN';
                          return (
                            <td key={role} className="py-2 px-3 text-center">
                              <input
                                type="checkbox"
                                checked={checked}
                                disabled={!editable || busy}
                                onChange={(e) => handleTogglePermission(role, perm, e.target.checked)}
                                aria-label={`${role}-${perm}`}
                                className="inline-block h-[18px] w-[18px] align-middle"
                              />
                            </td>
                          );
                        })}
                      </tr>
                    ))}
                  </tbody>
                </table>
              </div>
            </div>
          )}
        </>
      )}
    </div>
  );
}
