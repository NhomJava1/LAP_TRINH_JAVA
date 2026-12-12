'use client';

import Link from 'next/link';
import { useEffect, useState } from 'react';
import {
  ArrowRight,
  Bot,
  Clock,
  FileLock2,
  Link2,
  Lock,
  ShieldAlert,
  Sparkles,
  Wallet,
  WifiOff,
} from 'lucide-react';
import { FeedbackBanner } from '@/components/FeedbackBanner';
import { apiFetch } from '@/lib/api';
import { useAuthStore } from '@/store/autoStore';

import { normalizeModuleRow, presentModuleForMerchant } from '@/features/governance/contracts.mjs';

function ModuleIcon({ code }: { code: string }) {
  switch (code) {
    case 'CORE_LEDGER':
      return <Wallet size={18} aria-hidden="true" />;
    case 'EXPIRY_LOTS':
      return <Clock size={18} aria-hidden="true" />;
    case 'CAMPAIGNS':
      return <Sparkles size={18} aria-hidden="true" />;
    case 'FRAUD_HOLD':
      return <ShieldAlert size={18} aria-hidden="true" />;
    case 'OFFLINE_POS':
      return <WifiOff size={18} aria-hidden="true" />;
    case 'AUDIT_WALRUS_SEAL':
      return <FileLock2 size={18} aria-hidden="true" />;
    case 'ONCHAIN_SETTLEMENT':
      return <Link2 size={18} aria-hidden="true" />;
    case 'ONCHAIN_POLICY':
      return <Lock size={18} aria-hidden="true" />;
    case 'AI_MCP':
      return <Bot size={18} aria-hidden="true" />;
    default:
      return <Sparkles size={18} aria-hidden="true" />;
  }
}

interface TenantRule {
  id: string;
  tenantId: string;
  earnVndPerPoint: number;
  redeemValueVndPerPoint: number;
  pointExpiryDays: number;
  silverThresholdPoints: number;
  goldThresholdPoints: number;
  silverMultiplier: number;
  goldMultiplier: number;
  highSingleIssueThreshold: number;
  highFrequencyLimitPerMin: number;
  autoHoldEnabled: boolean;
  ruleVersion: number;
  updatedAt: string | null;
}

interface RuleVersionItem {
  id: string;
  ruleVersion: number;
  earnVndPerPoint: number;
  redeemValueVndPerPoint: number;
  pointExpiryDays: number;
  autoHoldEnabled: boolean;
  changedBy: string;
  createdAt: string | null;
}

