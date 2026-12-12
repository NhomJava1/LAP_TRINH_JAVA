'use client';

import { useEffect, useState } from 'react';
import { Check, LockKeyhole, LockKeyholeOpen, X } from 'lucide-react';
import AdminGrantPlanModal, { AdminGrantPlanTarget } from '@/components/AdminGrantPlanModal';
import { FeedbackBanner } from '@/components/FeedbackBanner';
import { RefreshButton } from '@/components/RefreshButton';
import { apiFetch } from '@/lib/api';
import { tenantActionLabel, validateGasQuota } from '@/features/admin/contracts.mjs';

interface TenantItem {
  id: string;
  name: string;
  email: string | null;
  phone: string | null;
  status: string;
  gasQuotaMist: number | null;
  gasUsedMist: number | null;
  subscriptionPlan: string | null;
  createdAt: string | null;
}

export default function AdminTenantManagementPage() {
  const [tenants, setTenants] = useState<TenantItem[]>([]);
  const [quotaInputs, setQuotaInputs] = useState<Record<string, string>>({});
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<string | null>(null);
  const [notice, setNotice] = useState<string | null>(null);
  const [busyId, setBusyId] = useState<string | null>(null);
  const [grantTarget, setGrantTarget] = useState<AdminGrantPlanTarget | null>(null);

  const loadTenants = async () => {
    setLoading(true);
    setError(null);
    try {
      const data = await apiFetch<TenantItem[]>('/api/admin/tenants');
      setTenants(data);
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Không thể tải danh sách tenant');
    } finally {
      setLoading(false);
    }
  };

  useEffect(() => {
    let active = true;
    apiFetch<TenantItem[]>('/api/admin/tenants')
      .then((data) => {
        if (active) setTenants(data);
      })
      .catch((err) => {
        if (active) setError(err instanceof Error ? err.message : 'Không thể tải danh sách tenant');
      })
      .finally(() => {
        if (active) setLoading(false);
      });
    return () => {
      active = false;
    };
  }, []);

  const updateStatus = async (id: string, status: 'APPROVED' | 'REJECTED' | 'SUSPENDED', tenantName: string) => {
    const action = tenantActionLabel(status);
    const impact = status === 'SUSPENDED'
      ? 'Tenant sẽ không thể tạo giao dịch mới.'
      : status === 'REJECTED'
        ? 'Tenant sẽ bị từ chối và không thể sử dụng dịch vụ.'
        : 'Tenant sẽ được duyệt và có thể tạo API Key, giao dịch.';
    if (!window.confirm(`${action} doanh nghiệp “${tenantName}”? ${impact}`)) return;
    setBusyId(id);
    setError(null);
    try {
      await apiFetch(`/api/admin/tenants/${id}/status`, {
        method: 'PATCH',
        body: JSON.stringify({ status }),
      });
      await loadTenants();
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Cập nhật trạng thái thất bại');
    } finally {
      setBusyId(null);
    }
  };

  const updateGasQuota = async (id: string, fallbackQuota: number) => {
    const raw = quotaInputs[id];
    let parsed: number;
    try {
      parsed = validateGasQuota(raw ? raw : String(fallbackQuota));
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Gas quota không hợp lệ');
      return;
    }
    setBusyId(id);
    setError(null);
    try {
      await apiFetch(`/api/admin/tenants/${id}/gas-quota`, {
        method: 'PATCH',
        body: JSON.stringify({ gasQuotaMist: parsed }),
      });
      await loadTenants();
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Cập nhật gas quota thất bại');
    } finally {
      setBusyId(null);
    }
  };

  const renderStatus = (status: string) => (
    <span
      className={`admin-tenant-status px-2.5 py-0.5 rounded text-xs font-semibold ${
        status === 'APPROVED'
          ? 'bg-emerald-100 text-emerald-700'
          : status === 'PENDING'
            ? 'bg-amber-100 text-amber-800'
            : 'bg-red-100 text-red-700'
      }`}
    >
      {status}
    </span>
  );

  const renderActions = (tenant: TenantItem) => (
    <>
      {tenant.status === 'PENDING' && (
        <>
          <button
            type="button"
            onClick={() => updateStatus(tenant.id, 'APPROVED', tenant.name)}
            disabled={busyId === tenant.id}
            className="admin-tenant-action admin-tenant-approve"
          >
            <Check size={16} aria-hidden="true" />
            <span>Duyệt</span>
          </button>
          <button
            type="button"
            onClick={() => updateStatus(tenant.id, 'REJECTED', tenant.name)}
            disabled={busyId === tenant.id}
            className="admin-tenant-action admin-tenant-reject"
          >
            <X size={16} aria-hidden="true" />
            <span>Từ chối</span>
          </button>
        </>
      )}
      {tenant.status === 'APPROVED' && (
        <button
          type="button"
          onClick={() => updateStatus(tenant.id, 'SUSPENDED', tenant.name)}
          disabled={busyId === tenant.id}
          className="admin-tenant-action admin-tenant-suspend"
        >
          <LockKeyhole size={16} aria-hidden="true" />
          <span>Khóa</span>
        </button>
      )}
      {tenant.status === 'SUSPENDED' && (
        <button
          type="button"
          onClick={() => updateStatus(tenant.id, 'APPROVED', tenant.name)}
          disabled={busyId === tenant.id}
          className="admin-tenant-action admin-tenant-approve"
        >
          <LockKeyholeOpen size={16} aria-hidden="true" />
          <span>Mở khóa</span>
        </button>
      )}
      <button
        type="button"
        onClick={() =>
          setGrantTarget({
            id: tenant.id,
            name: tenant.name,
            currentPlan: tenant.subscriptionPlan || 'STARTER',
          })
        }
        disabled={busyId === tenant.id}
        className="rounded-lg border border-teal-700 bg-teal-50 px-2.5 py-1.5 text-xs font-semibold text-teal-800 hover:bg-teal-100 whitespace-nowrap"
      >
        Cấp gói
      </button>
    </>
  );

  return (
    <div className="admin-tenants max-w-6xl mx-auto space-y-6">
      <div className="admin-tenant-heading">
        <div className="min-w-0">
          <h1 className="text-2xl font-bold text-slate-900">Quản lý Tenant (Merchant)</h1>
          <p className="text-sm text-slate-500 mt-1">
            Duyệt đăng ký mới, từ chối hoặc tạm khóa Tenant vi phạm.
          </p>
        </div>
        <div className="flex justify-end">
          <RefreshButton onClick={loadTenants} loading={loading} />
        </div>
      </div>

      <FeedbackBanner tone="error" message={error} onDismiss={() => setError(null)} />
      <FeedbackBanner tone="success" message={notice} onDismiss={() => setNotice(null)} />

      <div className="admin-tenant-list">
        {loading || tenants.length === 0 ? (
        <div className="admin-tenant-state" role={loading ? 'status' : undefined}>
          {loading ? 'Đang tải dữ liệu...' : 'Chưa có Tenant nào đăng ký.'}
        </div>
        ) : (
        <>
          <div className="admin-tenant-cards">
            {tenants.map((t) => (
              <article key={t.id} className="admin-tenant-card">
                <div className="admin-tenant-card-heading">
                  <div className="admin-tenant-card-title">
                    <h2>{t.name}</h2>
                    <span className="admin-tenant-id">{t.id}</span>
                  </div>
                  {renderStatus(t.status)}
                </div>

                <dl className="admin-tenant-details">
                  <div>
                    <dt>Email</dt>
                    <dd>{t.email || '-'}</dd>
                  </div>
                  <div>
                    <dt>Điện thoại</dt>
                    <dd>{t.phone || '-'}</dd>
                  </div>
                  <div>
                    <dt>Gói dịch vụ</dt>
                    <dd>{t.subscriptionPlan || 'STARTER'}</dd>
                  </div>
                </dl>

                <div className="admin-tenant-quota">
                  <div className="admin-tenant-gas-usage">
                    <span>Gas đã dùng</span>
                    <strong>{(t.gasUsedMist ?? 0).toLocaleString()} / {(t.gasQuotaMist ?? 0).toLocaleString()} MIST</strong>
                  </div>
                  <label htmlFor={`gas-quota-${t.id}`}>Gas quota mới (MIST)</label>
                  <div className="admin-tenant-quota-control">
                    <input
                      id={`gas-quota-${t.id}`}
                      type="number"
                      min={0}
                      placeholder={String(t.gasQuotaMist ?? 10000000000)}
                      value={quotaInputs[t.id] ?? ''}
                      onChange={(e) => setQuotaInputs((prev) => ({ ...prev, [t.id]: e.target.value }))}
                    />
                    <button
                      type="button"
                      disabled={busyId === t.id}
                      onClick={() => updateGasQuota(t.id, t.gasQuotaMist ?? 10000000000)}
                      className="admin-tenant-set-button"
                    >
                      Set
                    </button>
                  </div>
                </div>

                <div className="admin-tenant-card-actions admin-tenant-status-actions flex-wrap gap-2">
                  {renderActions(t)}
                </div>
              </article>
            ))}
          </div>

          <div
            className="admin-tenant-table-scroll"
            role="region"
            aria-label="Danh sách Tenant"
            tabIndex={0}
          >
            <table className="w-full text-left text-sm">
              <thead className="bg-slate-50 border-b border-slate-200 text-slate-600">
                <tr>
                  <th className="p-4 font-semibold">Mã Tenant</th>
                  <th className="p-4 font-semibold">Tên Doanh nghiệp</th>
                  <th className="p-4 font-semibold">Email / Gói</th>
                  <th className="p-4 font-semibold">Gas Quota (MIST)</th>
                  <th className="p-4 font-semibold">Trạng thái</th>
                  <th className="admin-tenant-actions-header p-4 font-semibold text-right">Thao tác</th>
                </tr>
              </thead>
              <tbody>
                {tenants.map((t) => (
                  <tr key={t.id} className="admin-tenant-table-row border-b border-slate-100 hover:bg-slate-50">
                    <td className="p-4 font-mono text-xs text-blue-700">{t.id}</td>
                    <td className="p-4 font-semibold text-slate-900">{t.name}</td>
                    <td className="p-4 text-slate-600">
                      <div>{t.email || '-'}</div>
                      <div className="text-xs text-slate-400">
                        {t.subscriptionPlan || 'STARTER'} • {t.phone || '-'}
                      </div>
                    </td>
                    <td className="p-4 text-xs text-slate-600 space-y-1">
                      <div className="font-mono">
                        {(t.gasUsedMist ?? 0).toLocaleString()} / {(t.gasQuotaMist ?? 0).toLocaleString()}
                      </div>
                      <div className="flex items-center gap-1">
                        <input
                          type="number"
                          min={0}
                          placeholder={String(t.gasQuotaMist ?? 10000000000)}
                          value={quotaInputs[t.id] ?? ''}
                          onChange={(e) => setQuotaInputs((prev) => ({ ...prev, [t.id]: e.target.value }))}
                          className="w-28 h-9 min-h-[36px] px-2 py-1.5 border border-slate-300 rounded text-xs font-mono"
                        />
                        <button
                          type="button"
                          disabled={busyId === t.id}
                          onClick={() => updateGasQuota(t.id, t.gasQuotaMist ?? 10000000000)}
                          className="h-9 min-h-[36px] px-2.5 py-1.5 rounded bg-slate-800 text-white text-xs hover:bg-slate-700 whitespace-nowrap"
                        >
                          Set
                        </button>
                      </div>
                    </td>
                    <td className="p-4">{renderStatus(t.status)}</td>
                    <td className="admin-tenant-actions-cell p-4 text-right">
                      <div className="admin-tenant-status-actions">{renderActions(t)}</div>
                    </td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
        </>
        )}
      </div>

      <AdminGrantPlanModal
        key={grantTarget?.id ?? 'closed'}
        tenant={grantTarget}
        onClose={() => setGrantTarget(null)}
        onSuccess={({ plan }) => {
          const targetName = grantTarget?.name ?? '';
          setGrantTarget(null);
          setNotice(`Đã cấp gói ${plan} cho "${targetName}".`);
          void loadTenants();
        }}
      />
    </div>
  );
}
