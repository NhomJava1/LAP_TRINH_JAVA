'use client';

import Link from 'next/link';
import { usePathname, useRouter } from 'next/navigation';
import { useAuthStore } from '@/store/autoStore';

export default function AdminLayout({ children }: { children: React.ReactNode }) {
  const { role, hasHydrated, email, logout } = useAuthStore();
  const pathname = usePathname();
  const router = useRouter();

  if (!hasHydrated) {
    return (
      <div className="flex h-screen items-center justify-center text-slate-500">
        Đang kiểm tra phiên đăng nhập...
      </div>
    );
  }

  if (role !== 'ADMIN') {
    return (
      <div className="flex h-screen flex-col items-center justify-center gap-4 bg-slate-50 p-6 text-center">
        <p className="text-lg font-semibold text-red-600">
          Bạn không có quyền truy cập. Vui lòng đăng nhập bằng tài khoản System Admin.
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
    { href: '/admin', label: 'Dashboard & Settlement' },
    { href: '/admin/tenants', label: 'Quản lý Tenant' },
    { href: '/admin/audit-logs', label: 'Audit Logs' },
  ];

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
            <p className="text-xs text-slate-500 mt-3 truncate">Quản trị · {email}</p>
          </div>
          <nav className="portal-nav" aria-label="Điều hướng quản trị">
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
