'use client';

import Link from 'next/link';
import { usePathname, useRouter } from 'next/navigation';
import { useAuthStore } from '@/store/autoStore';

export default function MerchantLayout({ children }: { children: React.ReactNode }) {
  const { role, hasHydrated, tenantName, tenantStatus, email, logout } = useAuthStore();
  const pathname = usePathname();
  const router = useRouter();

  if (!hasHydrated) {
    return (
      <div className="flex h-screen items-center justify-center text-slate-500">
        Đang kiểm tra phiên đăng nhập...
      </div>
    );
  }

  if (role !== 'MERCHANT' && role !== 'STAFF') {
    return (
      <div className="flex h-screen flex-col items-center justify-center gap-4 bg-slate-50 p-6 text-center">
        <p className="text-lg font-semibold text-red-600">
          Vui lòng đăng nhập bằng tài khoản Merchant hoặc Staff để truy cập cổng này.
        </p>
        <Link
          href="/login"
          className="px-4 py-2 rounded-lg bg-blue-600 text-white text-sm font-medium hover:bg-blue-700"
        >
          Đến trang Đăng nhập
        </Link>
      </div>
    );
  }

  const navItems = [
    { href: '/merchant', label: 'Tổng quan', ownerOnly: false },
    { href: '/merchant/analytics', label: 'Phân tích & Cảnh báo', ownerOnly: false },
    { href: '/merchant/history', label: 'Lịch sử & Số dư', ownerOnly: false },
    { href: '/merchant/transactions', label: 'Tạo giao dịch', ownerOnly: true },
    { href: '/merchant/api-keys', label: 'Quản lý API Key', ownerOnly: true },
    { href: '/merchant/rule-config', label: 'Cấu hình Rule & Hạng', ownerOnly: true },
    { href: '/merchant/settings', label: 'Webhook, Staff & Billing', ownerOnly: true },
  ].filter((item) => role === 'MERCHANT' || !item.ownerOnly);

  const handleLogout = () => {
    logout();
    router.push('/login');
  };

  return (
    <div className="portal-shell">
      <aside className="portal-sidebar">
        <div>
          <div className="mb-6">
            <Link href="/" className="brand"><span className="brand-mark">O</span><span>OctaPoint</span></Link>
            <div className="text-xs text-slate-500 mt-3 truncate">{tenantName || email}</div>
            <div className="mt-2 flex flex-wrap gap-1.5">
              {tenantStatus && (
                <span
                  className={`inline-block px-2 py-0.5 rounded text-xs font-semibold ${
                    tenantStatus === 'APPROVED'
                      ? 'bg-emerald-100 text-emerald-700'
                      : tenantStatus === 'PENDING'
                        ? 'bg-amber-100 text-amber-800'
                        : 'bg-red-100 text-red-700'
                  }`}
                >
                  {tenantStatus}
                </span>
              )}
              {role === 'STAFF' && (
                <span className="inline-block px-2 py-0.5 rounded text-xs font-semibold bg-slate-200 text-slate-700">
                  STAFF (Read-Only)
                </span>
              )}
            </div>
          </div>

          <nav className="portal-nav" aria-label="Điều hướng doanh nghiệp">
            {navItems.map((item) => {
              const active = pathname === item.href;
              return (
                <Link
                  key={item.href}
                  href={item.href}
                  aria-current={active ? 'page' : undefined}
                >
                  {item.label}
                </Link>
              );
            })}
          </nav>
        </div>

        <button
          onClick={handleLogout}
          className="portal-logout"
        >
          Đăng xuất
        </button>
      </aside>
      <main className="portal-main">{children}</main>
    </div>
  );
}
