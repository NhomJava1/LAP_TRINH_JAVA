'use client';

import { AlertCircle, Sparkles } from 'lucide-react';
import { formatCountdown, formatPhoneDisplay } from '@/features/customer/contracts.mjs';
import type { AuthState } from './types';

export type CustomerAuthGateProps = {
  auth: AuthState;
  brandColor: string;
  brandContrastText: string;
  onPhoneChange: (value: string) => void;
  onOtpChange: (value: string) => void;
  onDisplayNameChange: (value: string) => void;
  onRequestOtp: (event?: { preventDefault: () => void }) => Promise<void>;
  onVerifyOtp: (event: { preventDefault: () => void }) => Promise<void>;
  onBackToPhone: () => void;
};

export function CustomerAuthGate({
  auth,
  brandColor,
  brandContrastText,
  onPhoneChange,
  onOtpChange,
  onDisplayNameChange,
  onRequestOtp,
  onVerifyOtp,
  onBackToPhone,
}: CustomerAuthGateProps) {
  const {
    authStep, phoneInput, normalizedPhone, otpInput, displayNameInput, devOtp,
    resendCooldown, authBusy, authError,
  } = auth;

  return (
    <section className="mt-4 rounded-3xl border border-slate-200/80 bg-white p-5 shadow-xs">
      <div className="mb-4">
        <h2 className="text-lg font-bold text-slate-900">
          {authStep === 'phone' ? 'Đăng nhập hội viên' : 'Nhập mã xác thực OTP'}
        </h2>
        <p className="mt-1 text-sm text-slate-600">
          {authStep === 'phone'
            ? 'Dùng số điện thoại Việt Nam để xem điểm, xuất mã QR và đổi ưu đãi.'
            : `Mã xác thực 6 chữ số đã được gửi tới ${formatPhoneDisplay(normalizedPhone)}.`}
        </p>
      </div>

      {authError && (
        <div
          role="alert"
          className="mb-4 flex items-start gap-2.5 rounded-2xl border border-rose-200 bg-rose-50 px-3.5 py-3 text-sm text-rose-800"
        >
          <AlertCircle className="mt-0.5 h-4 w-4 shrink-0 text-rose-600" />
          <span className="min-w-0 flex-1 break-words">{authError}</span>
        </div>
      )}

      {authStep === 'phone' ? (
        <form onSubmit={onRequestOtp} className="space-y-4">
          <div>
            <label htmlFor="customer-phone" className="mb-1.5 block text-sm font-medium text-slate-700">
              Số điện thoại
            </label>
            <input
              id="customer-phone"
              type="tel"
              inputMode="tel"
              autoComplete="tel"
              placeholder="0912 345 678"
              value={phoneInput}
              onChange={(e) => onPhoneChange(e.target.value)}
              className="h-12 w-full rounded-2xl border border-slate-200 bg-slate-50 px-4 text-base text-slate-900 outline-none transition focus:border-slate-400 focus:bg-white"
              required
            />
          </div>

          <button
            type="submit"
            disabled={authBusy}
            className="flex h-12 w-full items-center justify-center gap-2 rounded-2xl px-4 text-sm font-semibold shadow-xs transition disabled:opacity-60"
            style={{ backgroundColor: brandColor, color: brandContrastText }}
          >
            {authBusy ? 'Đang gửi mã OTP...' : 'Nhận mã xác thực OTP'}
          </button>
        </form>
      ) : (
        <form onSubmit={onVerifyOtp} className="space-y-4">
          {devOtp && (
            <button
              type="button"
              onClick={() => onOtpChange(devOtp)}
              className="flex w-full items-center justify-between gap-2 rounded-2xl border border-emerald-200 bg-emerald-50 px-3.5 py-2.5 text-left text-xs font-medium text-emerald-900 transition hover:bg-emerald-100"
            >
              <span className="flex items-center gap-1.5">
                <Sparkles className="h-4 w-4 shrink-0 text-emerald-600" />
                <span>
                  Mã OTP thử nghiệm: <strong className="font-mono text-sm">{devOtp}</strong>
                </span>
              </span>
              <span className="shrink-0 rounded-lg bg-emerald-600 px-2 py-1 text-[11px] font-semibold text-white">
                Điền nhanh
              </span>
            </button>
          )}

          <div>
            <div className="mb-1.5 flex items-center justify-between gap-2">
              <label htmlFor="customer-otp" className="text-sm font-medium text-slate-700">
                Mã OTP (6 số)
              </label>
              <button
                type="button"
                onClick={onBackToPhone}
                className="text-xs font-medium text-slate-500 underline hover:text-slate-800"
              >
                Đổi số điện thoại
              </button>
            </div>
            <input
              id="customer-otp"
              type="text"
              inputMode="numeric"
              autoComplete="one-time-code"
              maxLength={6}
              placeholder="••••••"
              value={otpInput}
              onChange={(e) => onOtpChange(e.target.value.replace(/\D/g, '').slice(0, 6))}
              className="h-12 w-full rounded-2xl border border-slate-200 bg-slate-50 px-4 text-center font-mono text-xl font-bold tracking-[0.35em] text-slate-900 outline-none transition focus:border-slate-400 focus:bg-white"
              required
            />
          </div>

          <div>
            <label htmlFor="customer-display-name" className="mb-1.5 block text-sm font-medium text-slate-700">
              Tên hiển thị (không bắt buộc)
            </label>
            <input
              id="customer-display-name"
              type="text"
              maxLength={60}
              placeholder="Ví dụ: Minh Anh"
              value={displayNameInput}
              onChange={(e) => onDisplayNameChange(e.target.value)}
              className="h-11 w-full rounded-2xl border border-slate-200 bg-slate-50 px-4 text-sm text-slate-900 outline-none transition focus:border-slate-400 focus:bg-white"
            />
          </div>

          <button
            type="submit"
            disabled={authBusy}
            className="flex h-12 w-full items-center justify-center gap-2 rounded-2xl px-4 text-sm font-semibold shadow-xs transition disabled:opacity-60"
            style={{ backgroundColor: brandColor, color: brandContrastText }}
          >
            {authBusy ? 'Đang xác thực...' : 'Đăng nhập'}
          </button>

          <div className="flex items-center justify-center pt-1">
            <button
              type="button"
              disabled={resendCooldown > 0 || authBusy}
              onClick={() => void onRequestOtp()}
              className="text-xs font-semibold text-slate-600 disabled:text-slate-400"
            >
              {resendCooldown > 0
                ? `Gửi lại mã sau ${formatCountdown(resendCooldown)}`
                : 'Gửi lại mã OTP'}
            </button>
          </div>
        </form>
      )}
    </section>
  );
}
