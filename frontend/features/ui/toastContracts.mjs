export const TOAST_DURATION_MS = {
  success: 4500,
  info: 5000,
  warning: 7000,
  error: 8000,
};

export const MOBILE_BREAKPOINT_PX = 768;
export const SCROLLED_THRESHOLD_PX = 120;

/**
 * @param {object} [params]
 * @param {number} [params.viewportWidth]
 * @param {number} [params.scrollY]
 * @param {number} [params.bannerRectTop]
 * @param {number} [params.bannerRectBottom]
 * @param {number} [params.viewportHeight]
 */
export function shouldShowFloatingToast({
  viewportWidth = undefined,
  scrollY = 0,
  bannerRectTop = undefined,
  bannerRectBottom = undefined,
  viewportHeight = 800,
} = {}) {
  if (typeof viewportWidth === 'number' && viewportWidth < MOBILE_BREAKPOINT_PX) {
    return true;
  }
  if (typeof bannerRectTop === 'number' && typeof bannerRectBottom === 'number') {
    return bannerRectBottom <= 72 || bannerRectTop >= viewportHeight;
  }
  return Number(scrollY ?? 0) > SCROLLED_THRESHOLD_PX;
}

export function pushToastItem(list, item, { maxItems = 3, dedupeWindowMs = 1500 } = {}) {
  const safeList = Array.isArray(list) ? list : [];
  const filtered = safeList.filter(
    (existing) =>
      !(
        existing.tone === item.tone &&
        existing.message === item.message &&
        Math.abs(item.createdAt - existing.createdAt) <= dedupeWindowMs
      ),
  );
  const next = [...filtered, item];
  if (next.length <= maxItems) {
    return next;
  }
  return next.slice(next.length - maxItems);
}

export function dismissToastItem(list, id) {
  return (Array.isArray(list) ? list : []).filter((item) => item.id !== id);
}
