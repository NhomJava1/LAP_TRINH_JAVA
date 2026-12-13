'use client';

import { useState } from 'react';
import { Camera } from 'lucide-react';
import { EmptyState } from '@/components/EmptyState';
import { FeedbackBanner } from '@/components/FeedbackBanner';
import { PageHeader } from '@/components/PageHeader';
import { QrCodeSvg } from '@/components/QrCodeSvg';
import { QrScannerModal } from '@/components/QrScannerModal';
import { StatusBadge } from '@/components/StatusBadge';
import { useAsyncResource } from '@/hooks/useAsyncResource';
import { apiFetch } from '@/lib/api';
import { formatPoints } from '@/lib/formatters';
import { useAuthStore } from '@/store/autoStore';
import { buildBrandingPayload, buildRewardPayload, normalizeVoucherCode, validateBrandColor, validateStoreSlug } from '@/features/rewards/contracts.mjs';

type Branding = { name?: string; slug: string; brandColor: string | null; logoUrl: string | null };
type Reward = { id: string; title: string; description: string | null; pointsCost: number; imageUrl: string | null; stockTotal: number | null; stockRemaining: number | null; voucherExpiryDays: number; active: boolean };
type RewardDraft = { title: string; description: string; pointsCost: string; imageUrl: string; stockTotal: string; voucherExpiryDays: string };
const emptyReward = (): RewardDraft => ({ title: '', description: '', pointsCost: '100', imageUrl: '', stockTotal: '', voucherExpiryDays: '30' });
const field = 'w-full min-w-0 rounded-lg border border-slate-300 bg-white px-3 py-2 text-sm text-slate-900 focus:border-teal-700 focus:outline-none focus:ring-2 focus:ring-teal-700/20';

