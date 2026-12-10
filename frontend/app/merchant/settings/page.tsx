'use client';

import Link from 'next/link';
import { useEffect, useState } from 'react';
import { apiFetch } from '@/lib/api';
import { collectPanelResults } from '@/features/settings/panels.mjs';

interface WebhookConfig {
  webhookUrl: string | null;
  hasSecret: boolean;
}

interface WebhookDelivery {
  id: string;
  eventId: string;
  targetUrl: string;
  status: string;
  attemptCount: number;
  lastHttpStatus: number | null;
  lastError: string | null;
  createdAt: string | null;
}

interface StaffItem {
  id: string;
  name: string;
  email: string;
  role: string;
  createdAt: string | null;
}

interface IdentityLinkItem {
  id: string;
  provider: string;
  email: string | null;
  suiZkLoginAddress?: string | null;
  suiAddress?: string | null;
  linkedAt?: string | null;
  lastLoginAt?: string | null;
}

export default function MerchantSettingsPage() {
  const [webhookUrl, setWebhookUrl] = useState('');
  const [webhookSecret, setWebhookSecret] = useState('');
  const [hasSecret, setHasSecret] = useState(false);
  const [deliveries, setDeliveries] = useState<WebhookDelivery[]>([]);

  const [staff, setStaff] = useState<StaffItem[]>([]);
  const [identities, setIdentities] = useState<IdentityLinkItem[]>([]);
  const [staffName, setStaffName] = useState('');
  const [staffEmail, setStaffEmail] = useState('');
  const [staffPassword, setStaffPassword] = useState('');

  const [loading, setLoading] = useState(true);
  const [busy, setBusy] = useState(false);
  const [message, setMessage] = useState<string | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [panelErrors, setPanelErrors] = useState<{ webhook: string | null; deliveries: string | null; staff: string | null }>({ webhook: null, deliveries: null, staff: null });

  const applyPanelResults = (results: Awaited<ReturnType<typeof collectPanelResults>>) => {
    if (results.webhook.value) {
      setWebhookUrl(results.webhook.value.webhookUrl ?? '');
      setHasSecret(results.webhook.value.hasSecret);
    }
    if (results.deliveries.value) setDeliveries(results.deliveries.value);
    if (results.staff.value) setStaff(results.staff.value);
    setPanelErrors({
      webhook: results.webhook.error ? 'Không tải được cấu hình webhook.' : null,
      deliveries: results.deliveries.error ? 'Không tải được lịch sử gửi webhook.' : null,
      staff: results.staff.error ? 'Không tải được danh sách nhân viên.' : null,
    });
  };

  const refreshAll = async () => {
    const [results, idRes] = await Promise.all([
      collectPanelResults({
        webhook: apiFetch<WebhookConfig>('/api/portal/webhook'),
        deliveries: apiFetch<WebhookDelivery[]>('/api/portal/webhook/deliveries'),
        staff: apiFetch<StaffItem[]>('/api/portal/staff'),
      }),
      apiFetch<IdentityLinkItem[]>('/api/portal/identities').catch(() => [] as IdentityLinkItem[]),
    ]);
    applyPanelResults(results);
    setIdentities(idRes);
  };

  useEffect(() => {
    let active = true;
    Promise.all([
      collectPanelResults({
        webhook: apiFetch<WebhookConfig>('/api/portal/webhook'),
        deliveries: apiFetch<WebhookDelivery[]>('/api/portal/webhook/deliveries'),
        staff: apiFetch<StaffItem[]>('/api/portal/staff'),
      }),
      apiFetch<IdentityLinkItem[]>('/api/portal/identities').catch(() => [] as IdentityLinkItem[]),
    ])
      .then(([results, idRes]) => {
        if (!active) return;
        applyPanelResults(results);
        setIdentities(idRes);
      })
      .finally(() => {
        if (active) setLoading(false);
      });
    return () => {
      active = false;
    };
  }, []);

  const handleSaveWebhook = async (e: React.FormEvent) => {
    e.preventDefault();
    setBusy(true);
    setError(null);
    setMessage(null);
    try {
      await apiFetch('/api/portal/webhook', {
        method: 'PUT',
        body: JSON.stringify({ webhookUrl, webhookSecret: webhookSecret || undefined }),
      });
      setWebhookSecret('');
      await refreshAll();
      setMessage('Đã lưu cấu hình Webhook HMAC-SHA256!');
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Lưu webhook thất bại');
    } finally {
      setBusy(false);
    }
  };

  const handleTestWebhook = async () => {
    setBusy(true);
    setError(null);
    setMessage(null);
    try {
      const res = await apiFetch<WebhookDelivery>('/api/portal/webhook/test', { method: 'POST' });
      await refreshAll();
      setMessage(`Webhook test status: ${res.status} (HTTP ${res.lastHttpStatus ?? 'N/A'})`);
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Test webhook thất bại');
    } finally {
      setBusy(false);
    }
  };

  const handleCreateStaff = async (e: React.FormEvent) => {
    e.preventDefault();
    setBusy(true);
    setError(null);
    setMessage(null);
    try {
      await apiFetch('/api/portal/staff', {
        method: 'POST',
        body: JSON.stringify({ name: staffName, email: staffEmail, password: staffPassword }),
      });
      setStaffName('');
      setStaffEmail('');
      setStaffPassword('');
      await refreshAll();
      setMessage('Đã tạo tài khoản STAFF (chỉ đọc)!');
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Tạo nhân viên thất bại');
    } finally {
      setBusy(false);
    }
  };

  if (loading) return <div className="text-slate-500">Đang tải cài đặt Merchant...</div>;

  return (
    <div className="max-w-5xl mx-auto space-y-8">
      <div>
        <h1 className="text-2xl font-bold text-slate-900">Webhook và nhân viên</h1>
        <p className="text-sm text-slate-500 mt-1">
          Quản lý thông báo giao dịch và tài khoản STAFF chỉ đọc.
        </p>
        <Link href="/merchant/billing" className="mt-3 inline-flex rounded-lg border border-slate-300 bg-white px-4 py-2 text-sm font-medium hover:bg-slate-50">
          Quản lý gói dịch vụ và hóa đơn
        </Link>
      </div>

      {message && (
        <div className="p-4 rounded-lg bg-emerald-50 border border-emerald-200 text-emerald-800 text-sm">
          {message}
        </div>
      )}
      {error && (
        <div className="p-4 rounded-lg bg-red-50 border border-red-200 text-red-700 text-sm">
          {error}
        </div>
      )}

      {/* Webhook (FR-28) */}
      <section className="bg-white p-6 rounded-xl border border-slate-200 shadow-sm space-y-4">
        <h2 className="text-lg font-semibold text-slate-800">1. Webhook Thông báo Settlement</h2>
        {panelErrors.webhook && <p role="alert" className="rounded-lg bg-amber-50 p-3 text-sm text-amber-900">{panelErrors.webhook}</p>}
        <form onSubmit={handleSaveWebhook} className="grid grid-cols-1 md:grid-cols-3 gap-3 items-end">
          <div className="md:col-span-2">
            <label className="block text-xs font-medium text-slate-600 mb-1">Webhook Endpoint URL</label>
            <input
              type="url"
              value={webhookUrl}
              onChange={(e) => setWebhookUrl(e.target.value)}
              placeholder="https://merchant.example.com/webhooks/octapoint"
              className="w-full px-3 py-2 border border-slate-300 rounded-lg text-sm"
            />
          </div>
          <div>
            <label className="block text-xs font-medium text-slate-600 mb-1">
              Webhook Secret {hasSecret ? '(đã cấu hình)' : ''}
            </label>
            <input
              type="text"
              value={webhookSecret}
              onChange={(e) => setWebhookSecret(e.target.value)}
              placeholder="whsec_..."
              className="w-full px-3 py-2 border border-slate-300 rounded-lg text-sm font-mono"
            />
          </div>
          <div className="md:col-span-3 flex flex-wrap gap-2 justify-end">
            <button
              type="button"
              disabled={busy || !webhookUrl}
              onClick={handleTestWebhook}
              className="px-4 py-2 rounded-lg border border-slate-300 text-sm font-medium hover:bg-slate-50 disabled:opacity-50"
            >
              Gửi Webhook Test
            </button>
            <button
              type="submit"
              disabled={busy}
              className="px-4 py-2 rounded-lg bg-blue-600 text-white text-sm font-medium hover:bg-blue-700 disabled:opacity-50"
            >
              Lưu Webhook
            </button>
          </div>
        </form>

        {panelErrors.deliveries && <p role="alert" className="rounded-lg bg-amber-50 p-3 text-sm text-amber-900">{panelErrors.deliveries}</p>}
        {deliveries.length > 0 && (
          <>
            {/* Mobile card view */}
            <div className="md:hidden space-y-2.5 pt-2 text-xs">
              {deliveries.slice(0, 8).map((d) => (
                <article key={d.id} className="border border-slate-200 rounded-lg p-3 space-y-1.5">
                  <div className="flex flex-wrap items-start justify-between gap-2">
                    <span className="font-mono font-semibold text-slate-900 break-all min-w-0">{d.eventId}</span>
                    <span className="shrink-0 font-semibold text-slate-700">{d.status}</span>
                  </div>
                  <div className="text-slate-600 break-all">{d.targetUrl}</div>
                  <div className="flex flex-wrap items-center justify-between gap-2 text-slate-500">
                    <span>HTTP / Attempts: {d.lastHttpStatus ?? d.lastError ?? '-'} ({d.attemptCount})</span>
                    <span>{d.createdAt ? new Date(d.createdAt).toLocaleString('vi-VN') : '-'}</span>
                  </div>
                </article>
              ))}
            </div>

            {/* Desktop & Tablet table view */}
            <div className="hidden md:block portal-table-scroll pt-2">
              <table className="w-full min-w-[640px] text-left text-xs">
                <thead className="bg-slate-50 border-y border-slate-200 text-slate-600">
                  <tr>
                    <th className="p-2.5">Event ID</th>
                    <th className="p-2.5">URL</th>
                    <th className="p-2.5">Trạng thái</th>
                    <th className="p-2.5">HTTP / Attempts</th>
                    <th className="p-2.5">Thời gian</th>
                  </tr>
                </thead>
                <tbody>
                  {deliveries.slice(0, 8).map((d) => (
                    <tr key={d.id} className="border-b border-slate-100">
                      <td className="p-2.5 font-mono break-all">{d.eventId}</td>
                      <td className="p-2.5 truncate max-w-[200px]">{d.targetUrl}</td>
                      <td className="p-2.5 font-semibold">{d.status}</td>
                      <td className="p-2.5">{d.lastHttpStatus ?? d.lastError ?? '-'} ({d.attemptCount})</td>
                      <td className="p-2.5 text-slate-500">
                        {d.createdAt ? new Date(d.createdAt).toLocaleString('vi-VN') : '-'}
                      </td>
                    </tr>
                  ))}
                </tbody>
              </table>
            </div>
          </>
        )}
      </section>

      {/* Staff RBAC (FR-31) */}
      <section className="bg-white p-6 rounded-xl border border-slate-200 shadow-sm space-y-4">
        <h2 className="text-lg font-semibold text-slate-800">2. Tài khoản nhân viên (STAFF chỉ đọc)</h2>
        {panelErrors.staff && <p role="alert" className="rounded-lg bg-amber-50 p-3 text-sm text-amber-900">{panelErrors.staff}</p>}
        <form onSubmit={handleCreateStaff} className="grid grid-cols-1 md:grid-cols-4 gap-3 items-end">
          <div>
            <label className="block text-xs font-medium text-slate-600 mb-1">Họ tên</label>
            <input
              type="text"
              value={staffName}
              onChange={(e) => setStaffName(e.target.value)}
              placeholder="Nhân viên Kho A"
              className="w-full px-3 py-2 border border-slate-300 rounded-lg text-sm"
            />
          </div>
          <div>
            <label className="block text-xs font-medium text-slate-600 mb-1">Email</label>
            <input
              type="email"
              required
              value={staffEmail}
              onChange={(e) => setStaffEmail(e.target.value)}
              placeholder="staff@merchant.vn"
              className="w-full px-3 py-2 border border-slate-300 rounded-lg text-sm"
            />
          </div>
          <div>
            <label className="block text-xs font-medium text-slate-600 mb-1">Mật khẩu</label>
            <input
              type="password"
              required
              value={staffPassword}
              onChange={(e) => setStaffPassword(e.target.value)}
              placeholder="Tối thiểu 8 ký tự"
              className="w-full px-3 py-2 border border-slate-300 rounded-lg text-sm"
            />
          </div>
          <button
            type="submit"
            disabled={busy}
            className="px-4 py-2 rounded-lg bg-slate-900 text-white text-sm font-medium hover:bg-slate-800 disabled:opacity-50"
          >
            + Thêm STAFF
          </button>
        </form>

        {/* Mobile card view */}
        <div className="md:hidden divide-y divide-slate-100 border border-slate-200 rounded-lg">
          {staff.length === 0 ? (
            <div className="p-4 text-center text-xs text-slate-500">Chưa có tài khoản nhân viên nào.</div>
          ) : (
            staff.map((u) => (
              <article key={u.id} className="p-3.5 space-y-2 text-xs">
                <div className="flex flex-wrap items-start justify-between gap-2">
                  <div className="min-w-0">
                    <div className="font-semibold text-slate-900 break-words">{u.name}</div>
                    <div className="font-mono text-slate-600 break-all mt-0.5">{u.email}</div>
                  </div>
                  <span className="shrink-0 px-2 py-0.5 rounded font-semibold bg-slate-100 text-slate-700">
                    {u.role}
                  </span>
                </div>
                {u.role === 'STAFF' && (
                  <div className="pt-1">
                    <button
                      type="button"
                      disabled={busy}
                      onClick={async () => {
                        setBusy(true);
                        setError(null);
                        try {
                          await apiFetch(`/api/portal/staff/${encodeURIComponent(u.id)}`, { method: 'DELETE' });
                          setMessage(`Đã vô hiệu hóa tài khoản ${u.email}.`);
                          await refreshAll();
                        } catch (err) {
                          setError(err instanceof Error ? err.message : 'Xóa STAFF thất bại.');
                        } finally {
                          setBusy(false);
                        }
                      }}
                      className="px-3 py-1.5 rounded border border-red-300 text-red-700 font-medium hover:bg-red-50 disabled:opacity-50"
                    >
                      Thu hồi
                    </button>
                  </div>
                )}
              </article>
            ))
          )}
        </div>

        {/* Desktop & Tablet table view */}
        <div className="hidden md:block portal-table-scroll">
          <table className="w-full min-w-[540px] text-left text-sm">
            <thead className="bg-slate-50 border-y border-slate-200 text-slate-600">
              <tr>
                <th className="p-3 font-semibold">Tên</th>
                <th className="p-3 font-semibold">Email</th>
                <th className="p-3 font-semibold">Vai trò</th>
                <th className="p-3 font-semibold text-right">Thao tác</th>
              </tr>
            </thead>
            <tbody>
              {staff.map((u) => (
                <tr key={u.id} className="border-b border-slate-100">
                  <td className="p-3 font-medium text-slate-900">{u.name}</td>
                  <td className="p-3 font-mono text-xs break-all">{u.email}</td>
                  <td className="p-3">
                    <span className="px-2 py-0.5 rounded text-xs font-semibold bg-slate-100 text-slate-700">
                      {u.role}
                    </span>
                  </td>
                  <td className="p-3 text-right whitespace-nowrap">
                    {u.role === 'STAFF' && (
                      <button
                        type="button"
                        disabled={busy}
                        onClick={async () => {
                          setBusy(true);
                          setError(null);
                          try {
                            await apiFetch(`/api/portal/staff/${encodeURIComponent(u.id)}`, { method: 'DELETE' });
                            setMessage(`Đã vô hiệu hóa tài khoản ${u.email}.`);
                            await refreshAll();
                          } catch (err) {
                            setError(err instanceof Error ? err.message : 'Xóa STAFF thất bại.');
                          } finally {
                            setBusy(false);
                          }
                        }}
                        className="px-2.5 py-1 rounded border border-red-300 text-red-700 text-xs hover:bg-red-50 disabled:opacity-50"
                      >
                        Thu hồi
                      </button>
                    )}
                  </td>
                </tr>
              ))}
            </tbody>
          </table>
        </div>
      </section>

      {/* Linked OIDC / zkLogin Identities */}
      <section className="bg-white p-6 rounded-xl border border-slate-200 shadow-sm space-y-3">
        <h2 className="text-lg font-semibold text-slate-800">3. Danh tính OIDC / Enoki zkLogin Đã Liên kết</h2>
        {identities.length === 0 ? (
          <p className="text-sm text-slate-500">Chưa có danh tính Google / zkLogin nào được liên kết.</p>
        ) : (
          <div className="space-y-2 text-xs">
            {identities.map((id) => (
              <div key={id.id} className="flex flex-col sm:flex-row sm:items-center justify-between gap-3 border border-slate-200 rounded p-3 min-w-0">
                <div className="min-w-0 space-y-0.5">
                  <div className="font-semibold text-slate-900 break-words">
                    {id.provider} · {id.email ?? '-'}
                  </div>
                  <div className="font-mono text-slate-500 break-all">
                    Sui Address: {id.suiZkLoginAddress ?? id.suiAddress ?? 'Chưa derive qua Enoki'}
                  </div>
                  {(id.linkedAt ?? id.lastLoginAt) && (
                    <div className="text-slate-400">
                      Liên kết: {new Date(id.linkedAt ?? id.lastLoginAt ?? '').toLocaleString('vi-VN')}
                    </div>
                  )}
                </div>
                <button
                  type="button"
                  disabled={busy}
                  onClick={async () => {
                    setBusy(true);
                    setError(null);
                    try {
                      await apiFetch(`/api/portal/identities/${encodeURIComponent(id.id)}`, { method: 'DELETE' });
                      setMessage('Đã hủy liên kết danh tính OIDC.');
                      await refreshAll();
                    } catch (err) {
                      setError(err instanceof Error ? err.message : 'Hủy liên kết thất bại.');
                    } finally {
                      setBusy(false);
                    }
                  }}
                  className="shrink-0 self-start sm:self-center px-3 py-1.5 rounded border border-slate-300 text-slate-700 hover:bg-slate-50"
                >
                  Hủy liên kết
                </button>
              </div>
            ))}
          </div>
        )}
      </section>
    </div>
  );
}
