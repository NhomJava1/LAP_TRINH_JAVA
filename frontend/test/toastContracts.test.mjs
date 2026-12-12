import assert from 'node:assert/strict';
import test from 'node:test';
import {
  TOAST_DURATION_MS,
  dismissToastItem,
  pushToastItem,
  shouldShowFloatingToast,
} from '../features/ui/toastContracts.mjs';

test('shouldShowFloatingToast always triggers on mobile and only when scrolled past inline banner on desktop', () => {
  // Mobile (375px) always gets floating heads-up toast even at top of page
  assert.equal(
    shouldShowFloatingToast({
      viewportWidth: 375,
      scrollY: 0,
      bannerRectTop: 120,
      bannerRectBottom: 170,
      viewportHeight: 812,
    }),
    true,
  );

  // Desktop (1440px) with inline banner visible inside viewport does NOT duplicate toast
  assert.equal(
    shouldShowFloatingToast({
      viewportWidth: 1440,
      scrollY: 0,
      bannerRectTop: 120,
      bannerRectBottom: 170,
      viewportHeight: 900,
    }),
    false,
  );

  // Desktop scrolled down so inline banner is above topbar triggers floating toast
  assert.equal(
    shouldShowFloatingToast({
      viewportWidth: 1440,
      scrollY: 360,
      bannerRectTop: -40,
      bannerRectBottom: 12,
      viewportHeight: 900,
    }),
    true,
  );
});

test('pushToastItem deduplicates matching rapid alerts, caps maxItems, and dismissToastItem removes by id', () => {
  const first = {
    id: 't1',
    tone: 'success',
    message: 'Đã lưu cấu hình.',
    createdAt: 1000,
    durationMs: TOAST_DURATION_MS.success,
  };
  let list = pushToastItem([], first);
  assert.equal(list.length, 1);

  // Same tone + message within 1500ms replaces instead of stacking duplicates
  list = pushToastItem(list, { ...first, id: 't1_dup', createdAt: 1500 });
  assert.equal(list.length, 1);
  assert.equal(list[0].id, 't1_dup');

  // Adding 3 more pushes caps total list to 3 latest items
  list = pushToastItem(list, { id: 't2', tone: 'info', message: 'Info 2', createdAt: 1600, durationMs: 5000 });
  list = pushToastItem(list, { id: 't3', tone: 'warning', message: 'Warn 3', createdAt: 1700, durationMs: 7000 });
  list = pushToastItem(list, { id: 't4', tone: 'error', message: 'Error 4', createdAt: 1800, durationMs: 8000 });
  assert.deepEqual(
    list.map((i) => i.id),
    ['t2', 't3', 't4'],
  );

  list = dismissToastItem(list, 't3');
  assert.deepEqual(
    list.map((i) => i.id),
    ['t2', 't4'],
  );
});
