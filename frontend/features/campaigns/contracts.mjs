export function localDateTime(date) {
  const local = new Date(date.getTime() - date.getTimezoneOffset() * 60_000);
  return local.toISOString().slice(0, 16);
}

export function campaignMinDates(clockMs, startsAt) {
  const minNow = clockMs > 0 ? localDateTime(new Date(clockMs)) : undefined;
  return {
    startsAtMin: minNow,
    endsAtMin: startsAt || minNow,
  };
}

export function validateCampaignSchedule({ startsAt, endsAt }, nowMs = Date.now()) {
  const startMs = new Date(startsAt).getTime();
  const endMs = new Date(endsAt).getTime();
  if (!Number.isFinite(startMs) || !Number.isFinite(endMs)) {
    return { ok: false, error: 'Thời gian bắt đầu và kết thúc chiến dịch không hợp lệ.' };
  }
  if (startMs <= nowMs) {
    return { ok: false, error: 'Thời gian bắt đầu chiến dịch phải ở tương lai.' };
  }
  if (endMs <= startMs) {
    return { ok: false, error: 'Thời gian kết thúc phải sau thời gian bắt đầu.' };
  }
  return { ok: true, error: null };
}

export function validateCampaignMultiplier(rawMultiplier) {
  const raw = typeof rawMultiplier === 'string' ? rawMultiplier.trim() : rawMultiplier;
  if (raw === '' || raw === null || raw === undefined || typeof raw === 'boolean') {
    return { ok: false, error: 'Hệ số thưởng không hợp lệ.' };
  }
  const value = Number(raw);
  if (!Number.isFinite(value)) {
    return { ok: false, error: 'Hệ số thưởng không hợp lệ.' };
  }
  if (value > 100) {
    return { ok: false, error: 'Hệ số thưởng tối đa là 100.' };
  }
  if (Math.round(value * 10_000) <= 10_000) {
    return { ok: false, error: 'Hệ số thưởng phải lớn hơn 1 (tối thiểu 1.0001).' };
  }
  return { ok: true, error: null };
}

export function defaultCampaignDraftWindow(nowMs) {
  const startsAt = new Date(nowMs + 60 * 60_000);
  const endsAt = new Date(startsAt.getTime() + 7 * 24 * 60 * 60_000);
  return {
    startsAt: localDateTime(startsAt),
    endsAt: localDateTime(endsAt),
  };
}

export function canScheduleCampaign(campaign, nowMs) {
  if (!campaign || campaign.status !== 'DRAFT') return false;
  const startMs = new Date(campaign.startsAt).getTime();
  return Number.isFinite(startMs) && nowMs < startMs;
}

export function isDraftPastStart(campaign, nowMs) {
  if (!campaign || campaign.status !== 'DRAFT' || nowMs <= 0) return false;
  const startMs = new Date(campaign.startsAt).getTime();
  return !Number.isFinite(startMs) || startMs <= nowMs;
}

export function setCampaignBusy(busyMap, campaignId, busy) {
  if (!campaignId) return busyMap ?? {};
  return {
    ...(busyMap ?? {}),
    [campaignId]: Boolean(busy),
  };
}

export function isCampaignBusy(busyMap, campaignId) {
  return Boolean(busyMap && campaignId && busyMap[campaignId]);
}

export function deriveCampaignListViewState({ loading, hasLoaded, loadError, campaigns }) {
  const list = Array.isArray(campaigns) ? campaigns : [];
  if (loading && !hasLoaded) {
    return 'loading';
  }
  if (loadError && (!hasLoaded || list.length === 0)) {
    return 'error';
  }
  if (hasLoaded && !loadError && list.length === 0) {
    return 'empty';
  }
  return 'list';
}
