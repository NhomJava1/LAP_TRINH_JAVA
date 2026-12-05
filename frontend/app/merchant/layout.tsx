'use client';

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
  ReceiptText,
  Settings2,
  ShieldCheck,
  SlidersHorizontal,
  Wallet,
  WifiOff,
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
  const { role, hasHydrated, tenantName, tenantStatus, email, logout } = useAuthStore();
  const pathname = usePathname();
  const router = useRouter();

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

  return (
    <div className="portal-shell">
      <aside className="portal-sidebar">
        <div>
          <Link href="/" className="brand"><BrandMark /><span>OctaPoint</span></Link>
          <div className="workspace-card">
            <span className="workspace-avatar">{(tenantName || email || 'O').slice(0, 1).toUpperCase()}</span>
            <span className="workspace-copy"><strong>{tenantName || 'Doanh nghiệp'}</strong><small>{email}</small></span>
            <span className="workspace-switch" aria-hidden="true"></span>
          </div>
          <div className="sidebar-caption">Không gian làm việc</div>
          <nav className="portal-nav" aria-label="Điều hướng doanh nghiệp">
            {visibleItems.map((item) => {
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
          {role === 'STAFF' && <p className="staff-note">Nhân viên · Chỉ xem</p>}
          <button onClick={handleLogout} className="portal-logout"><LogOut size={16} /><span>Đăng xuất</span></button>
        </div>
      </aside>
      <div className="portal-workspace">
        <header className="portal-topbar">
          <div className="portal-breadcrumb"><span>Doanh nghiệp</span><span className="breadcrumb-divider">/</span><strong>{currentTitle}</strong></div>
          <div className="portal-user">
            <span className="user-avatar">{(email || 'M').slice(0, 1).toUpperCase()}</span>
            <span className="user-details"><strong>{email}</strong><small>{role === 'STAFF' ? 'Nhân viên' : 'Chủ doanh nghiệp'}</small></span>
            <div className={`sidebar-status ${accountStatus.className} status-${statusBadge}`} title={tenantStatus ? `Tenant status: ${tenantStatus}` : 'Tenant status unavailable'}>
              <span>{accountStatus.label}</span>
              <span className="status-dot" />
            </div>
          </div>
        </header>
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
