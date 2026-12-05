'use client';

import Link from 'next/link';
import { usePathname, useRouter } from 'next/navigation';
import { Activity, AlertTriangle, Building2, ChartNoAxesCombined, CreditCard, Layers, LayoutDashboard, Link2, LogOut, RefreshCw, ScrollText, Server } from 'lucide-react';
import { useAuthStore } from '@/store/autoStore';
import { BrandMark } from '@/components/BrandMark';

const navItems = [
  { href: '/admin', label: 'Vận hành hệ thống', icon: LayoutDashboard },
  { href: '/admin/tenants', label: 'Doanh nghiệp', icon: Building2 },
  { href: '/admin/settlements', label: 'Settlement', icon: Activity },
  { href: '/admin/reconciliation', label: 'Đối soát', icon: RefreshCw },
  { href: '/admin/anchors', label: 'Ledger anchors', icon: Link2 },
  { href: '/admin/anomalies', label: 'Cảnh báo', icon: AlertTriangle },
  { href: '/admin/analytics', label: 'Analytics & cảnh báo', icon: ChartNoAxesCombined },
  { href: '/admin/monitoring', label: 'Giám sát & Enoki', icon: Server },
  { href: '/admin/billing', label: 'Doanh thu Stripe', icon: CreditCard },
  { href: '/admin/modules', label: 'Modules & RBAC', icon: Layers },
  { href: '/admin/audit-logs', label: 'Nhật ký kiểm toán', icon: ScrollText },
];

export default function AdminLayout({ children }: { children: React.ReactNode }) {
  const { role, hasHydrated, email, logout } = useAuthStore();
  const pathname = usePathname();
  const router = useRouter();

  if (!hasHydrated) {
    return <div className="portal-loading"><span className="loading-orbit" />Đang kiểm tra phiên đăng nhập...</div>;
  }

  if (role !== 'ADMIN') {
    return (
      <div className="portal-gate">
        <div className="portal-gate-card">
          <BrandMark />
          <h1>Khu vực quản trị</h1>
          <p>Đăng nhập bằng tài khoản quản trị hệ thống để tiếp tục.</p>
          <Link href="/login" className="button button-primary">Đến trang đăng nhập</Link>
        </div>
      </div>
    );
  }

  const currentTitle = navItems.find((item) => item.href === pathname)?.label ?? 'Quản trị hệ thống';
  const handleLogout = () => {
    logout();
    router.push('/login');
  };

  return (
    <div className="portal-shell admin-portal">
      <aside className="portal-sidebar">
        <div>
          <Link href="/" className="brand"><BrandMark /><span>OctaPoint</span></Link>
          <div className="workspace-card">
            <span className="workspace-avatar admin-avatar">A</span>
            <span className="workspace-copy"><strong>Điều hành</strong><small>Hệ thống OctaPoint</small></span>
            <span className="workspace-switch" aria-hidden="true">⌄</span>
          </div>
          <div className="sidebar-caption">Quản trị nền tảng</div>
          <nav className="portal-nav" aria-label="Điều hướng quản trị">
            {navItems.map((item) => {
              const active = pathname === item.href;
              const Icon = item.icon;
              return (
                <Link key={item.href} href={item.href} aria-current={active ? 'page' : undefined}>
                  <Icon size={17} strokeWidth={1.8} aria-hidden="true" />
                  <span>{item.label}</span>
                </Link>
              );
            })}
          </nav>
        </div>
        <div className="sidebar-bottom">
          <button onClick={handleLogout} className="portal-logout"><LogOut size={16} /><span>Đăng xuất</span></button>
        </div>
      </aside>
      <div className="portal-workspace">
        <header className="portal-topbar">
          <div className="portal-breadcrumb"><span>Quản trị</span><span className="breadcrumb-divider">/</span><strong>{currentTitle}</strong></div>
          <div className="portal-user">
            <span className="user-avatar admin-user-avatar">A</span>
            <span className="user-details"><strong>{email}</strong><small>Quản trị viên</small></span>
          </div>
        </header>
        <main className="portal-main">{children}</main>
      </div>
    </div>
  );
}
