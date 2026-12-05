import assert from 'node:assert/strict';
import test from 'node:test';

let resolveHomeActions;

try {
  ({ resolveHomeActions } = await import('../app/homeAuthActions.mjs'));
} catch (error) {
  if (error?.code !== 'ERR_MODULE_NOT_FOUND') {
    throw error;
  }
}

function assertActions(input, expected) {
  assert.equal(typeof resolveHomeActions, 'function', 'resolveHomeActions must be implemented');
  assert.deepEqual(resolveHomeActions(input), expected);
}

test('hides account actions until the persisted auth state is hydrated', () => {
  assertActions(
    { hasHydrated: false, token: 'token', role: 'ADMIN' },
    [],
  );
});

test('shows public links when signed out or auth credentials are incomplete', () => {
  const expected = [
    { href: '/login', label: 'Đăng nhập', className: 'button button-quiet', showArrow: false },
    { href: '/register', label: 'Tạo tài khoản', className: 'button button-primary', showArrow: true },
  ];

  for (const credentials of [
    { token: null, role: null },
    { token: null, role: 'ADMIN' },
    { token: 'token', role: null },
  ]) {
    assertActions({ hasHydrated: true, ...credentials }, expected);
  }
});

test('shows ADMIN a link to the admin portal', () => {
  assertActions(
    { hasHydrated: true, token: 'token', role: 'ADMIN' },
    [{ href: '/admin', label: 'Vào trang quản trị', className: 'button button-primary', showArrow: true }],
  );
});

test('shows MERCHANT a link to the merchant portal', () => {
  assertActions(
    { hasHydrated: true, token: 'token', role: 'MERCHANT' },
    [{ href: '/merchant', label: 'Vào cổng doanh nghiệp', className: 'button button-primary', showArrow: true }],
  );
});

test('shows STAFF a link to the merchant portal', () => {
  assertActions(
    { hasHydrated: true, token: 'token', role: 'STAFF' },
    [{ href: '/merchant', label: 'Vào cổng doanh nghiệp', className: 'button button-primary', showArrow: true }],
  );
});
