'use client';

import { useEffect, useState } from 'react';
import Link from 'next/link';
import { useRouter } from 'next/navigation';
import { ApiError, apiFetch } from '@/lib/api';
import { useAuthStore } from '@/store/autoStore';
import { BrandMark } from '@/components/BrandMark';

interface PendingGoogleOnboarding {
  onboardingToken: string;
  provider?: string;
  email: string;
  name?: string;
  zkLoginAddress?: string | null;
}

interface LoginResponse {
  token: string;
  role: 'MERCHANT' | 'ADMIN' | 'STAFF';
  email: string;
  name: string;
  tenantId: string | null;
  tenantName: string | null;
  tenantStatus: string | null;
}

const STORAGE_KEY = 'octapoint_google_onboarding';

export default function GoogleOnboardingPage() {
  const router = useRouter();
  const login = useAuthStore((state) => state.login);

  const [pending, setPending] = useState<PendingGoogleOnboarding | null>(null);
  const [loaded, setLoaded] = useState(false);
  const [businessName, setBusinessName] = useState('');
  const [ownerName, setOwnerName] = useState('');
  const [phone, setPhone] = useState('');
  const [submitting, setSubmitting] = useState(false);
  const [error, setError] = useState<string | null>(null);

  useEffect(() => {
    const timer = window.setTimeout(() => {
      try {
        const raw = window.sessionStorage.getItem(STORAGE_KEY);
        if (raw) {
          const parsed = JSON.parse(raw) as PendingGoogleOnboarding;
          if (parsed?.onboardingToken) {
            setPending(parsed);
            if (parsed.name) setOwnerName(parsed.name);
          }
        }
      } catch {
        setPending(null);
      } finally {
        setLoaded(true);
      }
    }, 0);
    return () => window.clearTimeout(timer);
  }, []);

  const handleSubmit = async (e: React.FormEvent) => {
    e.preventDefault();
    if (!pending?.onboardingToken) return;

    setError(null);
    setSubmitting(true);
    try {
      const data = await apiFetch<LoginResponse>('/api/portal/auth/oidc/complete-onboarding', {
        method: 'POST',
        body: JSON.stringify({
          onboardingToken: pending.onboardingToken,
          businessName: businessName.trim(),
          ownerName: ownerName.trim() || undefined,
          phone: phone.trim() || undefined,
        }),
      });
      window.sessionStorage.removeItem(STORAGE_KEY);
      login(data.token, data.role, {
        email: data.email,
        name: data.name,
        tenantId: data.tenantId,
        tenantName: data.tenantName,
        tenantStatus: data.tenantStatus,
      });
      router.replace(data.role === 'ADMIN' ? '/admin' : '/merchant');
    } catch (err) {
      if (err instanceof ApiError && err.code === 'EXPIRED_ONBOARDING_TOKEN') {
        window.sessionStorage.removeItem(STORAGE_KEY);
        setError('Phiên xác thực Google đã hết hạn. Vui lòng quay lại trang đăng nhập để thử lại.');
      } else {
        setError(err instanceof Error ? err.message : 'Hoàn tất đăng ký doanh nghiệp thất bại.');
      }
    } finally {
      setSubmitting(false);
    }
  };

  if (!loaded) {
    return (
      <div className="auth-page">
        <div className="text-sm text-slate-500">Đang kiểm tra thông tin Google OIDC...</div>
      </div>
    );
  }

  if (!pending) {
    return (
      <div className="auth-page">
        <div className="w-full max-w-md rounded-2xl border border-slate-200 bg-white p-8 shadow-sm text-center space-y-4">
          <div className="flex justify-center">
            <BrandMark />
          </div>
          <h1 className="text-xl font-bold text-slate-900">Phiên Google OIDC không tồn tại</h1>
          <p className="text-sm text-slate-600">
            Phiên khởi tạo doanh nghiệp qua Google đã hết hạn hoặc chưa được bắt đầu. Vui lòng đăng nhập lại bằng Google.
          </p>
          <Link
            href="/login"
            className="inline-flex w-full items-center justify-center rounded-xl bg-teal-700 px-4 py-2.5 text-sm font-semibold text-white hover:bg-teal-800"
          >
            Quay lại trang đăng nhập
          </Link>
        </div>
      </div>
    );
  }

  return (
    <div className="auth-page">
      <div className="w-full max-w-lg rounded-2xl border border-teal-200/80 bg-white shadow-sm overflow-hidden">
        <div className="border-b border-teal-100 bg-gradient-to-br from-teal-50/90 via-emerald-50/40 to-white px-6 py-5 flex items-center justify-between gap-4">
          <div>
            <div className="flex items-center gap-2.5">
              <BrandMark />
              <span className="text-sm font-semibold text-teal-800">OctaPoint Onboarding</span>
            </div>
            <h1 className="mt-3 text-xl font-bold text-slate-900">Thiết lập hồ sơ Doanh nghiệp</h1>
            <p className="mt-1 text-xs leading-5 text-slate-600">
              Tài khoản Google đã được xác thực thành công. Nhập thông tin doanh nghiệp để hoàn tất khởi tạo Tenant.
            </p>
          </div>
        </div>

        <div className="p-6 space-y-5">
          <div className="rounded-xl border border-emerald-200 bg-emerald-50/70 p-3.5 text-xs space-y-1.5">
            <div className="font-semibold text-emerald-900">Danh tính Google + Enoki zkLogin đã xác minh</div>
            <div className="text-emerald-800">
              Email: <span className="font-mono font-medium">{pending.email || '—'}</span>
            </div>
            {pending.zkLoginAddress && (
              <div className="text-emerald-800 break-all">
                Địa chỉ Sui zkLogin: <span className="font-mono">{pending.zkLoginAddress}</span>
              </div>
            )}
          </div>

          {error && (
            <div role="alert" className="rounded-lg border border-red-200 bg-red-50 px-3.5 py-2.5 text-sm text-red-700">
              {error}
            </div>
          )}

          <form onSubmit={handleSubmit} className="space-y-4">
            <div>
              <label className="block text-xs font-semibold text-slate-700 mb-1.5">
                Tên doanh nghiệp / Thương hiệu <span className="text-red-600">*</span>
              </label>
              <input
                type="text"
                required
                maxLength={160}
                value={businessName}
                onChange={(e) => setBusinessName(e.target.value)}
                placeholder="Ví dụ: Highlands Coffee Vietnam"
                className="w-full rounded-lg border border-slate-300 px-3 py-2 text-sm text-slate-900 focus:border-teal-700 focus:outline-none focus:ring-2 focus:ring-teal-700/20"
              />
            </div>

            <div>
              <label className="block text-xs font-semibold text-slate-700 mb-1.5">
                Tên người đại diện
              </label>
              <input
                type="text"
                maxLength={120}
                value={ownerName}
                onChange={(e) => setOwnerName(e.target.value)}
                placeholder="Ví dụ: Nguyễn Minh Hoàng"
                className="w-full rounded-lg border border-slate-300 px-3 py-2 text-sm text-slate-900 focus:border-teal-700 focus:outline-none focus:ring-2 focus:ring-teal-700/20"
              />
            </div>

            <div>
              <label className="block text-xs font-semibold text-slate-700 mb-1.5">
                Số điện thoại liên hệ
              </label>
              <input
                type="tel"
                maxLength={32}
                value={phone}
                onChange={(e) => setPhone(e.target.value)}
                placeholder="0901234567"
                className="w-full rounded-lg border border-slate-300 px-3 py-2 text-sm text-slate-900 focus:border-teal-700 focus:outline-none focus:ring-2 focus:ring-teal-700/20"
              />
            </div>

            <div className="pt-2 flex flex-col gap-2.5">
              <button
                type="submit"
                disabled={submitting}
                className="w-full rounded-xl bg-teal-700 px-4 py-2.5 text-sm font-semibold text-white hover:bg-teal-800 disabled:opacity-60"
              >
                {submitting ? 'Đang khởi tạo doanh nghiệp...' : 'Hoàn tất & Vào Portal'}
              </button>
              <Link
                href="/login"
                className="inline-flex w-full items-center justify-center rounded-xl border border-slate-300 px-4 py-2.5 text-sm font-medium text-slate-700 hover:bg-slate-50"
              >
                Hủy
              </Link>
            </div>
          </form>
        </div>
      </div>
    </div>
  );
}
