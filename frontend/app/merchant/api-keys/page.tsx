'use client';

import { useEffect, useState } from 'react';
import { EmptyState } from '@/components/EmptyState';
import { FeedbackBanner } from '@/components/FeedbackBanner';
import { PageHeader } from '@/components/PageHeader';
import { StatusBadge } from '@/components/StatusBadge';
import { useAsyncResource } from '@/hooks/useAsyncResource';
import { apiFetch } from '@/lib/api';
import { formatDateTime } from '@/lib/formatters';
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

type SnippetTab = 'sdk' | 'ollama' | 'mcp';

function buildQuickstartSnippet(tab: SnippetTab, created: CreatedApiKey): string {
  const isReadOnly = created.scopes
    .split(',')
    .map((s) => s.trim())
    .filter(Boolean)
    .every((s) => s === 'READ');

  if (tab === 'sdk') {
    return [
      `import { OctaPointClient } from '@octapoint/sdk';`,
      `const client = new OctaPointClient({`,
      `  baseUrl: 'http://127.0.0.1:8080',`,
      `  apiKey: '${created.apiKey}',`,
      `  apiSecret: process.env.OCTAPOINT_API_SECRET!,`,
      `});`,
      `const balance = await client.balance('0901234567');`,
    ].join('\n');
  }

  if (tab === 'ollama') {
    const cmd = isReadOnly
      ? 'npm --prefix mcp-server run demo:ollama -- --readonly'
      : 'npm --prefix mcp-server run demo:ollama';
    return [
      `$env:OCTAPOINT_BASE_URL = "http://127.0.0.1:8080"`,
      `$env:OCTAPOINT_API_KEY = "${created.apiKey}"`,
      `$env:OCTAPOINT_API_SECRET = "<DAN_API_SECRET_VAO_DAY>"`,
      cmd,
    ].join('\n');
  }

  return JSON.stringify(
    {
      mcpServers: {
        octapoint: {
          command: 'node',
          args: ['mcp-server/dist/index.js'],
          env: {
            OCTAPOINT_BASE_URL: 'http://127.0.0.1:8080',
            OCTAPOINT_API_KEY: created.apiKey,
            OCTAPOINT_API_SECRET: '<DAN_API_SECRET_VAO_DAY>',
            MCP_WRITE_TOOLS_ENABLED: isReadOnly ? 'false' : 'true',
          },
        },
      },
    },
    null,
    2,
  );
}

