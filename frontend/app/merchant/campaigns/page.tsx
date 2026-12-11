'use client';

import { FormEvent, useCallback, useEffect, useMemo, useState } from 'react';
import { ApiError, apiFetch } from '@/lib/api';
import { useAuthStore } from '@/store/autoStore';
import {
  campaignMinDates,
  canScheduleCampaign,
  defaultCampaignDraftWindow,
  deriveCampaignListViewState,
  isCampaignBusy,
  isDraftPastStart,
  setCampaignBusy,
  validateCampaignMultiplier,
  validateCampaignSchedule,
} from '@/features/campaigns/contracts.mjs';

type CampaignStatus = 'DRAFT' | 'SCHEDULED' | 'ACTIVE' | 'COMPLETED' | 'CANCELLED';

type Campaign = {
  id: string;
  name: string;
  status: CampaignStatus;
  startsAt: string;
  endsAt: string;
  totalBudgetPoints: number;
  usedBudgetPoints: number;
  remainingBudgetPoints: number;
  perCustomerCapPoints: number;
  perTransactionCapPoints: number;
  multiplier: number;
  audienceCustomerIds: string[];
};

type CampaignDraft = {
  name: string;
  startsAt: string;
  endsAt: string;
  totalBudgetPoints: string;
  perCustomerCapPoints: string;
  perTransactionCapPoints: string;
  multiplier: string;
  audience: string;
};

const initialDraft = (): CampaignDraft => ({
  name: '',
  startsAt: '',
  endsAt: '',
  totalBudgetPoints: '10000',
  perCustomerCapPoints: '500',
  perTransactionCapPoints: '100',
  multiplier: '1.5',
  audience: '',
});

const statusLabels: Record<CampaignStatus, string> = {
  DRAFT: 'Bản nháp',
  SCHEDULED: 'Đã lên lịch',
  ACTIVE: 'Đang chạy',
  COMPLETED: 'Đã kết thúc',
  CANCELLED: 'Đã hủy',
};

const statusStyles: Record<CampaignStatus, string> = {
  DRAFT: 'bg-slate-100 text-slate-700',
  SCHEDULED: 'bg-blue-100 text-blue-800',
  ACTIVE: 'bg-emerald-100 text-emerald-800',
  COMPLETED: 'bg-indigo-100 text-indigo-800',
  CANCELLED: 'bg-rose-100 text-rose-800',
};

function formatDate(value: string) {
  return new Intl.DateTimeFormat('vi-VN', { dateStyle: 'medium', timeStyle: 'short' }).format(new Date(value));
}

function formatPoints(value: number) {
  return new Intl.NumberFormat('vi-VN').format(value);
}

