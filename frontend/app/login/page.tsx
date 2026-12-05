'use client';

import { Suspense, useEffect, useState } from 'react';
import Link from 'next/link';
import { useRouter, useSearchParams } from 'next/navigation';
import { ApiError, apiFetch } from '@/lib/api';
import { useAuthStore } from '@/store/autoStore';

interface LoginResponse {
  token: string;
  role: 'MERCHANT' | 'ADMIN' | 'STAFF';
  email: string;
  name: string;
  tenantId: string | null;
  tenantName: string | null;
  tenantStatus: string | null;
}

interface OidcStatusResponse {
  provider?: string;
  configured?: boolean;
  googleConfigured?: boolean;
  enokiConfigured?: boolean;
  enokiNetwork?: string;
  providerStatus?: string;
}

interface OidcCallbackResponse extends Partial<LoginResponse> {
  onboardingRequired?: boolean;
  onboardingToken?: string;
  provider?: string;
  zkLoginAddress?: string | null;
}

const inFlightOidcCallbacks = new Map<string, Promise<OidcCallbackResponse>>();

export default function LoginPage() {
  return (
    <Suspense fallback={<div className="auth-page"><div className="text-sm text-slate-500">Đang tải...</div></div>}>
      <LoginContent />
    </Suspense>
  );
}

