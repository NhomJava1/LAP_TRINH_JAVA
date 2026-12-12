'use client';

import { useState, useRef, useEffect } from 'react';
import Link from 'next/link';
import { usePathname, useRouter } from 'next/navigation';
import {
  Activity,
  BadgePercent,
  ChartNoAxesCombined,
  CircleHelp,
  KeyRound,
  LayoutDashboard,
  LogOut,
  Menu,
  ReceiptText,
  Settings2,
  ShieldCheck,
  SlidersHorizontal,
  Wallet,
  WifiOff,
  X,
} from 'lucide-react';
import { useAuthStore } from '@/store/autoStore';
import { tenantStatusBadge, tenantStatusLabel, tenantStatusNotice } from '@/features/auth/contracts.mjs';
import { BrandMark } from '@/components/BrandMark';

type NavGroup = 'daily' | 'store' | 'dev';

const navGroups: Array<{ id: NavGroup; label: string }> = [
  { id: 'daily', label: 'Vận hành hằng ngày' },
  { id: 'store', label: 'Quản lý cửa hàng' },
  { id: 'dev', label: 'Tích hợp & kỹ thuật' },
];

const navItems = [
  { href: '/merchant', label: 'Tổng quan', icon: LayoutDashboard, ownerOnly: false, group: 'daily' as NavGroup },
  { href: '/merchant/transactions', label: 'Tích & đổi điểm', icon: Activity, ownerOnly: true, group: 'daily' as NavGroup },
  { href: '/merchant/history', label: 'Lịch sử & số dư', icon: ReceiptText, ownerOnly: false, group: 'daily' as NavGroup },
  { href: '/merchant/campaigns', label: 'Chiến dịch khuyến mãi', icon: BadgePercent, ownerOnly: true, group: 'daily' as NavGroup },
  { href: '/merchant/analytics', label: 'Phân tích & cảnh báo', icon: ChartNoAxesCombined, ownerOnly: false, group: 'daily' as NavGroup },
  { href: '/merchant/rule-config', label: 'Quy tắc & hạng', icon: SlidersHorizontal, ownerOnly: true, group: 'store' as NavGroup },
  { href: '/merchant/rewards', label: 'Kho quà & QR Quầy', icon: BadgePercent, ownerOnly: false, group: 'store' as NavGroup },
  { href: '/merchant/billing', label: 'Gói & thanh toán', icon: Wallet, ownerOnly: true, group: 'store' as NavGroup },
  { href: '/merchant/settings', label: 'Cài đặt & nhân viên', icon: Settings2, ownerOnly: true, group: 'store' as NavGroup },
  { href: '/merchant/api-keys', label: 'API Key & tích hợp', icon: KeyRound, ownerOnly: true, group: 'dev' as NavGroup },
  { href: '/merchant/offline', label: 'POS ngoại tuyến', icon: WifiOff, ownerOnly: false, group: 'dev' as NavGroup },
  { href: '/merchant/audit', label: 'Bằng chứng kiểm toán', icon: ShieldCheck, ownerOnly: false, group: 'dev' as NavGroup },
];

