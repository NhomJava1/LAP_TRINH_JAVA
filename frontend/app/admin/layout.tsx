'use client';

import { useEffect, useRef, useState } from 'react';
import Link from 'next/link';
import { usePathname, useRouter } from 'next/navigation';
import {
  Activity,
  AlertTriangle,
  Building2,
  ChartNoAxesCombined,
  CreditCard,
  Layers,
  LayoutDashboard,
  Link2,
  LogOut,
  Menu,
  RefreshCw,
  ScrollText,
  Server,
  X,
} from 'lucide-react';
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
  const [drawerOpen, setDrawerOpen] = useState(false);
  const [prevPathname, setPrevPathname] = useState(pathname);
  const drawerButtonRef = useRef<HTMLButtonElement>(null);

  if (prevPathname !== pathname) {
    setPrevPathname(pathname);
    if (drawerOpen) {
      setDrawerOpen(false);
    }
  }

  useEffect(() => {
    const mediaQuery = window.matchMedia('(min-width: 1024px)');
    const handleMediaChange = (event: MediaQueryListEvent) => {
      if (event.matches) {
        setDrawerOpen(false);
      }
    };
    mediaQuery.addEventListener('change', handleMediaChange);
    return () => mediaQuery.removeEventListener('change', handleMediaChange);
  }, []);

  useEffect(() => {
    if (!drawerOpen) return;
    const handleKeyDown = (event: KeyboardEvent) => {
      if (event.key === 'Escape') {
        setDrawerOpen(false);
        drawerButtonRef.current?.focus();
      }
    };
    document.addEventListener('keydown', handleKeyDown);
    return () => document.removeEventListener('keydown', handleKeyDown);
  }, [drawerOpen]);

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
    setDrawerOpen(false);
    logout();
    router.push('/login');
  };
  const closeDrawer = () => setDrawerOpen(false);

  const renderSidebarBody = (onNavigate?: () => void) => (
    <>
      <div>
        <div className="admin-drawer-header">
          <Link href="/admin" className="brand" onClick={onNavigate}>
            <BrandMark />
            <span>OctaPoint</span>
          </Link>
          {onNavigate && (
            <button
              type="button"
              className="topbar-menu-btn"
              aria-label="Đóng menu quản trị"
              onClick={onNavigate}
            >
              <X size={18} strokeWidth={2} aria-hidden="true" />
            </button>
          )}
        </div>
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
              <Link
                key={item.href}
                href={item.href}
                aria-current={active ? 'page' : undefined}
                onClick={onNavigate}
              >
                <Icon size={17} strokeWidth={1.8} aria-hidden="true" />
                <span>{item.label}</span>
              </Link>
            );
          })}
        </nav>
      </div>
      <div className="sidebar-bottom">
        <button type="button" onClick={handleLogout} className="portal-logout">
          <LogOut size={16} aria-hidden="true" />
          <span>Đăng xuất</span>
        </button>
      </div>
    </>
  );

  return (
    <div className="portal-shell admin-portal">
      <aside className="portal-sidebar" aria-label="Thanh điều hướng quản trị">
        {renderSidebarBody()}
      </aside>

      <div
        id="admin-nav-drawer"
        className={`admin-drawer ${drawerOpen ? 'open' : ''}`}
        hidden={!drawerOpen}
      >
        <div className="admin-drawer-backdrop" onClick={closeDrawer} aria-hidden="true" />
        <aside
          className="admin-drawer-panel"
          role="dialog"
          aria-modal="true"
          aria-label="Điều hướng quản trị"
        >
          {renderSidebarBody(closeDrawer)}
        </aside>
      </div>

      <div className="portal-workspace">
        <header className="portal-topbar">
          <div className="topbar-left">
            <button
              ref={drawerButtonRef}
              type="button"
              className="topbar-menu-btn admin-mobile-toggle"
              aria-label="Mở menu quản trị"
              aria-expanded={drawerOpen}
              aria-controls="admin-nav-drawer"
              onClick={() => setDrawerOpen((v) => !v)}
            >
              {drawerOpen ? <X size={20} strokeWidth={2} aria-hidden="true" /> : <Menu size={20} strokeWidth={2} aria-hidden="true" />}
            </button>
            <Link href="/" className="brand admin-topbar-brand" aria-label="OctaPoint trang chủ">
              <BrandMark />
              <span>OctaPoint</span>
            </Link>
            <div className="portal-breadcrumb">
              <span>Quản trị</span>
              <span className="breadcrumb-divider">/</span>
              <strong>{currentTitle}</strong>
            </div>
          </div>
          <div className="portal-user">
            <span className="user-avatar admin-user-avatar">A</span>
            <span className="user-details">
              <strong>{email}</strong>
              <small>Quản trị viên</small>
            </span>
          </div>
        </header>
        <main className="portal-main">{children}</main>
      </div>
    </div>
  );
}