export default function MerchantCampaignsPage() {
  const role = useAuthStore((state) => state.role);
  const [campaigns, setCampaigns] = useState<Campaign[]>([]);
  const [draft, setDraft] = useState<CampaignDraft>(initialDraft);
  const [loading, setLoading] = useState(true);
  const [hasLoaded, setHasLoaded] = useState(false);
  const [loadError, setLoadError] = useState<string | null>(null);
  const [saving, setSaving] = useState(false);
  const [busyCampaigns, setBusyCampaigns] = useState<Record<string, boolean>>({});
  const [error, setError] = useState<string | null>(null);
  const [message, setMessage] = useState<string | null>(null);
  const [clock, setClock] = useState(0);

  const loadCampaigns = useCallback(async () => {
    setLoading(true);
    setLoadError(null);
    try {
      const data = await apiFetch<Campaign[]>('/api/portal/campaigns');
      setCampaigns(data);
      setHasLoaded(true);
    } catch (requestError) {
      setLoadError(requestError instanceof Error ? requestError.message : 'Không thể tải chiến dịch.');
    } finally {
      setLoading(false);
    }
  }, []);

  useEffect(() => {
    const timer = window.setTimeout(() => void loadCampaigns(), 0);
    const initialClock = window.setTimeout(() => {
      const nowMs = Date.now();
      setClock(nowMs);
      setDraft((prev) => {
        if (prev.startsAt && prev.endsAt) return prev;
        const defaults = defaultCampaignDraftWindow(nowMs);
        return {
          ...prev,
          startsAt: prev.startsAt || defaults.startsAt,
          endsAt: prev.endsAt || defaults.endsAt,
        };
      });
    }, 0);
    const refreshClock = window.setInterval(() => setClock(Date.now()), 30_000);
    return () => {
      window.clearTimeout(timer);
      window.clearTimeout(initialClock);
      window.clearInterval(refreshClock);
    };
  }, [loadCampaigns]);

  const summary = useMemo(() => ({
    active: campaigns.filter((campaign) => campaign.status === 'ACTIVE').length,
    scheduled: campaigns.filter((campaign) => campaign.status === 'SCHEDULED').length,
    remaining: campaigns.reduce((total, campaign) => total + campaign.remainingBudgetPoints, 0),
  }), [campaigns]);

  const submitCampaign = async (event: FormEvent<HTMLFormElement>) => {
    event.preventDefault();
    setError(null);
    setMessage(null);
    const scheduleValidation = validateCampaignSchedule(
      { startsAt: draft.startsAt, endsAt: draft.endsAt },
      Date.now(),
    );
    if (!scheduleValidation.ok) {
      setError(scheduleValidation.error);
      return;
    }
    const multiplierValidation = validateCampaignMultiplier(draft.multiplier);
    if (!multiplierValidation.ok) {
      setError(multiplierValidation.error);
      return;
    }
    setSaving(true);
    try {
      await apiFetch<Campaign>('/api/portal/campaigns', {
        method: 'POST',
        body: JSON.stringify({
          name: draft.name.trim(),
          startsAt: new Date(draft.startsAt).toISOString(),
          endsAt: new Date(draft.endsAt).toISOString(),
          totalBudgetPoints: Number(draft.totalBudgetPoints),
          perCustomerCapPoints: Number(draft.perCustomerCapPoints),
          perTransactionCapPoints: Number(draft.perTransactionCapPoints),
          multiplier: Number(draft.multiplier),
          audienceCustomerIds: draft.audience.split(',').map((id) => id.trim()).filter(Boolean),
        }),
      });
      setDraft({ ...initialDraft(), ...defaultCampaignDraftWindow(Date.now()) });
      setMessage('Đã tạo chiến dịch ở trạng thái bản nháp.');
      await loadCampaigns();
    } catch (requestError) {
      const detail = requestError instanceof ApiError ? requestError.message : null;
      setError(detail || (requestError instanceof Error ? requestError.message : 'Không thể tạo chiến dịch.'));
    } finally {
      setSaving(false);
    }
  };

  const transitionCampaign = async (campaign: Campaign, status: CampaignStatus) => {
    setBusyCampaigns((prev) => setCampaignBusy(prev, campaign.id, true));
    setError(null);
    setMessage(null);
    try {
      await apiFetch<Campaign>(`/api/portal/campaigns/${encodeURIComponent(campaign.id)}/transition`, {
        method: 'POST',
        body: JSON.stringify({ status }),
      });
      setMessage(`Đã chuyển chiến dịch “${campaign.name}” sang trạng thái ${statusLabels[status].toLowerCase()}.`);
      await loadCampaigns();
    } catch (requestError) {
      setError(requestError instanceof Error ? requestError.message : 'Không thể đổi trạng thái chiến dịch.');
    } finally {
      setBusyCampaigns((prev) => setCampaignBusy(prev, campaign.id, false));
    }
  };

  const listViewState = deriveCampaignListViewState({
    loading,
    hasLoaded,
    loadError,
    campaigns,
  });

  if (listViewState === 'loading') return <div className="text-slate-500">Đang tải chiến dịch...</div>;

  const now = clock;
  const { startsAtMin, endsAtMin } = campaignMinDates(clock, draft.startsAt);
  const fieldClass = 'w-full min-w-0 max-w-full rounded-lg border border-slate-300 bg-white px-3 py-2 text-sm text-slate-900 focus:border-teal-700 focus:outline-none focus:ring-2 focus:ring-teal-700/20';
  const readOnly = role !== 'MERCHANT';

  return (
    <div className="mx-auto max-w-7xl space-y-7">
      <header className="flex flex-col gap-5 border-b border-slate-200 pb-6 sm:flex-row sm:items-end sm:justify-between">
        <div className="min-w-0 max-w-2xl">
          <p className="text-sm font-semibold text-teal-800">Merchant portal / Loyalty</p>
          <h1 className="mt-2 text-3xl font-semibold tracking-tight text-slate-950">Chiến dịch điểm thưởng</h1>
          <p className="mt-2 text-sm leading-6 text-slate-600">
            Lên lịch ưu đãi có giới hạn ngân sách, thời gian và nhóm khách hàng. Điểm thưởng được ghi cùng giao dịch tích điểm.
          </p>
        </div>
        <div className="flex flex-wrap gap-3 text-sm">
          <div className="min-w-28 border-l-2 border-emerald-600 pl-3">
            <div className="text-2xl font-semibold tabular-nums text-slate-950">{summary.active}</div>
            <div className="text-slate-500">Đang chạy</div>
          </div>
          <div className="min-w-28 border-l-2 border-blue-600 pl-3">
            <div className="text-2xl font-semibold tabular-nums text-slate-950">{summary.scheduled}</div>
            <div className="text-slate-500">Đã lên lịch</div>
          </div>
        </div>
      </header>

      {message && <div role="status" className="border-l-4 border-emerald-600 bg-emerald-50 px-4 py-3 text-sm text-emerald-900">{message}</div>}
      {error && <div role="alert" className="border-l-4 border-rose-600 bg-rose-50 px-4 py-3 text-sm text-rose-900">{error}</div>}

      <section className="grid gap-7 xl:grid-cols-[minmax(0,1.5fr)_minmax(18rem,0.8fr)]">
        <div className="min-w-0">
          <div className="mb-3 flex flex-wrap items-baseline justify-between gap-2">
            <h2 className="text-lg font-semibold text-slate-950">Danh sách chiến dịch</h2>
            <p className="text-sm text-slate-500">Còn {formatPoints(summary.remaining)} điểm trong ngân sách</p>
          </div>
          {listViewState === 'error' ? (
            <div role="alert" className="border border-rose-200 bg-rose-50 px-6 py-8 text-center">
              <h3 className="font-semibold text-rose-900">Không tải được danh sách chiến dịch</h3>
              <p className="mt-2 text-sm text-rose-800">{loadError}</p>
              <button
                type="button"
                disabled={loading}
                onClick={() => void loadCampaigns()}
                className="mt-4 inline-flex items-center rounded-md border border-rose-300 bg-white px-4 py-2 text-xs font-semibold text-rose-800 hover:bg-rose-100 disabled:opacity-50"
              >
                {loading ? 'Đang thử lại...' : 'Thử lại'}
              </button>
            </div>
          ) : listViewState === 'empty' ? (
            <div className="border border-dashed border-slate-300 bg-white px-6 py-12 text-center">
              <h3 className="font-semibold text-slate-900">Chưa có chiến dịch nào</h3>
              <p className="mt-2 text-sm text-slate-600">Tạo chiến dịch đầu tiên để bắt đầu thưởng điểm theo thời gian và nhóm khách hàng.</p>
            </div>
          ) : (
            <div className="overflow-hidden border border-slate-200 bg-white rounded-xl">
              {loadError && (
                <div role="alert" className="flex flex-wrap items-center justify-between gap-3 border-b border-rose-200 bg-rose-50 px-4 py-3 text-sm text-rose-900">
                  <span>{loadError}</span>
                  <button
                    type="button"
                    disabled={loading}
                    onClick={() => void loadCampaigns()}
                    className="rounded-md border border-rose-300 bg-white px-3 py-1 text-xs font-semibold text-rose-800 hover:bg-rose-100 disabled:opacity-50"
                  >
                    Thử lại
                  </button>
                </div>
              )}

              {/* Mobile card view */}
              <div className="md:hidden divide-y divide-slate-100">
                {campaigns.map((campaign) => {
                  const canSchedule = canScheduleCampaign(campaign, now);
                  const draftPastStart = isDraftPastStart(campaign, now);
                  const canStart = campaign.status === 'SCHEDULED' && now >= new Date(campaign.startsAt).getTime();
                  const canComplete = campaign.status === 'ACTIVE' && now >= new Date(campaign.endsAt).getTime();
                  const canCancel = ['DRAFT', 'SCHEDULED', 'ACTIVE'].includes(campaign.status);
                  const rowBusy = isCampaignBusy(busyCampaigns, campaign.id);
                  return (
                    <article key={campaign.id} className="p-4 space-y-3 text-xs">
                      <div className="flex flex-wrap items-start justify-between gap-2">
                        <div className="min-w-0">
                          <div className="text-sm font-semibold text-slate-950 break-words">{campaign.name}</div>
                          <div className="mt-1 text-slate-500">
                            {campaign.multiplier}× · tối đa {formatPoints(campaign.perTransactionCapPoints)} điểm/lượt
                          </div>
                        </div>
                        <span className={`shrink-0 inline-flex rounded-full px-2.5 py-1 text-xs font-semibold ${statusStyles[campaign.status]}`}>
                          {statusLabels[campaign.status]}
                        </span>
                      </div>
                      <dl className="grid grid-cols-1 gap-2">
                        <div className="min-w-0">
                          <dt className="text-slate-500">Thời gian</dt>
                          <dd className="text-slate-700 mt-0.5">
                            <div>Bắt đầu {formatDate(campaign.startsAt)}</div>
                            <div>Kết thúc {formatDate(campaign.endsAt)}</div>
                          </dd>
                        </div>
                        <div className="min-w-0">
                          <dt className="text-slate-500">Ngân sách còn lại</dt>
                          <dd className="tabular-nums text-slate-800 mt-0.5">
                            <span className="font-semibold">{formatPoints(campaign.remainingBudgetPoints)} điểm</span>
                            <span className="text-slate-500"> · Đã dùng {formatPoints(campaign.usedBudgetPoints)} / {formatPoints(campaign.totalBudgetPoints)}</span>
                          </dd>
                        </div>
                        {campaign.audienceCustomerIds.length > 0 && (
                          <div className="text-slate-500">{campaign.audienceCustomerIds.length} khách hàng mục tiêu</div>
                        )}
                      </dl>
                      <div className="flex flex-wrap items-center gap-2 pt-1">
                        {!readOnly && canSchedule && (
                          <button type="button" disabled={rowBusy} onClick={() => void transitionCampaign(campaign, 'SCHEDULED')}
                            className="rounded-md border border-blue-300 px-3 py-1.5 text-xs font-semibold text-blue-800 hover:bg-blue-50 disabled:opacity-50">
                            Lên lịch
                          </button>
                        )}
                        {draftPastStart && (
                          <span className="text-xs text-amber-700">Đã quá giờ bắt đầu</span>
                        )}
                        {!readOnly && canStart && (
                          <button type="button" disabled={rowBusy} onClick={() => void transitionCampaign(campaign, 'ACTIVE')}
                            className="rounded-md bg-emerald-700 px-3 py-1.5 text-xs font-semibold text-white hover:bg-emerald-800 disabled:opacity-50">
                            Bắt đầu
                          </button>
                        )}
                        {!readOnly && canComplete && (
                          <button type="button" disabled={rowBusy} onClick={() => void transitionCampaign(campaign, 'COMPLETED')}
                            className="rounded-md border border-indigo-300 px-3 py-1.5 text-xs font-semibold text-indigo-800 hover:bg-indigo-50 disabled:opacity-50">
                            Kết thúc
                          </button>
                        )}
                        {!readOnly && canCancel && (
                          <button type="button" disabled={rowBusy} onClick={() => void transitionCampaign(campaign, 'CANCELLED')}
                            className="rounded-md border border-rose-200 px-3 py-1.5 text-xs font-medium text-rose-700 hover:bg-rose-50 disabled:opacity-50">
                            Hủy
                          </button>
                        )}
                        {campaign.status === 'SCHEDULED' && !canStart && (
                          <span className="text-xs text-slate-500">Chờ đến giờ bắt đầu</span>
                        )}
                        {campaign.status === 'ACTIVE' && !canComplete && (
                          <span className="text-xs text-slate-500">Đang áp dụng</span>
                        )}
                      </div>
                    </article>
                  );
                })}
              </div>

              {/* Desktop & Tablet table view */}
              <div className="hidden md:block portal-table-scroll">
                <table className="w-full min-w-[760px] text-left text-sm">
                  <thead className="bg-slate-50 text-xs font-semibold text-slate-600">
                    <tr>
                      <th className="px-4 py-3">Chiến dịch</th>
                      <th className="px-4 py-3">Thời gian</th>
                      <th className="px-4 py-3">Ngân sách còn lại</th>
                      <th className="px-4 py-3">Trạng thái</th>
                      <th className="px-4 py-3 text-right"><span className="sr-only">Thao tác</span></th>
                    </tr>
                  </thead>
                  <tbody className="divide-y divide-slate-100">
                    {campaigns.map((campaign) => {
                      const canSchedule = canScheduleCampaign(campaign, now);
                      const draftPastStart = isDraftPastStart(campaign, now);
                      const canStart = campaign.status === 'SCHEDULED' && now >= new Date(campaign.startsAt).getTime();
                      const canComplete = campaign.status === 'ACTIVE' && now >= new Date(campaign.endsAt).getTime();
                      const canCancel = ['DRAFT', 'SCHEDULED', 'ACTIVE'].includes(campaign.status);
                      const rowBusy = isCampaignBusy(busyCampaigns, campaign.id);
                      return (
                        <tr key={campaign.id}>
                          <td className="px-4 py-4 align-top">
                            <div className="font-semibold text-slate-950">{campaign.name}</div>
                            <div className="mt-1 text-xs text-slate-500">{campaign.multiplier}× · tối đa {formatPoints(campaign.perTransactionCapPoints)} điểm/lượt</div>
                          </td>
                          <td className="px-4 py-4 align-top text-xs leading-5 text-slate-600">
                            <div>Bắt đầu {formatDate(campaign.startsAt)}</div>
                            <div>Kết thúc {formatDate(campaign.endsAt)}</div>
                          </td>
                          <td className="px-4 py-4 align-top tabular-nums text-slate-800">
                            <div className="font-semibold">{formatPoints(campaign.remainingBudgetPoints)} điểm</div>
                            <div className="mt-1 text-xs text-slate-500">Đã dùng {formatPoints(campaign.usedBudgetPoints)} / {formatPoints(campaign.totalBudgetPoints)}</div>
                          </td>
                          <td className="px-4 py-4 align-top">
                            <span className={`inline-flex rounded-full px-2.5 py-1 text-xs font-semibold ${statusStyles[campaign.status]}`}>
                              {statusLabels[campaign.status]}
                            </span>
                            {campaign.audienceCustomerIds.length > 0 && (
                              <div className="mt-2 text-xs text-slate-500">{campaign.audienceCustomerIds.length} khách hàng</div>
                            )}
                          </td>
                          <td className="px-4 py-4 align-top text-right">
                            <div className="flex flex-wrap items-center justify-end gap-2">
                              {!readOnly && canSchedule && (
                                <button type="button" disabled={rowBusy} onClick={() => void transitionCampaign(campaign, 'SCHEDULED')}
                                  className="rounded-md border border-blue-300 px-3 py-1.5 text-xs font-semibold text-blue-800 hover:bg-blue-50 disabled:opacity-50">
                                  Lên lịch
                                </button>
                              )}
                              {draftPastStart && (
                                <span className="text-xs text-amber-700">Đã quá giờ bắt đầu</span>
                              )}
                              {!readOnly && canStart && (
                                <button type="button" disabled={rowBusy} onClick={() => void transitionCampaign(campaign, 'ACTIVE')}
                                  className="rounded-md bg-emerald-700 px-3 py-1.5 text-xs font-semibold text-white hover:bg-emerald-800 disabled:opacity-50">
                                  Bắt đầu
                                </button>
                              )}
                              {!readOnly && canComplete && (
                                <button type="button" disabled={rowBusy} onClick={() => void transitionCampaign(campaign, 'COMPLETED')}
                                  className="rounded-md border border-indigo-300 px-3 py-1.5 text-xs font-semibold text-indigo-800 hover:bg-indigo-50 disabled:opacity-50">
                                  Kết thúc
                                </button>
                              )}
                              {!readOnly && canCancel && (
                                <button type="button" disabled={rowBusy} onClick={() => void transitionCampaign(campaign, 'CANCELLED')}
                                  className="rounded-md px-2 py-1.5 text-xs font-medium text-rose-700 hover:bg-rose-50 disabled:opacity-50">
                                  Hủy
                                </button>
                              )}
                              {campaign.status === 'SCHEDULED' && !canStart && (
                                <span className="text-xs text-slate-500">Chờ đến giờ bắt đầu</span>
                              )}
                              {campaign.status === 'ACTIVE' && !canComplete && (
                                <span className="text-xs text-slate-500">Đang áp dụng</span>
                              )}
                            </div>
                          </td>
                        </tr>
                      );
                    })}
                  </tbody>
                </table>
              </div>
            </div>
          )}
        </div>

        <aside className="min-w-0 self-start overflow-hidden rounded-2xl border border-teal-200/80 bg-white shadow-sm">
          <div className="flex items-start justify-between gap-4 border-b border-teal-100 bg-gradient-to-br from-teal-50/90 via-emerald-50/50 to-white px-5 py-4 sm:px-6">
            <div className="min-w-0">
              <h2 className="text-lg font-semibold text-slate-900">Tạo chiến dịch</h2>
              <p className="mt-1 text-sm leading-5 text-slate-600">Đặt giới hạn rõ ràng trước khi chiến dịch được áp dụng.</p>
            </div>
            <span aria-hidden="true" className="grid h-9 w-9 shrink-0 place-items-center rounded-xl bg-teal-700 text-base text-white shadow-sm">✳</span>
          </div>
          <form onSubmit={submitCampaign} className="space-y-4 p-5 sm:p-6">
            <label className="block min-w-0 text-xs font-semibold text-slate-700">Tên chiến dịch
              <input className={`${fieldClass} mt-1.5 text-slate-900`} required maxLength={160} value={draft.name}
                onChange={(event) => setDraft({ ...draft, name: event.target.value })} placeholder="Ví dụ: Cuối tuần nhân đôi điểm" />
            </label>
            <div className="grid grid-cols-1 gap-3 sm:grid-cols-2 xl:grid-cols-1 2xl:grid-cols-2">
              <label className="block min-w-0 text-xs font-semibold text-slate-700">Bắt đầu
                <input className={`${fieldClass} mt-1.5 text-slate-900`} type="datetime-local" required min={startsAtMin} value={draft.startsAt}
                  onChange={(event) => setDraft({ ...draft, startsAt: event.target.value })} />
              </label>
              <label className="block min-w-0 text-xs font-semibold text-slate-700">Kết thúc
                <input className={`${fieldClass} mt-1.5 text-slate-900`} type="datetime-local" required min={endsAtMin} value={draft.endsAt}
                  onChange={(event) => setDraft({ ...draft, endsAt: event.target.value })} />
              </label>
            </div>
            <div className="grid grid-cols-1 gap-3 sm:grid-cols-2">
              <label className="block min-w-0 text-xs font-semibold text-slate-700">Ngân sách điểm
                <input className={`${fieldClass} mt-1.5 text-slate-900`} type="number" min="1" required value={draft.totalBudgetPoints}
                  onChange={(event) => setDraft({ ...draft, totalBudgetPoints: event.target.value })} />
              </label>
              <label className="block min-w-0 text-xs font-semibold text-slate-700">Hệ số thưởng
                <input className={`${fieldClass} mt-1.5 text-slate-900`} type="number" step="any" min="1.0001" max="100" required value={draft.multiplier}
                  onChange={(event) => setDraft({ ...draft, multiplier: event.target.value })} />
              </label>
              <label className="block min-w-0 text-xs font-semibold text-slate-700">Giới hạn/khách
                <input className={`${fieldClass} mt-1.5 text-slate-900`} type="number" min="1" required value={draft.perCustomerCapPoints}
                  onChange={(event) => setDraft({ ...draft, perCustomerCapPoints: event.target.value })} />
              </label>
              <label className="block min-w-0 text-xs font-semibold text-slate-700">Giới hạn/lượt
                <input className={`${fieldClass} mt-1.5 text-slate-900`} type="number" min="1" required value={draft.perTransactionCapPoints}
                  onChange={(event) => setDraft({ ...draft, perTransactionCapPoints: event.target.value })} />
              </label>
            </div>
            <label className="block min-w-0 text-xs font-semibold text-slate-700">Khách hàng mục tiêu
              <textarea className={`${fieldClass} mt-1.5 min-h-20 resize-y text-slate-900`} value={draft.audience}
                onChange={(event) => setDraft({ ...draft, audience: event.target.value })}
                placeholder="Để trống áp dụng cho tất cả; hoặc nhập mã khách, cách nhau bằng dấu phẩy" />
            </label>
            <p className="rounded-lg border border-slate-200/80 bg-slate-50 px-3 py-2 text-xs leading-5 text-slate-600">
              Điểm thưởng không vượt ngân sách chiến dịch, giới hạn mỗi khách và mỗi lượt tích điểm.
            </p>
            <button type="submit" disabled={saving || readOnly}
              className="w-full rounded-xl bg-teal-700 px-4 py-2.5 text-sm font-semibold text-white shadow-sm transition hover:bg-teal-800 focus:outline-none focus:ring-2 focus:ring-teal-700 focus:ring-offset-2 disabled:cursor-not-allowed disabled:opacity-60">
              {saving ? 'Đang tạo…' : 'Tạo bản nháp'}
            </button>
          </form>
        </aside>
      </section>
    </div>
  );
}