export default function MerchantLayout({ children }: { children: React.ReactNode }) {
  const { role, hasHydrated, tenantStatus, email, logout } = useAuthStore();
  const pathname = usePathname();
  const router = useRouter();
  const [menuOpen, setMenuOpen] = useState(false);
  const [prevPathname, setPrevPathname] = useState(pathname);
  const menuRef = useRef<HTMLDivElement>(null);
  const menuButtonRef = useRef<HTMLButtonElement>(null);

  if (prevPathname !== pathname) {
    setPrevPathname(pathname);
    if (menuOpen) {
      setMenuOpen(false);
    }
  }

  useEffect(() => {
    function handlePointerDown(event: PointerEvent) {
      const target = event.target as Node | null;
      if (!target) return;
      if (
        menuRef.current &&
        !menuRef.current.contains(target) &&
        !menuButtonRef.current?.contains(target)
      ) {
        setMenuOpen(false);
      }
    }
    function handleKeyDown(event: KeyboardEvent) {
      if (event.key === 'Escape') {
        setMenuOpen(false);
        menuButtonRef.current?.focus();
      }
    }
    if (menuOpen) {
      document.addEventListener('pointerdown', handlePointerDown);
      document.addEventListener('keydown', handleKeyDown);
    }
    return () => {
      document.removeEventListener('pointerdown', handlePointerDown);
      document.removeEventListener('keydown', handleKeyDown);
    };
  }, [menuOpen]);

  if (!hasHydrated) {
    return <div className="portal-loading"><span className="loading-orbit" />Đang kiểm tra phiên đăng nhập...</div>;
  }

  if (role !== 'MERCHANT' && role !== 'STAFF') {
    return (
      <div className="portal-gate">
        <div className="portal-gate-card">
          <BrandMark />
          <h1>Đăng nhập để tiếp tục</h1>
          <p>Cổng doanh nghiệp dành cho tài khoản Merchant và Staff.</p>
          <Link href="/login" className="button button-primary">Đến trang đăng nhập</Link>
        </div>
      </div>
    );
  }

  const visibleItems = navItems.filter((item) => role === 'MERCHANT' || !item.ownerOnly);
  const currentTitle = visibleItems.find((item) => item.href === pathname)?.label ?? 'Không gian doanh nghiệp';
  const accountStatus =
    tenantStatus === 'APPROVED'
      ? { label: 'Online', className: 'is-approved' }
      : tenantStatus === 'PENDING'
        ? { label: 'Chờ duyệt', className: 'is-pending' }
        : { label: tenantStatusLabel(tenantStatus), className: 'is-inactive' };
  const statusBadge = tenantStatusBadge(tenantStatus);
  const showStatusNotice = role === 'MERCHANT' && tenantStatus !== 'APPROVED';
  const handleLogout = () => {
    setMenuOpen(false);
    logout();
    router.push('/login');
  };
  const closeMenu = () => setMenuOpen(false);

  return (
    <div className="portal-shell merchant-portal">
      <aside className="portal-sidebar" aria-label="Thanh điều hướng cửa hàng">
        <div>
          <Link href="/merchant" className="brand" aria-label="OctaPoint trang chủ">
            <BrandMark />
            <span>OctaPoint</span>
          </Link>
          <div className="workspace-card">
            <span className="workspace-avatar merchant-avatar">M</span>
            <span className="workspace-copy"><strong>Cửa hàng</strong><small>{email}</small></span>
            <span className="workspace-switch" aria-hidden="true">⌄</span>
          </div>
          <div className="sidebar-caption">Quản trị cửa hàng</div>
          <nav className="portal-nav" aria-label="Điều hướng cửa hàng">
            {visibleItems.map((item) => {
              const active = pathname === item.href;
              const Icon = item.icon;
              return (
                <Link
                  key={item.href}
                  href={item.href}
                  aria-current={active ? "page" : undefined}
                >
                  <Icon size={17} strokeWidth={1.8} aria-hidden="true" />
                  <span>{item.label}</span>
                </Link>
              );
            })}
          </nav>
        </div>
        <div className="sidebar-bottom">
          <div className={`sidebar-status ${accountStatus.className}`}>
            <span className="status-dot" />
            <span>{accountStatus.label}</span>
          </div>
          <button type="button" onClick={handleLogout} className="portal-logout">
            <LogOut size={16} aria-hidden="true" />
            <span>Đăng xuất</span>
          </button>
        </div>
      </aside>

      <div className="portal-workspace">
        <header className="portal-topbar">
          <div className="topbar-left">
            <div className="portal-topbar-menu-anchor">
              <button
                ref={menuButtonRef}
                type="button"
                className="topbar-menu-btn"
                aria-label="Mở menu điều hướng"
                aria-expanded={menuOpen}
                aria-haspopup="menu"
                aria-controls="portal-nav-menu"
                onClick={() => setMenuOpen((v) => !v)}
              >
                {menuOpen ? <X size={20} strokeWidth={2} aria-hidden="true" /> : <Menu size={20} strokeWidth={2} aria-hidden="true" />}
              </button>
              <div
                ref={menuRef}
                id="portal-nav-menu"
                className={`portal-nav-menu ${menuOpen ? 'open' : ''}`}
                hidden={!menuOpen}
                role="menu"
                aria-label="Điều hướng doanh nghiệp"
              >
                <nav className="portal-nav-dropdown" aria-label="Điều hướng doanh nghiệp">
                  {navGroups.map((group) => {
                    const groupItems = visibleItems.filter((item) => item.group === group.id);
                    if (groupItems.length === 0) return null;
                    return (
                      <div key={group.id} role="group" aria-label={group.label}>
                        <div className="px-3 pt-2.5 pb-1 text-[11px] font-semibold uppercase tracking-wider text-slate-400">
                          {group.label}
                        </div>
                        {groupItems.map((item) => {
                          const active = pathname === item.href;
                          const Icon = item.icon;
                          return (
                            <Link
                              key={item.href}
                              href={item.href}
                              role="menuitem"
                              aria-current={active ? 'page' : undefined}
                              onClick={closeMenu}
                            >
                              <Icon size={17} strokeWidth={1.8} aria-hidden="true" />
                              <span>{item.label}</span>
                            </Link>
                          );
                        })}
                      </div>
                    );
                  })}
                  <button role="menuitem" type="button" className="portal-nav-logout" onClick={handleLogout}>
                    <LogOut size={16} aria-hidden="true" /><span>Đăng xuất</span>
                  </button>
                </nav>
              </div>
            </div>
            <Link href="/" className="brand" aria-label="OctaPoint trang chủ">
              <BrandMark />
              <span>OctaPoint</span>
            </Link>
            <div className="portal-breadcrumb">
              <span>Doanh nghiệp</span>
              <span className="breadcrumb-divider">/</span>
              <strong>{currentTitle}</strong>
            </div>
          </div>
          <div className="portal-user">
            <span className="user-avatar">{(email || 'M').slice(0, 1).toUpperCase()}</span>
            <span className="user-details">
              <strong>{email}</strong>
              <small>{role === 'STAFF' ? 'Nhân viên' : 'Chủ doanh nghiệp'}</small>
            </span>
            <div
              className={`sidebar-status ${accountStatus.className} status-${statusBadge}`}
              title={tenantStatus ? `Tenant status: ${tenantStatus}` : 'Tenant status unavailable'}
            >
              <span className="status-dot" />
              <span>{accountStatus.label}</span>
            </div>
          </div>
        </header>
        {showStatusNotice && (
          <div className="portal-notice-wrap">
            <div role="status" className="portal-notice rounded-xl border border-amber-200 bg-amber-50 p-3 text-xs text-amber-900">
              {tenantStatusNotice(tenantStatus)}
            </div>
          </div>
        )}
        <main className="portal-main">{children}</main>
        <footer className="portal-footer">
          <span>OctaPoint Merchant Portal</span>
          <Link href="/" className="portal-footer-link">
            <CircleHelp size={15} aria-hidden="true" />
            <span>Về trang chủ OctaPoint</span>
          </Link>
        </footer>
      </div>
    </div>
  );
}
