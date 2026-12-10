'use client';

import { useEffect, useState } from 'react';
import { apiFetch } from '@/lib/api';
import { useAuthStore } from '@/store/autoStore';
import { integrationGuide, scopesForDisplay } from '@/features/developers/contracts.mjs';
import { buildCreateApiKeyBody } from '@/features/developers/api.mjs';

interface ApiKeyItem {
  id: string;
  apiKey: string;
  name: string;
  status: string;
  scopes: string;
  createdAt: string | null;
  revokedAt: string | null;
}

interface CreatedApiKey extends ApiKeyItem {
  apiSecret: string;
}

export default function ApiKeysPage() {
  const { role } = useAuthStore();
  const [keys, setKeys] = useState<ApiKeyItem[]>([]);
  const [newKeyName, setNewKeyName] = useState('');
  const [scopes, setScopes] = useState<'ISSUE,REDEEM,READ' | 'READ'>('ISSUE,REDEEM,READ');
  const [createdSecret, setCreatedSecret] = useState<CreatedApiKey | null>(null);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);
  const [copiedLabel, setCopiedLabel] = useState<string | null>(null);
  const [snippetTab, setSnippetTab] = useState<'sdk' | 'mcp'>('sdk');
  const guide = integrationGuide();

  const loadKeys = async () => {
    setLoading(true);
    setError(null);
    try {
      const data = await apiFetch<ApiKeyItem[]>('/api/portal/api-keys');
      setKeys(data);
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Không thể tải danh sách API Key');
    } finally {
      setLoading(false);
    }
  };

  useEffect(() => {
    if (role === 'STAFF') {
      return;
    }
    let active = true;
    apiFetch<ApiKeyItem[]>('/api/portal/api-keys')
      .then((data) => {
        if (active) setKeys(data);
      })
      .catch((err) => {
        if (active) setError(err instanceof Error ? err.message : 'Không thể tải danh sách API Key');
      })
      .finally(() => {
        if (active) setLoading(false);
      });
    return () => {
      active = false;
    };
  }, [role]);

  const handleCreateKey = async (e: React.FormEvent) => {
    e.preventDefault();
    setBusy(true);
    setError(null);
    try {
      const created = await apiFetch<CreatedApiKey>('/api/portal/api-keys', {
        method: 'POST',
        body: JSON.stringify(buildCreateApiKeyBody({ name: newKeyName, scopes })),
      });
      setCreatedSecret(created);
      setNewKeyName('');
      await loadKeys();
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Không thể tạo API Key');
    } finally {
      setBusy(false);
    }
  };

  const handleRotate = async (keyId: string) => {
    if (!window.confirm('Xoay vòng sẽ thu hồi key cũ ngay lập tức. Tiếp tục?')) return;
    setBusy(true);
    setError(null);
    try {
      const rotated = await apiFetch<CreatedApiKey>(`/api/portal/api-keys/${keyId}/rotate`, {
        method: 'POST',
      });
      setCreatedSecret(rotated);
      await loadKeys();
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Không thể xoay vòng key');
    } finally {
      setBusy(false);
    }
  };

  const handleRevoke = async (keyId: string) => {
    if (!window.confirm('Thu hồi key sẽ vô hiệu hóa tích hợp đang dùng key này. Tiếp tục?')) return;
    setBusy(true);
    setError(null);
    try {
      await apiFetch(`/api/portal/api-keys/${keyId}/revoke`, { method: 'POST' });
      await loadKeys();
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Không thể thu hồi key');
    } finally {
      setBusy(false);
    }
  };

  const copyText = async (value: string, label = 'Đã sao chép') => {
    try {
      if (navigator.clipboard?.writeText) {
        await navigator.clipboard.writeText(value);
        setCopiedLabel(label);
        window.setTimeout(() => setCopiedLabel(null), 2000);
        return;
      }
    } catch {
      // Fallback when Clipboard API write permission is denied
    }
    try {
      const textarea = document.createElement('textarea');
      textarea.value = value;
      textarea.style.position = 'fixed';
      textarea.style.opacity = '0';
      document.body.appendChild(textarea);
      textarea.select();
      const copied = document.execCommand('copy');
      document.body.removeChild(textarea);
      if (copied) {
        setCopiedLabel(label);
        window.setTimeout(() => setCopiedLabel(null), 2000);
      } else {
        setError('Trình duyệt không cho phép sao chép tự động. Vui lòng chọn và sao chép thủ công.');
      }
    } catch {
      setError('Trình duyệt không cho phép sao chép tự động. Vui lòng chọn và sao chép thủ công.');
    }
  };

  return (
    <div className="max-w-5xl mx-auto space-y-6">
      <div>
        <h1 className="text-2xl font-bold text-slate-900">API Key &amp; Kết nối hệ thống</h1>
        <p className="text-sm text-slate-500 mt-1">
          Tạo khóa kết nối để máy POS, website bán hàng hoặc trợ lý AI (MCP) tự động tích/đổi điểm cho cửa hàng của bạn.
        </p>
      </div>

      {copiedLabel && (
        <div role="status" className="rounded-lg border border-emerald-200 bg-emerald-50 px-4 py-2.5 text-sm text-emerald-800">
          ✓ {copiedLabel} vào bộ nhớ tạm.
        </div>
      )}

      {error && (
        <div className="rounded-lg border border-red-200 bg-red-50 px-4 py-3 text-sm text-red-700">
          {error}
        </div>
      )}

      {role === 'STAFF' ? (
        <div className="rounded-xl border border-amber-200 bg-amber-50 p-5 text-sm text-amber-800">
          Tài khoản <strong>STAFF</strong> chỉ có quyền xem dữ liệu vận hành. Chỉ chủ sở hữu Merchant mới được tạo, xoay vòng hoặc thu hồi API Key.
        </div>
      ) : (
        <>
          <form onSubmit={handleCreateKey} className="bg-white p-4 rounded-xl border border-slate-200 flex flex-wrap gap-3 items-center">
            <input
              type="text"
              value={newKeyName}
              onChange={(e) => setNewKeyName(e.target.value)}
              placeholder="Tên API Key (ví dụ: POS Quầy 1 hoặc MCP Read-Only)"
              className="w-full sm:flex-1 min-w-0 sm:min-w-[220px] max-w-full px-3 py-2 border border-slate-300 rounded-lg text-sm"
            />
            <select
              value={scopes}
              onChange={(e) => setScopes(e.target.value as 'ISSUE,REDEEM,READ' | 'READ')}
              className="w-full sm:w-auto min-w-0 max-w-full px-3 py-2 border border-slate-300 rounded-lg text-sm bg-white"
            >
              <option value="ISSUE,REDEEM,READ">POS / Website bán hàng — Cấp, Đổi &amp; Xem điểm (ISSUE,REDEEM,READ)</option>
              <option value="READ">Chỉ xem báo cáo / Trợ lý AI an toàn (READ)</option>
            </select>
            <button
              type="submit"
              disabled={busy}
              className="w-full sm:w-auto bg-slate-900 text-white px-4 py-2 rounded-lg text-sm font-medium hover:bg-slate-800 disabled:opacity-60"
            >
              + Tạo API Key mới
            </button>
          </form>

      {createdSecret && (
        <div className="min-w-0 bg-amber-50 border border-amber-300 p-5 rounded-xl space-y-3">
          <div className="flex flex-wrap items-start justify-between gap-3">
            <div className="min-w-0">
              <h2 className="font-bold text-amber-900">
                ⚠️ Hãy sao chép Secret Key ngay bây giờ!
              </h2>
              <p className="text-xs text-amber-800 mt-1">
                Vì lý do bảo mật, Secret chỉ hiển thị duy nhất một lần và không thể xem lại sau khi đóng.
              </p>
            </div>
            <button
              type="button"
              onClick={() => setCreatedSecret(null)}
              className="shrink-0 text-xs px-2.5 py-1 rounded bg-amber-200 text-amber-900 font-medium"
            >
              Đóng
            </button>
          </div>
          <div className="grid grid-cols-1 gap-3 text-sm">
            <div className="flex flex-col sm:flex-row sm:items-center gap-2 min-w-0">
              <span className="sm:w-24 shrink-0 font-medium text-amber-900">API Key:</span>
              <input
                type="text"
                readOnly
                value={createdSecret.apiKey}
                className="w-full sm:flex-1 min-w-0 max-w-full px-3 py-1.5 border rounded bg-white font-mono text-xs"
              />
              <button
                type="button"
                onClick={() => void copyText(createdSecret.apiKey, 'Đã sao chép API Key')}
                className="shrink-0 self-start sm:self-auto px-3 py-1.5 bg-blue-600 text-white rounded text-xs font-medium"
              >
                Copy Key
              </button>
            </div>
            <div className="flex flex-col sm:flex-row sm:items-center gap-2 min-w-0">
              <span className="sm:w-24 shrink-0 font-medium text-amber-900">API Secret:</span>
              <input
                type="text"
                readOnly
                value={createdSecret.apiSecret}
                className="w-full sm:flex-1 min-w-0 max-w-full px-3 py-1.5 border rounded bg-white font-mono text-xs"
              />
              <button
                type="button"
                onClick={() => void copyText(createdSecret.apiSecret, 'Đã sao chép API Secret')}
                className="shrink-0 self-start sm:self-auto px-3 py-1.5 bg-blue-600 text-white rounded text-xs font-medium"
              >
                Copy Secret
              </button>
            </div>
          </div>

          <div className="pt-2 border-t border-amber-200 space-y-2">
            <div className="flex flex-wrap items-center justify-between gap-2">
              <span className="text-xs font-semibold text-amber-950">Dùng ngay trong 1 phút (đã điền sẵn Key vừa tạo):</span>
              <div className="flex gap-1.5">
                <button
                  type="button"
                  onClick={() => setSnippetTab('sdk')}
                  className={`px-2.5 py-1 rounded text-xs font-medium ${snippetTab === 'sdk' ? 'bg-slate-900 text-white' : 'bg-white text-slate-700 border border-amber-300'}`}
                >
                  Backend / POS (SDK)
                </button>
                <button
                  type="button"
                  onClick={() => setSnippetTab('mcp')}
                  className={`px-2.5 py-1 rounded text-xs font-medium ${snippetTab === 'mcp' ? 'bg-slate-900 text-white' : 'bg-white text-slate-700 border border-amber-300'}`}
                >
                  Trợ lý AI (MCP)
                </button>
              </div>
            </div>
            <pre className="p-3 bg-slate-900 text-slate-100 rounded text-xs max-w-full overflow-x-auto">
              <code>
                {snippetTab === 'sdk'
                  ? `import { OctaPointClient } from '@octapoint/sdk';\nconst client = new OctaPointClient({\n  baseUrl: 'http://localhost:8080',\n  apiKey: '${createdSecret.apiKey}',\n  apiSecret: process.env.OCTAPOINT_API_SECRET!,\n});\nconst balance = await client.balance('0901234567');`
                  : `$env:OCTAPOINT_BASE_URL = "http://localhost:8080"\n$env:OCTAPOINT_API_KEY = "${createdSecret.apiKey}"\n$env:OCTAPOINT_API_SECRET = "<DAN_API_SECRET_VAO_DAY>"\nnpm --prefix mcp-server start`}
              </code>
            </pre>
          </div>
        </div>
      )}

      <div className="bg-white border border-slate-200 rounded-xl overflow-hidden shadow-sm">
        {/* Mobile card view */}
        <div className="md:hidden divide-y divide-slate-100">
          {loading ? (
            <div className="p-6 text-center text-sm text-slate-500">Đang tải...</div>
          ) : keys.length === 0 ? (
            <div className="p-6 text-center text-sm text-slate-500">Chưa có API Key nào.</div>
          ) : (
            keys.map((k) => (
              <article key={k.id} className="p-4 space-y-2.5 text-xs">
                <div className="flex flex-wrap items-start justify-between gap-2">
                  <div className="min-w-0">
                    <div className="text-sm font-semibold text-slate-900 break-words">{k.name}</div>
                    <div className="text-slate-500 mt-0.5">
                      {k.createdAt ? new Date(k.createdAt).toLocaleString('vi-VN') : '-'}
                    </div>
                  </div>
                  <span
                    className={`shrink-0 px-2 py-0.5 rounded font-semibold ${
                      k.status === 'ACTIVE'
                        ? 'bg-emerald-100 text-emerald-700'
                        : 'bg-red-100 text-red-700'
                    }`}
                  >
                    {k.status}
                  </span>
                </div>
                <dl className="space-y-1.5">
                  <div className="min-w-0">
                    <dt className="text-slate-500">Key ID (X-OP-Key)</dt>
                    <dd className="font-mono text-slate-700 break-all mt-0.5">{k.apiKey}</dd>
                  </div>
                  <div className="min-w-0">
                    <dt className="text-slate-500">Quyền</dt>
                    <dd className="text-slate-600 break-words mt-0.5">{scopesForDisplay(k.scopes).join(', ')}</dd>
                  </div>
                </dl>
                {k.status === 'ACTIVE' && (
                  <div className="flex flex-wrap gap-2 pt-1">
                    <button
                      type="button"
                      onClick={() => handleRotate(k.id)}
                      disabled={busy}
                      className="px-3 py-1.5 rounded border border-blue-200 text-blue-700 font-medium hover:bg-blue-50 disabled:opacity-50"
                    >
                      Xoay vòng
                    </button>
                    <button
                      type="button"
                      onClick={() => handleRevoke(k.id)}
                      disabled={busy}
                      className="px-3 py-1.5 rounded border border-red-200 text-red-700 font-medium hover:bg-red-50 disabled:opacity-50"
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
          <table className="w-full min-w-[760px] text-left text-sm">
            <thead className="bg-slate-50 border-b border-slate-200">
              <tr>
                <th className="p-4 font-semibold text-slate-600">Tên</th>
                <th className="p-4 font-semibold text-slate-600">Key ID (X-OP-Key)</th>
                <th className="p-4 font-semibold text-slate-600">Quyền</th>
                <th className="p-4 font-semibold text-slate-600">Trạng thái</th>
                <th className="p-4 font-semibold text-slate-600">Ngày tạo</th>
                <th className="p-4 font-semibold text-slate-600 text-right">Thao tác</th>
              </tr>
            </thead>
            <tbody>
              {loading ? (
                <tr>
                  <td colSpan={6} className="p-6 text-center text-slate-500">
                    Đang tải...
                  </td>
                </tr>
              ) : keys.length === 0 ? (
                <tr>
                  <td colSpan={6} className="p-6 text-center text-slate-500">
                    Chưa có API Key nào.
                  </td>
                </tr>
              ) : (
                keys.map((k) => (
                  <tr key={k.id} className="border-b border-slate-100 hover:bg-slate-50">
                    <td className="p-4 font-medium text-slate-900">{k.name}</td>
                    <td className="p-4 font-mono text-xs text-slate-700 break-all">{k.apiKey}</td>
                    <td className="p-4 text-xs text-slate-600">{scopesForDisplay(k.scopes).join(', ')}</td>
                    <td className="p-4">
                      <span
                        className={`px-2 py-0.5 rounded text-xs font-semibold ${
                          k.status === 'ACTIVE'
                            ? 'bg-emerald-100 text-emerald-700'
                            : 'bg-red-100 text-red-700'
                        }`}
                      >
                        {k.status}
                      </span>
                    </td>
                    <td className="p-4 text-xs text-slate-500 whitespace-nowrap">
                      {k.createdAt ? new Date(k.createdAt).toLocaleString('vi-VN') : '-'}
                    </td>
                    <td className="p-4 text-right whitespace-nowrap">
                      {k.status === 'ACTIVE' && (
                        <div className="inline-flex flex-wrap justify-end gap-2">
                          <button
                            type="button"
                            onClick={() => handleRotate(k.id)}
                            disabled={busy}
                            className="text-blue-600 hover:underline text-xs font-medium"
                          >
                            Xoay vòng
                          </button>
                          <button
                            type="button"
                            onClick={() => handleRevoke(k.id)}
                            disabled={busy}
                            className="text-red-600 hover:underline text-xs font-medium"
                          >
                            Thu hồi
                          </button>
                        </div>
                      )}
                    </td>
                  </tr>
                ))
              )}
            </tbody>
          </table>
        </div>
      </div>
        </>
      )}

      <section className="min-w-0 bg-white border border-slate-200 rounded-xl p-6 space-y-5" aria-labelledby="dev-center-heading">
        <h2 id="dev-center-heading" className="text-lg font-semibold text-slate-900">Developer Center</h2>
        <p className="text-sm text-slate-600">
          Hướng dẫn tích hợp TypeScript SDK và OctaPoint MCP Server cho backend merchant và AI Assistant.
        </p>

        <details className="min-w-0 border border-slate-200 rounded-lg p-4">
          <summary className="cursor-pointer font-medium text-slate-700">TypeScript SDK — khởi tạo và ký HMAC</summary>
          <pre className="mt-3 p-3 bg-slate-900 text-slate-100 rounded text-xs max-w-full overflow-x-auto"><code>{guide.tsSdkSnippet}</code></pre>
        </details>

        <details className="min-w-0 border border-slate-200 rounded-lg p-4">
          <summary className="cursor-pointer font-medium text-slate-700">OctaPoint MCP Server — công cụ cho AI Assistant</summary>
          <div className="mt-3 text-sm text-slate-700 space-y-2">
            <p>{guide.mcpNote}</p>
            <ul className="list-disc pl-5 space-y-1">
              <li>Cài đặt: <code className="bg-slate-100 px-1.5 py-0.5 rounded text-xs break-all">npm i -g @octapoint/mcp-server</code></li>
              <li>Biến môi trường: <code className="bg-slate-100 px-1.5 py-0.5 rounded text-xs break-all">OCTAPOINT_API_KEY</code>, <code className="bg-slate-100 px-1.5 py-0.5 rounded text-xs break-all">OCTAPOINT_API_SECRET</code>, <code className="bg-slate-100 px-1.5 py-0.5 rounded text-xs break-all">OCTAPOINT_BASE_URL</code></li>
              <li>Bật công cụ ghi: <code className="bg-slate-100 px-1.5 py-0.5 rounded text-xs break-all">MCP_WRITE_TOOLS_ENABLED=true</code></li>
            </ul>
          </div>
        </details>

        <details className="min-w-0 border border-slate-200 rounded-lg p-4">
          <summary className="cursor-pointer font-medium text-slate-700">Checklist tích hợp</summary>
          <ul className="mt-3 list-disc pl-5 space-y-1 text-sm text-slate-700">
            {guide.checklist.map((item, i) => <li key={i}>{item}</li>)}
          </ul>
        </details>
      </section>
    </div>
  );
}
