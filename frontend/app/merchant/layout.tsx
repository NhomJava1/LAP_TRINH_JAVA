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

const navItems = [
  { href: '/merchant', label: 'Tổng quan', icon: LayoutDashboard, ownerOnly: false },
  { href: '/merchant/analytics', label: 'Phân tích & cảnh báo', icon: ChartNoAxesCombined, ownerOnly: false },
  { href: '/merchant/history', label: 'Lịch sử & số dư', icon: ReceiptText, ownerOnly: false },
  { href: '/merchant/transactions', label: 'Tạo giao dịch', icon: Activity, ownerOnly: true },
  { href: '/merchant/api-keys', label: 'Quản lý API key', icon: KeyRound, ownerOnly: true },
  { href: '/merchant/rule-config', label: 'Quy tắc & hạng', icon: SlidersHorizontal, ownerOnly: true },
  { href: '/merchant/campaigns', label: 'Chiến dịch', icon: BadgePercent, ownerOnly: true },
  { href: '/merchant/billing', label: 'Gói & thanh toán', icon: Wallet, ownerOnly: true },
  { href: '/merchant/audit', label: 'Bằng chứng kiểm toán', icon: ShieldCheck, ownerOnly: false },
  { href: '/merchant/offline', label: 'POS Offline', icon: WifiOff, ownerOnly: false },
  { href: '/merchant/settings', label: 'Cài đặt', icon: Settings2, ownerOnly: true },
];

export default function MerchantLayout({ children }: { children: React.ReactNode }) {
  const { role, hasHydrated, tenantStatus, email, logout } = useAuthStore();
  const pathname = usePathname();
  const router = useRouter();
  const [menuOpen, setMenuOpen] = useState(false);
  const menuRef = useRef<HTMLDivElement>(null);
  const menuButtonRef = useRef<HTMLButtonElement>(null);

  useEffect(() => {
    function handleClickOutside(event: MouseEvent) {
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
      }
    }
    if (menuOpen) {
      document.addEventListener('mousedown', handleClickOutside);
      document.addEventListener('keydown', handleKeyDown);
    }
    return () => {
      document.removeEventListener('mousedown', handleClickOutside);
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
    logout();
    router.push('/login');
  };
  const closeMenu = () => setMenuOpen(false);

  return (
    <div className="portal-shell">
      <div className="portal-workspace portal-workspace--flat">
        <header className="portal-topbar">
          <div className="topbar-left">
            <Link href="/" className="brand"><BrandMark /><span>OctaPoint</span></Link>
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
            <div className="portal-breadcrumb"><span>Doanh nghiệp</span><span className="breadcrumb-divider">/</span><strong>{currentTitle}</strong></div>
          </div>
          <div className="portal-user">
            <span className="user-avatar">{(email || 'M').slice(0, 1).toUpperCase()}</span>
            <span className="user-details"><strong>{email}</strong><small>{role === 'STAFF' ? 'Nhân viên' : 'Chủ doanh nghiệp'}</small></span>
            <div className={`sidebar-status ${accountStatus.className} status-${statusBadge}`} title={tenantStatus ? `Tenant status: ${tenantStatus}` : 'Tenant status unavailable'}>
              <span>{accountStatus.label}</span>
              <span className="status-dot" />
            </div>
          </div>
        </header>
        <div
          ref={menuRef}
          id="portal-nav-menu"
          className={`portal-nav-menu ${menuOpen ? 'open' : ''}`}
          role="menu"
          aria-label="Điều hướng doanh nghiệp"
        >
          <nav className="portal-nav-dropdown" aria-label="Điều hướng doanh nghiệp">
            {visibleItems.map((item) => {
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
            <button role="menuitem" type="button" className="portal-nav-logout" onClick={handleLogout}>
              <LogOut size={16} aria-hidden="true" /><span>Đăng xuất</span>
            </button>
          </nav>
        </div>
        {showStatusNotice && (
          <div role="status" className="portal-notice mx-auto mt-2 max-w-3xl rounded-xl border border-amber-200 bg-amber-50 p-3 text-xs text-amber-900">
            {tenantStatusNotice(tenantStatus)}
          </div>
        )}
        <Link href="/" className="portal-help-strip" aria-label="Về OctaPoint">
          <CircleHelp size={15} aria-hidden="true" />
          <span>OctaPoint</span>
        </Link>
        <main className="portal-main">{children}</main>
      </div>
    </div>
  );
}