export default function RuleConfigPage() {
  const { role } = useAuthStore();
  const [earnRate, setEarnRate] = useState<number>(1000);
  const [redeemRate, setRedeemRate] = useState<number>(10);
  const [pointExpiryDays, setPointExpiryDays] = useState<number>(365);
  const [silverThresholdPoints, setSilverThresholdPoints] = useState<number>(500);
  const [goldThresholdPoints, setGoldThresholdPoints] = useState<number>(2000);
  const [silverMultiplier, setSilverMultiplier] = useState<number>(1.2);
  const [goldMultiplier, setGoldMultiplier] = useState<number>(1.5);
  const [highSingleIssueThreshold, setHighSingleIssueThreshold] = useState<number>(500);
  const [highFrequencyLimitPerMin, setHighFrequencyLimitPerMin] = useState<number>(10);
  const [autoHoldEnabled, setAutoHoldEnabled] = useState<boolean>(false);
  const [ruleVersion, setRuleVersion] = useState<number>(1);
  const [versions, setVersions] = useState<RuleVersionItem[]>([]);
  const [modules, setModules] = useState<ReturnType<typeof normalizeModuleRow>[]>([]);
  const [moduleFilter, setModuleFilter] = useState<'ALL' | 'DEPLOYED' | 'OPTIONAL'>('ALL');
  const [requestingCode, setRequestingCode] = useState<string | null>(null);
  const [testAmount, setTestAmount] = useState<number>(100000);
  const [loading, setLoading] = useState(true);
  const [saving, setSaving] = useState(false);
  const [savedMsg, setSavedMsg] = useState<string | null>(null);
  const [error, setError] = useState<string | null>(null);

  const rulePresets = [
    {
      name: 'Quán cà phê / F&B',
      desc: '10.000đ = 1 điểm · 1 điểm = 500đ · Hạn 180 ngày',
      values: {
        earnRate: 10000,
        redeemRate: 500,
        pointExpiryDays: 180,
        silverThresholdPoints: 200,
        goldThresholdPoints: 800,
        silverMultiplier: 1.2,
        goldMultiplier: 1.5,
      },
    },
    {
      name: 'Cửa hàng bán lẻ',
      desc: '1.000đ = 1 điểm · 1 điểm = 10đ · Hạn 365 ngày',
      values: {
        earnRate: 1000,
        redeemRate: 10,
        pointExpiryDays: 365,
        silverThresholdPoints: 500,
        goldThresholdPoints: 2000,
        silverMultiplier: 1.2,
        goldMultiplier: 1.5,
      },
    },
    {
      name: 'Bán hàng giá trị cao',
      desc: '50.000đ = 1 điểm · 1 điểm = 1.000đ · Hạn 365 ngày',
      values: {
        earnRate: 50000,
        redeemRate: 1000,
        pointExpiryDays: 365,
        silverThresholdPoints: 100,
        goldThresholdPoints: 500,
        silverMultiplier: 1.25,
        goldMultiplier: 1.5,
      },
    },
  ];

  const applyPreset = (preset: (typeof rulePresets)[number]) => {
    setEarnRate(preset.values.earnRate);
    setRedeemRate(preset.values.redeemRate);
    setPointExpiryDays(preset.values.pointExpiryDays);
    setSilverThresholdPoints(preset.values.silverThresholdPoints);
    setGoldThresholdPoints(preset.values.goldThresholdPoints);
    setSilverMultiplier(preset.values.silverMultiplier);
    setGoldMultiplier(preset.values.goldMultiplier);
    setSavedMsg(`Đã điền nhanh mẫu "${preset.name}". Hãy kiểm tra ví dụ tính điểm bên dưới rồi bấm Lưu cấu hình.`);
    setError(null);
  };

  useEffect(() => {
    let active = true;
    Promise.all([
      apiFetch<TenantRule>('/api/portal/rules'),
      apiFetch<RuleVersionItem[]>('/api/portal/rules/versions').catch(() => [] as RuleVersionItem[]),
      apiFetch<Record<string, unknown>[]>('/api/portal/modules').catch(() => [] as Record<string, unknown>[]),
    ])
      .then(([rule, vers, mods]) => {
        if (!active) return;
        setEarnRate(rule.earnVndPerPoint);
        setRedeemRate(rule.redeemValueVndPerPoint);
        setPointExpiryDays(rule.pointExpiryDays ?? 365);
        setSilverThresholdPoints(rule.silverThresholdPoints ?? 500);
        setGoldThresholdPoints(rule.goldThresholdPoints ?? 2000);
        setSilverMultiplier(Number(rule.silverMultiplier ?? 1.2));
        setGoldMultiplier(Number(rule.goldMultiplier ?? 1.5));
        setHighSingleIssueThreshold(rule.highSingleIssueThreshold ?? 500);
        setHighFrequencyLimitPerMin(rule.highFrequencyLimitPerMin ?? 10);
        setAutoHoldEnabled(Boolean(rule.autoHoldEnabled));
        setRuleVersion(rule.ruleVersion ?? 1);
        setVersions(vers);
        setModules(mods.map(normalizeModuleRow));
      })
      .catch((err) => {
        if (active) setError(err instanceof Error ? err.message : 'Không thể tải cấu hình rule');
      })
      .finally(() => {
        if (active) setLoading(false);
      });
    return () => {
      active = false;
    };
  }, []);

  const basePoints = earnRate > 0 && testAmount > 0 ? Math.floor(testAmount / earnRate) : 0;

  const handleSave = async (e: React.FormEvent) => {
    e.preventDefault();
    setSaving(true);
    setError(null);
    setSavedMsg(null);
    try {
      const updated = await apiFetch<TenantRule>('/api/portal/rules', {
        method: 'PUT',
        body: JSON.stringify({
          earnVndPerPoint: earnRate,
          redeemValueVndPerPoint: redeemRate,
          pointExpiryDays,
          silverThresholdPoints,
          goldThresholdPoints,
          silverMultiplier,
          goldMultiplier,
          highSingleIssueThreshold,
          highFrequencyLimitPerMin,
          autoHoldEnabled,
        }),
      });
      setEarnRate(updated.earnVndPerPoint);
      setRedeemRate(updated.redeemValueVndPerPoint);
      setPointExpiryDays(updated.pointExpiryDays ?? 365);
      setSilverThresholdPoints(updated.silverThresholdPoints ?? 500);
      setGoldThresholdPoints(updated.goldThresholdPoints ?? 2000);
      setSilverMultiplier(Number(updated.silverMultiplier ?? 1.2));
      setGoldMultiplier(Number(updated.goldMultiplier ?? 1.5));
      setHighSingleIssueThreshold(updated.highSingleIssueThreshold ?? 500);
      setHighFrequencyLimitPerMin(updated.highFrequencyLimitPerMin ?? 10);
      setAutoHoldEnabled(Boolean(updated.autoHoldEnabled));
      setRuleVersion(updated.ruleVersion ?? ruleVersion + 1);
      const vers = await apiFetch<RuleVersionItem[]>('/api/portal/rules/versions').catch(() => versions);
      setVersions(vers);
      setSavedMsg(`Đã lưu cấu hình rule v${updated.ruleVersion ?? ruleVersion + 1} (FR-18 & Anti-Fraud) vào PostgreSQL!`);
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Lưu rule thất bại');
    } finally {
      setSaving(false);
    }
  };

  if (loading) return <div className="text-slate-500">Đang tải cấu hình rule...</div>;

  const readOnly = role === 'STAFF';

  return (
    <div className="max-w-3xl mx-auto space-y-6">
      <div>
        <h1 className="text-2xl font-bold text-slate-900">Cấu hình quy tắc tích điểm &amp; hạng thành viên</h1>
        <p className="text-sm text-slate-500 mt-1">
          Chọn nhanh mẫu có sẵn theo mô hình cửa hàng hoặc tự điều chỉnh tỷ lệ tích điểm, hạn sử dụng và ưu đãi hạng Bạc / Vàng.
        </p>
      </div>

      {!readOnly && (
        <section className="rounded-xl border border-slate-200 bg-slate-50/80 p-4 space-y-3">
          <div className="text-xs font-semibold uppercase tracking-wide text-slate-500">
            Chọn nhanh mẫu cấu hình gợi ý
          </div>
          <div className="grid grid-cols-1 sm:grid-cols-3 gap-2.5">
            {rulePresets.map((preset) => (
              <button
                key={preset.name}
                type="button"
                onClick={() => applyPreset(preset)}
                className="text-left rounded-lg border border-slate-200 bg-white p-3 hover:border-teal-500 hover:bg-teal-50/40 transition-colors"
              >
                <div className="text-sm font-semibold text-slate-900">{preset.name}</div>
                <div className="text-xs text-slate-500 mt-0.5">{preset.desc}</div>
              </button>
            ))}
          </div>
        </section>
      )}

      <FeedbackBanner tone="success" message={savedMsg} onDismiss={() => setSavedMsg(null)} />
      <FeedbackBanner tone="error" message={error} onDismiss={() => setError(null)} />

      <form onSubmit={handleSave} className="space-y-6 bg-white p-6 rounded-xl border border-slate-200 shadow-sm">
        <div className="border-b border-slate-200 pb-6 space-y-4">
          <h2 className="text-lg font-semibold text-slate-800">1. Quy tắc Tích điểm (Earn) &amp; Hạn điểm</h2>
          <div className="grid grid-cols-1 sm:grid-cols-2 gap-4 items-end">
            <div>
              <label className="block text-sm font-medium text-slate-700 mb-1">
                Số tiền chi tiêu (VND) để nhận 1 điểm
              </label>
              <input
                type="number"
                min={1}
                disabled={readOnly}
                value={earnRate}
                onChange={(e) => setEarnRate(Math.max(1, Number(e.target.value)))}
                className="w-full px-3 py-2 border border-slate-300 rounded-lg"
                required
              />
            </div>
            <div>
              <label className="block text-sm font-medium text-slate-700 mb-1">
                Hạn sử dụng điểm (ngày)
              </label>
              <input
                type="number"
                min={1}
                disabled={readOnly}
                value={pointExpiryDays}
                onChange={(e) => setPointExpiryDays(Math.max(1, Number(e.target.value)))}
                className="w-full px-3 py-2 border border-slate-300 rounded-lg"
                required
              />
            </div>
          </div>

          <div className="p-4 bg-blue-50 rounded-lg border border-blue-100 text-sm">
            <div className="font-medium text-blue-900 mb-2">Thử nghiệm tính điểm theo hạng:</div>
            <div className="flex flex-wrap items-center gap-3">
              <input
                type="number"
                min={0}
                value={testAmount}
                onChange={(e) => setTestAmount(Math.max(0, Number(e.target.value)))}
                className="w-full sm:w-36 min-w-0 px-3 py-1.5 border border-blue-300 rounded bg-white"
              />
              <span>VND →</span>
              <span className="text-slate-700">Bronze: <strong>{basePoints} điểm</strong></span>
              <span className="text-slate-700">
                • Silver ({silverMultiplier}x): <strong>{Math.max(1, Math.floor(basePoints * silverMultiplier))} điểm</strong>
              </span>
              <span className="text-amber-700">
                • Gold ({goldMultiplier}x): <strong>{Math.max(1, Math.floor(basePoints * goldMultiplier))} điểm</strong>
              </span>
            </div>
          </div>
        </div>

        <div className="border-b border-slate-200 pb-6 space-y-4">
          <h2 className="text-lg font-semibold text-slate-800">2. Hạng thành viên (Silver / Gold Multipliers)</h2>
          <div className="grid grid-cols-1 sm:grid-cols-2 gap-4">
            <div>
              <label className="block text-sm font-medium text-slate-700 mb-1">
                Ngưỡng Silver (tổng điểm tích lũy)
              </label>
              <input
                type="number"
                min={1}
                disabled={readOnly}
                value={silverThresholdPoints}
                onChange={(e) => setSilverThresholdPoints(Math.max(1, Number(e.target.value)))}
                className="w-full px-3 py-2 border border-slate-300 rounded-lg"
                required
              />
            </div>
            <div>
              <label className="block text-sm font-medium text-slate-700 mb-1">
                Hệ số nhân Silver (Multiplier)
              </label>
              <input
                type="number"
                step="0.05"
                min={1}
                disabled={readOnly}
                value={silverMultiplier}
                onChange={(e) => setSilverMultiplier(Math.max(1, Number(e.target.value)))}
                className="w-full px-3 py-2 border border-slate-300 rounded-lg"
                required
              />
            </div>
            <div>
              <label className="block text-sm font-medium text-slate-700 mb-1">
                Ngưỡng Gold (tổng điểm tích lũy)
              </label>
              <input
                type="number"
                min={1}
                disabled={readOnly}
                value={goldThresholdPoints}
                onChange={(e) => setGoldThresholdPoints(Math.max(1, Number(e.target.value)))}
                className="w-full px-3 py-2 border border-slate-300 rounded-lg"
                required
              />
            </div>
            <div>
              <label className="block text-sm font-medium text-slate-700 mb-1">
                Hệ số nhân Gold (Multiplier)
              </label>
              <input
                type="number"
                step="0.05"
                min={1}
                disabled={readOnly}
                value={goldMultiplier}
                onChange={(e) => setGoldMultiplier(Math.max(1, Number(e.target.value)))}
                className="w-full px-3 py-2 border border-slate-300 rounded-lg"
                required
              />
            </div>
          </div>
        </div>

        <div className="space-y-4">
          <h2 className="text-lg font-semibold text-slate-800">3. Giá trị Quy đổi (Redeem)</h2>
          <div className="grid grid-cols-1 sm:grid-cols-2 gap-4 items-end">
            <div>
              <label className="block text-sm font-medium text-slate-700 mb-1">
                Số điểm sử dụng
              </label>
              <input
                type="text"
                value="1 Điểm"
                disabled
                className="w-full px-3 py-2 border border-slate-200 bg-slate-50 rounded-lg text-slate-500"
              />
            </div>
            <div>
              <label className="block text-sm font-medium text-slate-700 mb-1">
                Giá trị quy đổi tương ứng (VND)
              </label>
              <input
                type="number"
                min={1}
                disabled={readOnly}
                value={redeemRate}
                onChange={(e) => setRedeemRate(Math.max(1, Number(e.target.value)))}
                className="w-full px-3 py-2 border border-slate-300 rounded-lg"
                required
              />
            </div>
          </div>
        </div>

        <div className="border-t border-slate-200 pt-6 space-y-4">
          <div className="flex flex-wrap items-center justify-between gap-2">
            <h2 className="text-lg font-semibold text-slate-800">4. Ngưỡng Chống Gian lận &amp; Hold trước Commit</h2>
            <span className="text-xs font-mono text-slate-500">Rule Version: v{ruleVersion}</span>
          </div>
          <div className="grid grid-cols-1 sm:grid-cols-3 gap-4 items-end">
            <div>
              <label className="block text-sm font-medium text-slate-700 mb-1">
                Ngưỡng phát hành đơn lẻ (điểm)
              </label>
              <input
                type="number"
                min={1}
                disabled={readOnly}
                value={highSingleIssueThreshold}
                onChange={(e) => setHighSingleIssueThreshold(Math.max(1, Number(e.target.value)))}
                className="w-full px-3 py-2 border border-slate-300 rounded-lg"
                required
              />
            </div>
            <div>
              <label className="block text-sm font-medium text-slate-700 mb-1">
                Tần suất tối đa / phút
              </label>
              <input
                type="number"
                min={1}
                disabled={readOnly}
                value={highFrequencyLimitPerMin}
                onChange={(e) => setHighFrequencyLimitPerMin(Math.max(1, Number(e.target.value)))}
                className="w-full px-3 py-2 border border-slate-300 rounded-lg"
                required
              />
            </div>
            <label className="flex items-center gap-2 py-2 text-sm text-slate-800">
              <input
                type="checkbox"
                disabled={readOnly}
                checked={autoHoldEnabled}
                onChange={(e) => setAutoHoldEnabled(e.target.checked)}
              />
              Bật Auto-Hold khi vượt ngưỡng
            </label>
          </div>
        </div>

        {!readOnly && (
          <div className="flex justify-end pt-2">
            <button
              type="submit"
              disabled={saving}
              className="bg-blue-600 text-white px-6 py-2.5 rounded-lg font-medium hover:bg-blue-700 disabled:opacity-60 transition"
            >
              {saving ? 'Đang lưu...' : 'Lưu cấu hình Rule'}
            </button>
          </div>
        )}
      </form>

      <section className="bg-white p-6 rounded-xl border border-slate-200 shadow-sm space-y-3">
        <h2 className="text-lg font-semibold text-slate-800">Lịch sử Phiên bản Rule ({versions.length})</h2>
        {versions.length === 0 ? (
          <p className="text-sm text-slate-500">Chưa có bản ghi lịch sử chỉnh sửa rule.</p>
        ) : (
          <>
            {/* Mobile card view */}
            <div className="md:hidden space-y-2.5 text-xs">
              {versions.map((v) => (
                <article key={v.id} className="border border-slate-200 rounded-lg p-3 space-y-1.5">
                  <div className="flex items-center justify-between gap-2">
                    <span className="font-mono font-semibold text-slate-900">v{v.ruleVersion}</span>
                    <span className="text-slate-500">{v.autoHoldEnabled ? 'Auto-Hold: Bật' : 'Auto-Hold: Tắt'}</span>
                  </div>
                  <div className="grid grid-cols-2 gap-2 text-slate-700">
                    <div>
                      <span className="text-slate-500">Earn / Redeem: </span>
                      <strong>{v.earnVndPerPoint} / {v.redeemValueVndPerPoint}</strong>
                    </div>
                    <div>
                      <span className="text-slate-500">Expiry: </span>
                      <strong>{v.pointExpiryDays}d</strong>
                    </div>
                  </div>
                  <div className="text-slate-500 break-all">Người sửa: {v.changedBy}</div>
                </article>
              ))}
            </div>

            {/* Desktop & Tablet table view */}
            <div className="hidden md:block portal-table-scroll text-xs">
              <table className="w-full min-w-[540px] text-left border-collapse">
                <thead>
                  <tr className="border-b border-slate-200 text-slate-500 uppercase">
                    <th className="py-2 px-3">Ver</th>
                    <th className="py-2 px-3">Earn / Redeem (VND)</th>
                    <th className="py-2 px-3">Expiry</th>
                    <th className="py-2 px-3">Auto-Hold</th>
                    <th className="py-2 px-3">Người sửa</th>
                  </tr>
                </thead>
                <tbody className="divide-y divide-slate-100">
                  {versions.map((v) => (
                    <tr key={v.id}>
                      <td className="py-2 px-3 font-mono font-semibold">v{v.ruleVersion}</td>
                      <td className="py-2 px-3">{v.earnVndPerPoint} / {v.redeemValueVndPerPoint}</td>
                      <td className="py-2 px-3">{v.pointExpiryDays}d</td>
                      <td className="py-2 px-3">{v.autoHoldEnabled ? 'Bật' : 'Tắt'}</td>
                      <td className="py-2 px-3 break-all">{v.changedBy}</td>
                    </tr>
                  ))}
                </tbody>
              </table>
            </div>
          </>
        )}
      </section>

      <section className="bg-white p-5 sm:p-6 rounded-xl border border-slate-200 shadow-sm space-y-4">
        <div className="space-y-1">
          <h2 className="text-lg font-semibold text-slate-900">Tính năng mở rộng của cửa hàng ({modules.length})</h2>
          <p className="text-sm text-slate-600">
            Bật thêm các công cụ hỗ trợ bán hàng, chống gian lận hoặc trợ lý AI khi cần. Các tính năng cơ bản đã được bật sẵn.
          </p>
        </div>

        <div className="flex flex-wrap gap-2" role="tablist" aria-label="Lọc tính năng cửa hàng">
          {[
            { id: 'ALL' as const, label: `Tất cả (${modules.length})` },
            {
              id: 'DEPLOYED' as const,
              label: `Đang bật (${modules.filter((m) => m.status === 'DEPLOYED').length})`,
            },
            {
              id: 'OPTIONAL' as const,
              label: `Có thể bật thêm (${modules.filter((m) => m.status !== 'DEPLOYED').length})`,
            },
          ].map((tab) => {
            const active = moduleFilter === tab.id;
            return (
              <button
                key={tab.id}
                type="button"
                role="tab"
                aria-selected={active}
                onClick={() => setModuleFilter(tab.id)}
                className={`rounded-full px-3.5 py-1.5 text-xs font-semibold transition ${
                  active
                    ? 'bg-teal-700 text-white'
                    : 'bg-slate-100 text-slate-700 hover:bg-slate-200'
                }`}
              >
                {tab.label}
              </button>
            );
          })}
        </div>

        <div className="grid grid-cols-1 md:grid-cols-2 gap-4">
          {modules
            .filter((m) => {
              if (moduleFilter === 'DEPLOYED') return m.status === 'DEPLOYED';
              if (moduleFilter === 'OPTIONAL') return m.status !== 'DEPLOYED';
              return true;
            })
            .map((m) => {
              const view = presentModuleForMerchant(m);
              const badgeClasses =
                view.statusTone === 'success'
                  ? 'bg-emerald-100 text-emerald-800'
                  : view.statusTone === 'pending'
                    ? 'bg-amber-100 text-amber-900'
                    : view.statusTone === 'warning'
                      ? 'bg-orange-100 text-orange-900'
                      : 'bg-slate-100 text-slate-700';

              return (
                <article
                  key={m.moduleCode}
                  className="min-w-0 rounded-xl border border-slate-200 bg-white p-4 flex flex-col justify-between gap-3"
                >
                  <div className="space-y-2.5">
                    <div className="flex items-start justify-between gap-2.5">
                      <div className="flex items-start gap-2.5 min-w-0">
                        <span
                          className={`mt-0.5 inline-flex h-9 w-9 shrink-0 items-center justify-center rounded-lg ${
                            m.status === 'DEPLOYED'
                              ? 'bg-teal-50 text-teal-700'
                              : 'bg-slate-100 text-slate-600'
                          }`}
                        >
                          <ModuleIcon code={m.moduleCode} />
                        </span>
                        <div className="min-w-0">
                          <h3 className="text-sm sm:text-base font-semibold text-slate-900 break-words">
                            {view.title}
                          </h3>
                          <p className="text-xs text-slate-500">{view.groupLabel}</p>
                        </div>
                      </div>
                      <span className={`shrink-0 whitespace-nowrap rounded-full px-2.5 py-0.5 text-xs font-semibold ${badgeClasses}`}>
                        {view.statusLabel}
                      </span>
                    </div>

                    <p className="text-sm text-slate-700 leading-relaxed break-words">{view.summary}</p>
                    <div className="rounded-lg bg-slate-50 px-3 py-2 text-xs text-slate-600 break-words">
                      <strong className="text-slate-700">Phù hợp khi:</strong> {view.whenToUse}
                    </div>
                  </div>

                  <div className="flex flex-wrap items-center justify-between gap-2 pt-2 border-t border-slate-100">
                    {m.status === 'DEPLOYED' && view.href && view.href !== '/merchant/rule-config' ? (
                      <Link
                        href={view.href}
                        className="inline-flex items-center gap-1 text-xs font-semibold text-teal-700 hover:text-teal-800 hover:underline"
                      >
                        <span>{view.actionLabel ?? 'Mở tính năng'}</span>
                        <ArrowRight size={14} aria-hidden="true" />
                      </Link>
                    ) : m.status === 'REQUESTED' ? (
                      <span className="text-xs font-medium text-amber-800">
                        Đã gửi yêu cầu · Chờ quản trị viên duyệt
                      </span>
                    ) : m.status === 'DEPLOYED' ? (
                      <span className="text-xs font-medium text-emerald-700">Đang áp dụng tại trang này</span>
                    ) : (
                      <span className="text-xs text-slate-400">Chưa kích hoạt</span>
                    )}

                    {!readOnly && view.canRequest && (
                      <button
                        type="button"
                        disabled={requestingCode === m.moduleCode}
                        onClick={async () => {
                          setError(null);
                          setSavedMsg(null);
                          setRequestingCode(m.moduleCode);
                          try {
                            await apiFetch(`/api/portal/modules/${encodeURIComponent(m.moduleCode)}/request`, {
                              method: 'POST',
                            });
                            const fresh = await apiFetch<Record<string, unknown>[]>('/api/portal/modules');
                            setModules(fresh.map(normalizeModuleRow));
                            setSavedMsg(`Đã gửi yêu cầu bật tính năng "${view.title}" tới quản trị viên.`);
                          } catch (err) {
                            setError(err instanceof Error ? err.message : 'Gửi yêu cầu bật tính năng thất bại.');
                          } finally {
                            setRequestingCode(null);
                          }
                        }}
                        className="min-h-[38px] px-3.5 py-1.5 rounded-lg bg-teal-700 text-white text-xs font-semibold hover:bg-teal-800 disabled:opacity-60"
                      >
                        {requestingCode === m.moduleCode ? 'Đang gửi...' : view.requestButtonLabel}
                      </button>
                    )}
                  </div>
                </article>
              );
            })}
        </div>
      </section>
    </div>
  );
}