export default function ApiKeysPage() {
  const { role } = useAuthStore();
  const [newKeyName, setNewKeyName] = useState('');
  const [scopes, setScopes] = useState<'ISSUE,REDEEM,READ' | 'READ'>('ISSUE,REDEEM,READ');
  const [createdSecret, setCreatedSecret] = useState<CreatedApiKey | null>(null);
  const [busy, setBusy] = useState(false);
  const [copiedLabel, setCopiedLabel] = useState<string | null>(null);
  const [snippetTab, setSnippetTab] = useState<SnippetTab>('sdk');
  const guide = integrationGuide();

  const { data: keys, loading, error, setError, reload: loadKeys } = useAsyncResource<ApiKeyItem[]>(
    () => apiFetch<ApiKeyItem[]>('/api/portal/api-keys'),
    {
      initialData: [],
      immediate: false,
      fallbackError: 'Không thể tải danh sách API Key',
    },
  );

  useEffect(() => {
    if (role === 'STAFF') return;
    void loadKeys();
  }, [role, loadKeys]);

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
      <PageHeader
        title="API Key & Kết nối hệ thống"
        subtitle="Tạo khóa kết nối để máy POS, website bán hàng hoặc trợ lý AI (MCP) tự động tích/đổi điểm cho cửa hàng của bạn."
      />

      <FeedbackBanner
        tone="success"
        message={copiedLabel ? `${copiedLabel} vào bộ nhớ tạm.` : null}
        onDismiss={() => setCopiedLabel(null)}
      />

      <FeedbackBanner tone="error" message={error} onDismiss={() => setError(null)} />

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
              <div className="flex flex-wrap items-center gap-1.5">
                {(
                  [
                    ['sdk', 'Backend / POS (SDK)'],
                    ['ollama', 'Chat AI (Ollama)'],
                    ['mcp', 'AI Client (MCP JSON)'],
                  ] as const
                ).map(([tabKey, tabLabel]) => (
                  <button
                    key={tabKey}
                    type="button"
                    onClick={() => setSnippetTab(tabKey)}
                    className={`px-2.5 py-1 rounded text-xs font-medium ${
                      snippetTab === tabKey
                        ? 'bg-slate-900 text-white'
                        : 'bg-white text-slate-700 border border-amber-300'
                    }`}
                  >
                    {tabLabel}
                  </button>
                ))}
                <button
                  type="button"
                  onClick={() =>
                    void copyText(
                      buildQuickstartSnippet(snippetTab, createdSecret),
                      'Đã sao chép cấu hình mẫu',
                    )
                  }
                  className="px-2.5 py-1 rounded text-xs font-medium bg-amber-200 text-amber-950 hover:bg-amber-300"
                >
                  Sao chép
                </button>
              </div>
            </div>
            <pre className="p-3 bg-slate-900 text-slate-100 rounded text-xs max-w-full overflow-x-auto">
              <code>{buildQuickstartSnippet(snippetTab, createdSecret)}</code>
            </pre>
            {snippetTab === 'mcp' && (
              <p className="text-xs text-amber-900">
                Lưu ý: <code className="bg-amber-100 px-1 py-0.5 rounded">npm --prefix mcp-server start</code> chạy ở chế độ{' '}
                <code>stdio</code> cho ứng dụng AI (Claude Desktop, Cursor, Antigravity), không phải khung chat trực tiếp trong terminal. Để chat thử ngay trên máy, chọn tab <strong>Chat AI (Ollama)</strong>.
              </p>
            )}
          </div>
        </div>
      )}

      <div className="bg-white border border-slate-200 rounded-xl overflow-hidden shadow-sm">
        {/* Mobile card view */}
        <div className="md:hidden divide-y divide-slate-100">
          {loading ? (
            <div className="p-6 text-center text-sm text-slate-500">Đang tải...</div>
          ) : keys.length === 0 ? (
            <div className="p-4">
              <EmptyState title="Chưa có API Key nào." />
            </div>
          ) : (
            keys.map((k) => (
              <article key={k.id} className="p-4 space-y-2.5 text-xs">
                <div className="flex flex-wrap items-start justify-between gap-2">
                  <div className="min-w-0">
                    <div className="text-sm font-semibold text-slate-900 break-words">{k.name}</div>
                    <div className="text-slate-500 mt-0.5">
                      {formatDateTime(k.createdAt, '-')}
                    </div>
                  </div>
                  <StatusBadge
                    tone={k.status === 'ACTIVE' ? 'success' : 'danger'}
                    className="shrink-0 rounded px-2"
                  >
                    {k.status}
                  </StatusBadge>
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
                      <StatusBadge
                        tone={k.status === 'ACTIVE' ? 'success' : 'danger'}
                        className="rounded px-2"
                      >
                        {k.status}
                      </StatusBadge>
                    </td>
                    <td className="p-4 text-xs text-slate-500 whitespace-nowrap">
                      {formatDateTime(k.createdAt, '-')}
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
              <li>Build local từ monorepo: <code className="bg-slate-100 px-1.5 py-0.5 rounded text-xs break-all">npm --prefix sdk-ts run build; npm --prefix mcp-server run build</code></li>
              <li>Chat demo trực tiếp với Ollama local: <code className="bg-slate-100 px-1.5 py-0.5 rounded text-xs break-all">npm --prefix mcp-server run demo:ollama</code></li>
              <li>Chạy cho AI Client (<code className="bg-slate-100 px-1 py-0.5 rounded text-xs">mcpServers</code> stdio): <code className="bg-slate-100 px-1.5 py-0.5 rounded text-xs break-all">node mcp-server/dist/index.js</code></li>
              <li>Biến môi trường: <code className="bg-slate-100 px-1.5 py-0.5 rounded text-xs break-all">OCTAPOINT_API_KEY</code>, <code className="bg-slate-100 px-1.5 py-0.5 rounded text-xs break-all">OCTAPOINT_API_SECRET</code>, <code className="bg-slate-100 px-1.5 py-0.5 rounded text-xs break-all">OCTAPOINT_BASE_URL</code></li>
              <li>Bật công cụ ghi (FR-32): <code className="bg-slate-100 px-1.5 py-0.5 rounded text-xs break-all">MCP_WRITE_TOOLS_ENABLED=true</code></li>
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