export default function MerchantRewardsPage() {
  const role = useAuthStore((state) => state.role);
  const [branding, setBranding] = useState<Branding>({ slug: '', brandColor: '#0f766e', logoUrl: '' });
  const [draft, setDraft] = useState<RewardDraft>(emptyReward);
  const [editing, setEditing] = useState<string | null>(null);
  const [code, setCode] = useState('');
  const [busy, setBusy] = useState(false);
  const [message, setMessage] = useState<string | null>(null);
  const [modal, setModal] = useState(false);
  const [voucherScannerOpen, setVoucherScannerOpen] = useState(false);
  const readOnly = role !== 'MERCHANT';

  const {
    data: rewardsState,
    setData: setRewardsState,
    loading,
    error,
    setError,
    reload: load,
  } = useAsyncResource<{ rewards: Reward[]; loadError: string | null }>(
    async () => {
      const results = await Promise.allSettled([
        apiFetch<Branding>('/api/portal/branding'),
        apiFetch<Reward[]>('/api/portal/rewards'),
      ]);
      let loadError: string | null = null;
      if (results[0].status === 'fulfilled') setBranding({ ...results[0].value, logoUrl: results[0].value.logoUrl ?? '' });
      else loadError = results[0].reason instanceof Error ? results[0].reason.message : 'Không tải được thương hiệu.';
      if (results[1].status === 'fulfilled') {
        return { rewards: results[1].value, loadError };
      }
      loadError = results[1].reason instanceof Error ? results[1].reason.message : 'Không tải được danh mục quà.';
      return { rewards: [], loadError };
    },
    {
      initialData: { rewards: [], loadError: null },
      fallbackError: 'Không tải được dữ liệu.',
    },
  );
  const rewards = rewardsState.rewards;
  const activeError = error ?? rewardsState.loadError;

  const saveBranding = async (event: React.FormEvent<HTMLFormElement>) => {
    event.preventDefault(); setBusy(true); setError(null); setMessage(null);
    const slug = validateStoreSlug(branding.slug);
    const color = validateBrandColor(branding.brandColor ?? '');
    if (!slug.ok || !color.ok) { setError(slug.error ?? color.error); setBusy(false); return; }
    try {
      const updated = await apiFetch<Branding>('/api/portal/branding', { method: 'PUT', body: JSON.stringify(buildBrandingPayload({ slug: slug.value, brandColor: color.value, logoUrl: branding.logoUrl?.trim() ?? '' })) });
      setBranding({ ...updated, logoUrl: updated.logoUrl ?? '' }); setMessage('Đã lưu nhận diện cửa hàng.');
    } catch (err) { setError(err instanceof Error ? err.message : 'Không thể lưu nhận diện.'); }
    finally { setBusy(false); }
  };

  const redeemVoucher = async (event: React.FormEvent<HTMLFormElement>) => {
    event.preventDefault(); setError(null); setMessage(null);
    const normalized = normalizeVoucherCode(code);
    if (!normalized.ok) { setError(normalized.error); return; }
    setBusy(true);
    try {
      const result = await apiFetch<{ code: string; status: string; rewardTitle?: string }>('/api/portal/vouchers/redeem', { method: 'POST', body: JSON.stringify({ code: normalized.value }) });
      setCode(''); setMessage(`Đổi thành công mã ${result.code}${result.rewardTitle ? ` · ${result.rewardTitle}` : ''}. Trạng thái: ${result.status}.`);
    } catch (err) { setError(err instanceof Error ? err.message : 'Không thể đổi voucher.'); }
    finally { setBusy(false); }
  };

  const editReward = (reward: Reward) => {
    setEditing(reward.id);
    setDraft({ title: reward.title, description: reward.description ?? '', pointsCost: String(reward.pointsCost), imageUrl: reward.imageUrl ?? '', stockTotal: reward.stockTotal === null ? '' : String(reward.stockTotal), voucherExpiryDays: String(reward.voucherExpiryDays) });
  };

  const saveReward = async (event: React.FormEvent<HTMLFormElement>) => {
    event.preventDefault(); setError(null); setMessage(null);
    if (!draft.title.trim() || !Number.isSafeInteger(Number(draft.pointsCost)) || Number(draft.pointsCost) < 1 || (draft.stockTotal !== '' && (!Number.isSafeInteger(Number(draft.stockTotal)) || Number(draft.stockTotal) < 0))) {
      setError('Nhập tên quà, điểm nguyên dương và số lượng hợp lệ.'); return;
    }
    setBusy(true);
    try {
      const payload = buildRewardPayload({ title: draft.title.trim(), description: draft.description.trim(), pointsCost: draft.pointsCost, imageUrl: draft.imageUrl.trim(), ...(draft.stockTotal === '' ? {} : { stockTotal: draft.stockTotal }), voucherExpiryDays: draft.voucherExpiryDays });
      await apiFetch<Reward>(editing ? `/api/portal/rewards/${encodeURIComponent(editing)}` : '/api/portal/rewards', { method: editing ? 'PUT' : 'POST', body: JSON.stringify(payload) });
      setDraft(emptyReward()); setEditing(null); setMessage(editing ? 'Đã cập nhật quà.' : 'Đã tạo quà.'); await load();
    } catch (err) { setError(err instanceof Error ? err.message : 'Không thể lưu quà.'); }
    finally { setBusy(false); }
  };

  const updateReward = async (reward: Reward, patch: Partial<Reward>) => {
    setBusy(true); setError(null); setMessage(null);
    try {
      await apiFetch<Reward>(`/api/portal/rewards/${encodeURIComponent(reward.id)}`, { method: 'PUT', body: JSON.stringify(patch) });
      setMessage('Đã cập nhật quà.'); await load();
    } catch (err) { setError(err instanceof Error ? err.message : 'Không thể cập nhật quà.'); }
    finally { setBusy(false); }
  };

  const storeUrl = typeof window === 'undefined' || !branding.slug ? '' : `${window.location.origin}/c/${encodeURIComponent(branding.slug)}`;

  return <div className="mx-auto max-w-6xl min-w-0 space-y-7">
    <PageHeader
      eyebrow={<p className="text-sm font-semibold text-teal-800">Cổng cửa hàng / Loyalty</p>}
      title="Kho quà & QR Quầy"
      subtitle="Quản lý thương hiệu, quà đổi điểm và voucher tại quầy."
      className="border-b border-slate-200 pb-5"
      titleClassName="mt-1 text-2xl font-bold text-slate-950 sm:text-3xl"
      subtitleClassName="mt-2 text-sm text-slate-600"
    />
    <FeedbackBanner tone="success" message={message} onDismiss={() => setMessage(null)} />
    <FeedbackBanner tone="error" message={activeError} onDismiss={() => { setError(null); setRewardsState((prev) => ({ ...prev, loadError: null })); }} />
    {loading && rewards.length === 0 ? <p className="text-sm text-slate-500">Đang tải dữ liệu…</p> : <>
      <section className="grid min-w-0 gap-5 xl:grid-cols-[minmax(0,1fr)_minmax(17rem,0.7fr)]">
        <form onSubmit={saveBranding} className="min-w-0 space-y-4 rounded-xl border border-slate-200 bg-white p-4 shadow-sm sm:p-6">
          <div><h2 className="text-lg font-semibold text-slate-950">Nhận diện cửa hàng</h2><p className="mt-1 text-sm text-slate-600">Tùy chỉnh trang loyalty công khai.</p></div>
          <label className="block min-w-0 text-sm font-medium text-slate-700">Slug cửa hàng<input className={`${field} mt-1.5`} required maxLength={50} value={branding.slug} onChange={(e) => setBranding({ ...branding, slug: e.target.value })} placeholder="ten-cua-hang" /></label>
          <div className="grid min-w-0 gap-3 sm:grid-cols-2"><label className="block min-w-0 text-sm font-medium text-slate-700">Màu thương hiệu<input className={`${field} mt-1.5`} value={branding.brandColor ?? ''} onChange={(e) => setBranding({ ...branding, brandColor: e.target.value })} placeholder="#0f766e" /></label><label className="block min-w-0 text-sm font-medium text-slate-700">Logo URL<input className={`${field} mt-1.5`} type="url" maxLength={500} value={branding.logoUrl ?? ''} onChange={(e) => setBranding({ ...branding, logoUrl: e.target.value })} placeholder="https://…" /></label></div>
          <button disabled={busy || readOnly} className="rounded-lg bg-teal-700 px-4 py-2.5 text-sm font-semibold text-white hover:bg-teal-800 disabled:opacity-50">{busy ? 'Đang lưu…' : 'Lưu nhận diện'}</button>
          {storeUrl && <div className="flex min-w-0 flex-wrap gap-2 border-t border-slate-100 pt-4"><a className="break-all text-sm font-medium text-teal-800 underline" href={storeUrl} target="_blank" rel="noreferrer">Mở trang công khai: {storeUrl}</a><button type="button" onClick={() => { void navigator.clipboard.writeText(storeUrl).then(() => setMessage('Đã sao chép liên kết cửa hàng.')).catch(() => setError('Không thể sao chép liên kết.')); }} className="rounded-lg border border-slate-300 px-3 py-1.5 text-sm font-semibold text-slate-700">Sao chép link</button></div>}
        </form>
        <aside className="min-w-0 space-y-4 rounded-xl border border-teal-200 bg-gradient-to-br from-teal-50 to-white p-4 sm:p-6"><div><h2 className="text-lg font-semibold text-slate-950">QR tại quầy</h2><p className="mt-1 text-sm text-slate-600">Khách quét để mở trang loyalty cửa hàng.</p></div><button type="button" disabled={!storeUrl} onClick={() => setModal(true)} className="rounded-lg bg-teal-700 px-4 py-2.5 text-sm font-semibold text-white disabled:opacity-50">In QR Quầy</button></aside>
      </section>
      <section className="min-w-0 rounded-xl border border-slate-200 bg-white p-4 shadow-sm sm:p-6"><h2 className="text-lg font-semibold text-slate-950">Đổi voucher tại quầy</h2><p className="mt-1 text-sm text-slate-600">Nhập hoặc quét mã OP-XXXX-XXXX từ khách hàng.</p><form onSubmit={redeemVoucher} className="mt-4 flex min-w-0 flex-col gap-2 sm:flex-row"><input className={`${field} sm:flex-1`} value={code} onChange={(e) => setCode(e.target.value)} placeholder="OP-ABCD-2345" aria-label="Mã voucher" /><button disabled={busy || readOnly} className="shrink-0 rounded-lg bg-slate-900 px-5 py-2.5 text-sm font-semibold text-white disabled:opacity-50">{busy ? 'Đang xử lý…' : 'Xác nhận đổi'}</button><button type="button" disabled={busy || readOnly} onClick={() => setVoucherScannerOpen(true)} className="inline-flex shrink-0 items-center justify-center gap-1.5 rounded-lg border border-teal-700 bg-teal-50 px-4 py-2.5 text-sm font-semibold text-teal-800 hover:bg-teal-100 disabled:opacity-50"><Camera className="h-4 w-4" /><span>Quét QR</span></button></form></section>
      <QrScannerModal open={voucherScannerOpen} title="Quét QR Voucher (OP-XXXX-XXXX)" hint="Đưa mã QR voucher từ ví khách hàng vào khung quét." onDetected={(raw) => { setCode(raw.trim().toUpperCase()); }} onClose={() => setVoucherScannerOpen(false)} />
      <section className="min-w-0 space-y-4"><div><h2 className="text-lg font-semibold text-slate-950">Danh mục quà thưởng</h2><p className="mt-1 text-sm text-slate-600">Tồn kho có thể để trống để không giới hạn.</p></div>
        <div className="grid min-w-0 gap-5 xl:grid-cols-[minmax(0,1.4fr)_minmax(18rem,0.8fr)]">
          <div className="min-w-0 overflow-hidden rounded-xl border border-slate-200 bg-white">
            {rewards.length === 0 ? <div className="p-4"><EmptyState title="Chưa có quà." description="Tạo quà đầu tiên tại biểu mẫu." /></div> : <div className="divide-y divide-slate-100">{rewards.map((reward) => <article key={reward.id} className="flex min-w-0 flex-col gap-3 p-4 sm:flex-row sm:items-start sm:justify-between"><div className="min-w-0"><h3 className="break-words font-semibold text-slate-950">{reward.title}</h3><p className="mt-1 break-words text-sm text-slate-600">{reward.description || 'Không có mô tả'} · {formatPoints(reward.pointsCost)}</p><p className="mt-1 text-xs text-slate-500">Kho: {reward.stockRemaining === null ? 'Không giới hạn' : `${reward.stockRemaining} / ${reward.stockTotal}`} · Voucher {reward.voucherExpiryDays} ngày</p><StatusBadge tone={reward.active ? 'success' : 'neutral'} className="mt-2 py-1">{reward.active ? 'Đang mở' : 'Đã tắt'}</StatusBadge></div><div className="flex shrink-0 flex-wrap gap-2"><button type="button" disabled={busy || readOnly} onClick={() => editReward(reward)} className="rounded-md border border-slate-300 px-3 py-1.5 text-xs font-semibold text-slate-700 disabled:opacity-50">Sửa</button><button type="button" disabled={busy || readOnly} onClick={() => void updateReward(reward, { active: !reward.active })} className="rounded-md border border-teal-300 px-3 py-1.5 text-xs font-semibold text-teal-800 disabled:opacity-50">{reward.active ? 'Tắt' : 'Bật'}</button><button type="button" disabled={busy || readOnly || reward.stockRemaining === null} onClick={() => { const stock = window.prompt('Số lượng tồn kho mới:', String(reward.stockRemaining ?? '')); if (stock !== null && /^\d+$/.test(stock)) void updateReward(reward, { stockTotal: Number(stock), stockRemaining: Number(stock) }); }} className="rounded-md border border-slate-300 px-3 py-1.5 text-xs font-semibold text-slate-700 disabled:opacity-50">Tồn kho</button></div></article>)}</div>}
          </div>
          <form onSubmit={saveReward} className="min-w-0 space-y-3 rounded-xl border border-slate-200 bg-white p-4 sm:p-5"><h3 className="font-semibold text-slate-950">{editing ? 'Chỉnh sửa quà' : 'Tạo quà mới'}</h3><label className="block text-xs font-semibold text-slate-700">Tên quà<input className={`${field} mt-1.5`} required maxLength={160} value={draft.title} onChange={(e) => setDraft({ ...draft, title: e.target.value })} /></label><label className="block text-xs font-semibold text-slate-700">Mô tả<textarea className={`${field} mt-1.5 min-h-20 resize-y`} value={draft.description} onChange={(e) => setDraft({ ...draft, description: e.target.value })} /></label><label className="block text-xs font-semibold text-slate-700">Ảnh URL<input className={`${field} mt-1.5`} type="url" maxLength={500} value={draft.imageUrl} onChange={(e) => setDraft({ ...draft, imageUrl: e.target.value })} /></label><div className="grid grid-cols-2 gap-3"><label className="block min-w-0 text-xs font-semibold text-slate-700">Điểm<input className={`${field} mt-1.5`} type="number" min="1" step="1" required value={draft.pointsCost} onChange={(e) => setDraft({ ...draft, pointsCost: e.target.value })} /></label><label className="block min-w-0 text-xs font-semibold text-slate-700">Tồn kho<input className={`${field} mt-1.5`} type="number" min="0" step="1" value={draft.stockTotal} onChange={(e) => setDraft({ ...draft, stockTotal: e.target.value })} placeholder="∞" /></label></div><label className="block text-xs font-semibold text-slate-700">Hạn voucher (ngày)<input className={`${field} mt-1.5`} type="number" min="1" max="3650" required value={draft.voucherExpiryDays} onChange={(e) => setDraft({ ...draft, voucherExpiryDays: e.target.value })} /></label><div className="flex flex-wrap gap-2"><button type="submit" disabled={busy || readOnly} className="flex-1 rounded-lg bg-teal-700 px-4 py-2.5 text-sm font-semibold text-white disabled:opacity-50">{busy ? 'Đang lưu…' : editing ? 'Lưu thay đổi' : 'Tạo quà'}</button>{editing && <button type="button" onClick={() => { setEditing(null); setDraft(emptyReward()); }} className="rounded-lg border border-slate-300 px-4 py-2 text-sm font-semibold text-slate-700">Hủy</button>}</div></form>
        </div>
      </section>
    </>}
    {modal && <div role="presentation" className="fixed inset-0 z-50 flex items-center justify-center bg-slate-950/60 p-4" onMouseDown={(e) => { if (e.target === e.currentTarget) setModal(false); }}><section role="dialog" aria-modal="true" aria-labelledby="qr-title" className="qr-print-sheet w-full max-w-md rounded-2xl bg-white p-6 text-center shadow-xl"><div className="qr-print-hide mb-3 flex justify-end"><button type="button" onClick={() => setModal(false)} className="rounded-md border border-slate-300 px-3 py-1.5 text-sm">Đóng</button></div><h2 id="qr-title" className="text-xl font-bold text-slate-950">{branding.name || 'Cửa hàng'} · Loyalty</h2><p className="mt-1 break-all text-sm text-slate-600">{storeUrl}</p><div className="mx-auto mt-5 grid w-fit place-items-center"><QrCodeSvg value={storeUrl} size={240} label="QR trang loyalty cửa hàng" /></div><p className="mt-4 text-sm text-slate-600">Quét mã để xem quà và tham gia chương trình khách hàng thân thiết.</p><button type="button" onClick={() => window.print()} className="qr-print-hide mt-5 rounded-lg bg-teal-700 px-5 py-2.5 text-sm font-semibold text-white">In mã QR</button></section></div>}
  </div>;
}
