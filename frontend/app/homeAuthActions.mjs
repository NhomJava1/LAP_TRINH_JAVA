/**
 * @typedef {'ADMIN' | 'MERCHANT' | 'STAFF' | null} HomeRole
 * @typedef {{
 *   href: string;
 *   label: string;
 *   className: 'button button-quiet' | 'button button-primary';
 *   showArrow: boolean;
 * }} HomeAccountAction
 * @typedef {{ hasHydrated: boolean; token: string | null; role: HomeRole }} HomeAuthState
 */

/** @type {HomeAccountAction[]} */
const publicActions = [
  { href: '/login', label: 'Đăng nhập', className: 'button button-quiet', showArrow: false },
  { href: '/register', label: 'Tạo tài khoản', className: 'button button-primary', showArrow: true },
];

/**
 * @param {HomeAuthState} state
 * @returns {HomeAccountAction[]}
 */
export function resolveHomeActions({ hasHydrated, token, role }) {
  if (!hasHydrated) {
    return [];
  }

  if (!token || !role) {
    return publicActions;
  }

  return [
    role === 'ADMIN'
      ? { href: '/admin', label: 'Vào trang quản trị', className: 'button button-primary', showArrow: true }
      : { href: '/merchant', label: 'Vào cổng doanh nghiệp', className: 'button button-primary', showArrow: true },
  ];
}
