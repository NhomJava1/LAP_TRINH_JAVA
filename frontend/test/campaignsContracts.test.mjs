import assert from 'node:assert/strict';
import test from 'node:test';
import {
  campaignMinDates,
  canScheduleCampaign,
  defaultCampaignDraftWindow,
  deriveCampaignListViewState,
  isCampaignBusy,
  isDraftPastStart,
  localDateTime,
  setCampaignBusy,
  validateCampaignMultiplier,
  validateCampaignSchedule,
} from '../features/campaigns/contracts.mjs';

test('validateCampaignSchedule enforces future start time and end after start', () => {
  const now = Date.parse('2026-12-09T10:00:00Z');

  assert.deepEqual(
    validateCampaignSchedule(
      { startsAt: '2026-12-09T11:00:00Z', endsAt: '2026-12-10T11:00:00Z' },
      now,
    ),
    { ok: true, error: null },
  );

  const equalStart = validateCampaignSchedule(
    { startsAt: '2026-12-09T10:00:00Z', endsAt: '2026-12-10T10:00:00Z' },
    now,
  );
  assert.equal(equalStart.ok, false);
  assert.match(equalStart.error, /tương lai/);

  const pastStart = validateCampaignSchedule(
    { startsAt: '2026-12-09T09:59:00Z', endsAt: '2026-12-10T10:00:00Z' },
    now,
  );
  assert.equal(pastStart.ok, false);

  const endBeforeStart = validateCampaignSchedule(
    { startsAt: '2026-12-09T12:00:00Z', endsAt: '2026-12-09T12:00:00Z' },
    now,
  );
  assert.equal(endBeforeStart.ok, false);
  assert.match(endBeforeStart.error, /sau thời gian bắt đầu/);

  const invalid = validateCampaignSchedule({ startsAt: 'invalid', endsAt: '' }, now);
  assert.equal(invalid.ok, false);
});

test('campaignMinDates keeps SSR clock=0 undefined and derives min bounds once hydrated', () => {
  assert.deepEqual(campaignMinDates(0, ''), {
    startsAtMin: undefined,
    endsAtMin: undefined,
  });
  assert.deepEqual(campaignMinDates(0, '2026-12-10T09:00'), {
    startsAtMin: undefined,
    endsAtMin: '2026-12-10T09:00',
  });

  const clockMs = Date.parse('2026-12-09T10:30:00Z');
  const expectedMin = localDateTime(new Date(clockMs));
  assert.deepEqual(campaignMinDates(clockMs, ''), {
    startsAtMin: expectedMin,
    endsAtMin: expectedMin,
  });
  assert.deepEqual(campaignMinDates(clockMs, '2026-12-11T08:00'), {
    startsAtMin: expectedMin,
    endsAtMin: '2026-12-11T08:00',
  });
});

test('canScheduleCampaign and isDraftPastStart align with backend transition rules', () => {
  const now = Date.parse('2026-12-09T10:00:00Z');

  const futureDraft = { status: 'DRAFT', startsAt: '2026-12-09T10:01:00Z' };
  assert.equal(canScheduleCampaign(futureDraft, now), true);
  assert.equal(isDraftPastStart(futureDraft, now), false);

  const pastDraft = { status: 'DRAFT', startsAt: '2026-12-09T10:00:00Z' };
  assert.equal(canScheduleCampaign(pastDraft, now), false);
  assert.equal(isDraftPastStart(pastDraft, now), true);

  const olderDraft = { status: 'DRAFT', startsAt: '2026-12-09T09:00:00Z' };
  assert.equal(canScheduleCampaign(olderDraft, now), false);
  assert.equal(isDraftPastStart(olderDraft, now), true);

  const scheduled = { status: 'SCHEDULED', startsAt: '2026-12-09T09:00:00Z' };
  assert.equal(canScheduleCampaign(scheduled, now), false);
  assert.equal(isDraftPastStart(scheduled, now), false);

  // Before client clock hydrates (clock=0), do not falsely mark a valid draft as past start
  assert.equal(isDraftPastStart(olderDraft, 0), false);
});

test('per-campaign busy map isolates concurrent transitions independently', () => {
  let busyMap = {};
  busyMap = setCampaignBusy(busyMap, 'cmp_a', true);
  busyMap = setCampaignBusy(busyMap, 'cmp_b', true);
  assert.equal(isCampaignBusy(busyMap, 'cmp_a'), true);
  assert.equal(isCampaignBusy(busyMap, 'cmp_b'), true);

  // Completing cmp_b must leave cmp_a busy
  busyMap = setCampaignBusy(busyMap, 'cmp_b', false);
  assert.equal(isCampaignBusy(busyMap, 'cmp_a'), true);
  assert.equal(isCampaignBusy(busyMap, 'cmp_b'), false);

  busyMap = setCampaignBusy(busyMap, 'cmp_a', false);
  assert.equal(isCampaignBusy(busyMap, 'cmp_a'), false);
});

test('deriveCampaignListViewState separates initial load failure from empty state', () => {
  assert.equal(
    deriveCampaignListViewState({ loading: true, hasLoaded: false, loadError: null, campaigns: [] }),
    'loading',
  );
  assert.equal(
    deriveCampaignListViewState({
      loading: false,
      hasLoaded: false,
      loadError: 'Network error',
      campaigns: [],
    }),
    'error',
  );
  assert.equal(
    deriveCampaignListViewState({
      loading: false,
      hasLoaded: true,
      loadError: null,
      campaigns: [],
    }),
    'empty',
  );
  assert.equal(
    deriveCampaignListViewState({
      loading: false,
      hasLoaded: true,
      loadError: 'Refresh failed',
      campaigns: [{ id: 'cmp_1' }],
    }),
    'list',
  );
  assert.equal(
    deriveCampaignListViewState({
      loading: true,
      hasLoaded: true,
      loadError: null,
      campaigns: [{ id: 'cmp_1' }],
    }),
    'list',
  );
});

test('validateCampaignMultiplier enforces scale-4 > 1 and <= 100 boundaries', () => {
  assert.equal(validateCampaignMultiplier('1').ok, false);
  assert.equal(validateCampaignMultiplier('1.00001').ok, false);
  assert.equal(validateCampaignMultiplier('1.00004').ok, false);
  assert.equal(validateCampaignMultiplier('1.0001').ok, true);
  assert.equal(validateCampaignMultiplier('1.01').ok, true);
  assert.equal(validateCampaignMultiplier('1.5').ok, true);
  assert.equal(validateCampaignMultiplier('2').ok, true);
  assert.equal(validateCampaignMultiplier('100').ok, true);
  assert.equal(validateCampaignMultiplier('100.01').ok, false);
  assert.equal(validateCampaignMultiplier('').ok, false);
  assert.equal(validateCampaignMultiplier('abc').ok, false);
  assert.equal(validateCampaignMultiplier(Infinity).ok, false);
});

test('defaultCampaignDraftWindow derives future start and +7d end cleanly', () => {
  const now = Date.parse('2026-12-09T10:00:00Z');
  const win = defaultCampaignDraftWindow(now);
  assert.equal(win.startsAt, localDateTime(new Date(now + 60 * 60_000)));
  assert.equal(win.endsAt, localDateTime(new Date(now + 60 * 60_000 + 7 * 24 * 60 * 60_000)));
});