function LoginContent() {
  const [email, setEmail] = useState('');
  const [password, setPassword] = useState('');
  const [error, setError] = useState<string | null>(null);
  const [submitting, setSubmitting] = useState(false);
  const [oidcStatus, setOidcStatus] = useState<OidcStatusResponse | null>(null);
  const [oidcLoading, setOidcLoading] = useState(false);
  const router = useRouter();
  const searchParams = useSearchParams();
  const login = useAuthStore((state) => state.login);

  useEffect(() => {
    let active = true;
    apiFetch<OidcStatusResponse>('/api/portal/auth/oidc/status')
      .then((res) => {
        if (active) setOidcStatus(res);
      })
      .catch(() => {
        if (active) setOidcStatus({ provider: 'GOOGLE', configured: false });
      });
    return () => {
      active = false;
    };
  }, []);

  useEffect(() => {
    const code = searchParams.get('code');
    const state = searchParams.get('state');
    if (!code || !state) return;

    const callbackKey = `${state}:${code}`;
    let pendingPromise = inFlightOidcCallbacks.get(callbackKey);
    if (!pendingPromise) {
      pendingPromise = apiFetch<OidcCallbackResponse>('/api/portal/auth/oidc/callback', {
        method: 'POST',
        body: JSON.stringify({ code, state }),
      });
      inFlightOidcCallbacks.set(callbackKey, pendingPromise);
    }

    let active = true;
    pendingPromise
      .then((data) => {
        if (!active) return;
        if (data.onboardingRequired && data.onboardingToken) {
          if (typeof window !== 'undefined') {
            window.sessionStorage.setItem(
              'octapoint_google_onboarding',
              JSON.stringify({
                onboardingToken: data.onboardingToken,
                provider: data.provider ?? 'GOOGLE',
                email: data.email ?? '',
                name: data.name ?? '',
                zkLoginAddress: data.zkLoginAddress ?? null,
              }),
            );
          }
          router.replace('/onboarding/google');
          return;
        }
        if (!data.token || !data.role || !data.email) {
          setError('Phản hồi xác thực Google OIDC không hợp lệ.');
          return;
        }
        login(data.token, data.role, {
          email: data.email,
          name: data.name ?? data.email,
          tenantId: data.tenantId ?? null,
          tenantName: data.tenantName ?? null,
          tenantStatus: data.tenantStatus ?? null,
        });
        router.push(data.role === 'ADMIN' ? '/admin' : '/merchant');
      })
      .catch((err) => {
        inFlightOidcCallbacks.delete(callbackKey);
        if (active) {
          setError(err instanceof Error ? err.message : 'Xác thực OIDC / zkLogin thất bại.');
        }
      });

    return () => {
      active = false;
    };
  }, [searchParams, login, router]);

  const handleLogin = async (e: React.FormEvent) => {
    e.preventDefault();
    setError(null);
    setSubmitting(true);
    try {
      const data = await apiFetch<LoginResponse>('/api/portal/auth/login', {
        method: 'POST',
        body: JSON.stringify({ email, password }),
      });

      login(data.token, data.role, {
        email: data.email,
        name: data.name,
        tenantId: data.tenantId,
        tenantName: data.tenantName,
        tenantStatus: data.tenantStatus,
      });

      router.push(data.role === 'ADMIN' ? '/admin' : '/merchant');
    } catch (err) {
      if (err instanceof ApiError && err.status === 429) {
        setError('Quá nhiều lần thử đăng nhập. Vui lòng đợi vài phút rồi thử lại.');
      } else {
        setError(err instanceof Error ? err.message : 'Đăng nhập thất bại');
      }
    } finally {
      setSubmitting(false);
    }
  };

  const handleOidcStart = async () => {
    setError(null);
    setOidcLoading(true);
    try {
      const res = await apiFetch<{ authorizeUrl?: string; authUrl?: string }>('/api/portal/auth/oidc/start', {
        method: 'POST',
        body: JSON.stringify({ redirectUri: `${window.location.origin}/login` }),
      });
      const targetUrl = res.authorizeUrl ?? res.authUrl;
      if (targetUrl) {
        window.location.assign(targetUrl);
      } else {
        setError('Máy chủ không trả về URL chuyển hướng OIDC.');
        setOidcLoading(false);
      }
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Không thể khởi tạo phiên Google / Enoki zkLogin.');
      setOidcLoading(false);
    }
  };

  return (
    <div className="auth-page">
      <div className="w-full max-w-md bg-white border border-slate-200 rounded-md p-8">
        <div className="mb-6 text-center">
          <Link href="/" className="text-sm font-semibold text-teal-700 hover:underline">
            ← Về trang chủ OctaPoint
          </Link>
          <h1 className="text-2xl font-bold text-slate-900 mt-2">Đăng nhập Portal</h1>
          <p className="text-sm text-slate-500 mt-1">
            Sử dụng tài khoản Merchant hoặc System Admin
          </p>
        </div>

        {error && (
          <div className="mb-4 rounded-lg border border-red-200 bg-red-50 px-4 py-3 text-sm text-red-700">
            {error}
          </div>
        )}

        <form onSubmit={handleLogin} className="space-y-4">
          <div>
            <label className="block text-sm font-medium text-slate-700 mb-1">Email</label>
            <input
              type="email"
              value={email}
              onChange={(e) => setEmail(e.target.value)}
              placeholder="name@company.com"
              className="w-full px-3 py-2 border border-slate-300 rounded focus:outline-none focus:ring-2 focus:ring-teal-600"
              required
            />
          </div>
          <div>
            <label className="block text-sm font-medium text-slate-700 mb-1">Mật khẩu</label>
            <input
              type="password"
              value={password}
              onChange={(e) => setPassword(e.target.value)}
              placeholder="••••••••"
              className="w-full px-3 py-2 border border-slate-300 rounded focus:outline-none focus:ring-2 focus:ring-teal-600"
              required
            />
          </div>
          <button
            type="submit"
            disabled={submitting}
            className="w-full bg-teal-700 text-white py-2.5 rounded font-medium hover:bg-teal-800 disabled:opacity-60 transition"
          >
            {submitting ? 'Đang đăng nhập...' : 'Đăng nhập'}
          </button>
        </form>

        <div className="mt-4 pt-4 border-t border-slate-200">
          {(oidcStatus?.googleConfigured ?? oidcStatus?.configured) ? (
            <button
              type="button"
              onClick={handleOidcStart}
              disabled={oidcLoading}
              className="w-full border border-slate-300 bg-white text-slate-800 py-2 rounded font-medium text-sm hover:bg-slate-50 disabled:opacity-60"
            >
              {oidcLoading
                ? 'Đang chuyển hướng Google...'
                : `Đăng nhập bằng Google${oidcStatus?.enokiConfigured ? ' + Enoki zkLogin' : ''}`}
            </button>
          ) : (
            <p className="text-xs text-slate-500 text-center">
              Google OIDC / Enoki zkLogin chưa được cấu hình trên máy chủ (cần biến môi trường{' '}
              <code className="font-mono">APP_OIDC_GOOGLE_CLIENT_ID</code>).
            </p>
          )}
        </div>

        <div className="mt-5 rounded-lg bg-slate-50 border border-slate-200 p-3 text-xs text-slate-600 space-y-1">
          <div className="font-semibold text-slate-700">Tài khoản Admin mặc định (Demo):</div>
          <div>Email: <code className="font-mono text-slate-900">admin@octapoint.io</code></div>
          <div>Mật khẩu: <code className="font-mono text-slate-900">admin123</code></div>
        </div>

        <p className="text-center text-sm text-slate-600 mt-5">
          Chưa có tài khoản Merchant?{' '}
          <Link href="/register" className="text-teal-700 font-medium hover:underline">
            Đăng ký ngay
          </Link>
        </p>
      </div>
    </div>
  );
}
