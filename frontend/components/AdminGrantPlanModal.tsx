'use client';

import { useState } from 'react';
import { ApiError, apiFetch } from '@/lib/api';
import { ALLOWED_SUBSCRIPTION_PLANS, buildGrantPlanRequest } from '@/features/admin/contracts.mjs';

export interface AdminGrantPlanTarget {
  id: string;
  name: string;
  currentPlan: string;
}

interface GrantPlanApiResponse {
  id: string;
  subscriptionPlan: string;
  subscriptionStatus: string;
}

interface AdminGrantPlanModalProps {
  tenant: AdminGrantPlanTarget | null;
  onClose: () => void;
  onSuccess: (result: { tenantId: string; plan: string; subscriptionStatus: string }) => void;
}

const PLAN_DESCRIPTIONS: Record<string, string> = {
  STARTER: 'Off-chain (0 gas Sui)',
  GROWTH: 'Bật đồng bộ On-chain Sui Settlement',
  ENTERPRISE: 'On-chain Sui Settlement & quy mô doanh nghiệp',
};

export default function AdminGrantPlanModal({ tenant, onClose, onSuccess }: AdminGrantPlanModalProps) {
  const normalizedCurrent = ALLOWED_SUBSCRIPTION_PLANS.includes((tenant?.currentPlan ?? '').toUpperCase())
    ? (tenant?.currentPlan ?? 'STARTER').toUpperCase()
    : 'STARTER';
  const [selectedPlan, setSelectedPlan] = useState<string>(normalizedCurrent);
  const [reason, setReason] = useState('');
  const [submitting, setSubmitting] = useState(false);
  const [error, setError] = useState<string | null>(null);

  if (!tenant) {
    return null;
  }

  const isDowngradingToStarter =
    selectedPlan === 'STARTER' && (normalizedCurrent === 'GROWTH' || normalizedCurrent === 'ENTERPRISE');

  const handleSubmit = async (e: React.FormEvent) => {
    e.preventDefault();
    setError(null);

    let payload: { plan: string; reason?: string };
    try {
      payload = buildGrantPlanRequest({ plan: selectedPlan, reason });
    } catch (validationErr) {
      setError(validationErr instanceof Error ? validationErr.message : 'Dữ liệu cấp gói không hợp lệ.');
      return;
    }

    setSubmitting(true);
    try {
      const res = await apiFetch<GrantPlanApiResponse>(`/api/admin/tenants/${tenant.id}/plan`, {
        method: 'PATCH',
        body: JSON.stringify(payload),
      });
      onSuccess({
        tenantId: res.id,
        plan: res.subscriptionPlan ?? payload.plan,
        subscriptionStatus: res.subscriptionStatus ?? 'ADMIN_GRANTED',
      });
    } catch (err) {
      const errorCode = err instanceof ApiError
        ? (err.code || (err.details as { error?: string } | null)?.error)
        : null;
      if (errorCode === 'ONCHAIN_ACCOUNTS_EXIST') {
        setError('Không thể hạ xuống STARTER vì Merchant đã phát sinh tài khoản hoặc giao dịch on-chain trên Sui.');
      } else {
        setError(err instanceof Error ? err.message : 'Không thể cấp gói cước cho Merchant.');
      }
    } finally {
      setSubmitting(false);
    }
  };

  return (
    <div
      className="fixed inset-0 z-50 flex items-center justify-center bg-slate-900/50 p-4"
      role="dialog"
      aria-modal="true"
      aria-labelledby="admin-grant-plan-title"
    >
      <div className="w-full max-w-lg rounded-xl border border-slate-200 bg-white p-5 shadow-xl sm:p-6">
        <div className="flex items-start justify-between gap-3">
          <div className="min-w-0">
            <h2 id="admin-grant-plan-title" className="text-lg font-semibold text-slate-900">
              Cấp / thay đổi gói cước
            </h2>
            <p className="mt-1 text-sm text-slate-600 break-words">
              Merchant: <strong>{tenant.name}</strong>{' '}
              <span className="font-mono text-xs text-slate-500">({tenant.id})</span>
            </p>
            <p className="mt-0.5 text-xs text-slate-500">
              Gói hiện tại: <strong className="text-slate-800">{normalizedCurrent}</strong>
            </p>
          </div>
          <button
            type="button"
            onClick={onClose}
            disabled={submitting}
            className="rounded-lg border border-slate-200 px-2.5 py-1 text-xs font-medium text-slate-600 hover:bg-slate-50 disabled:opacity-50"
          >
            Đóng
          </button>
        </div>

        <form onSubmit={handleSubmit} className="mt-4 space-y-4">
          <fieldset className="space-y-2">
            <legend className="text-xs font-semibold uppercase tracking-wide text-slate-600">
              Chọn gói áp dụng
            </legend>
            <div className="space-y-2">
              {ALLOWED_SUBSCRIPTION_PLANS.map((plan) => {
                const checked = selectedPlan === plan;
                return (
                  <label
                    key={plan}
                    className={`flex cursor-pointer items-start gap-3 rounded-lg border p-3 text-sm transition ${
                      checked
                        ? 'border-teal-600 bg-teal-50/70'
                        : 'border-slate-200 bg-white hover:border-slate-300'
                    }`}
                  >
                    <input
                      type="radio"
                      name="admin-grant-plan"
                      value={plan}
                      checked={checked}
                      onChange={() => setSelectedPlan(plan)}
                      className="mt-0.5"
                    />
                    <div className="min-w-0">
                      <div className="font-semibold text-slate-900">
                        {plan}
                        {plan === normalizedCurrent && (
                          <span className="ml-2 rounded bg-slate-100 px-1.5 py-0.5 text-[11px] font-medium text-slate-600">
                            Hiện tại
                          </span>
                        )}
                      </div>
                      <div className="text-xs text-slate-600">{PLAN_DESCRIPTIONS[plan]}</div>
                    </div>
                  </label>
                );
              })}
            </div>
          </fieldset>

          {isDowngradingToStarter && (
            <div className="rounded-lg border border-amber-200 bg-amber-50 p-3 text-xs text-amber-900">
              Lưu ý: Nếu Merchant này đã có tài khoản điểm hoặc giao dịch đã settle on-chain trên Sui, hệ thống sẽ chặn hạ về STARTER (`ONCHAIN_ACCOUNTS_EXIST`).
            </div>
          )}

          <div>
            <label htmlFor="admin-grant-plan-reason" className="block text-xs font-medium text-slate-700">
              Lý do cấp gói (tùy chọn, lưu Audit Log)
            </label>
            <textarea
              id="admin-grant-plan-reason"
              rows={2}
              maxLength={300}
              value={reason}
              onChange={(e) => setReason(e.target.value)}
              placeholder="Ví dụ: Cấp gói pilot cho cửa hàng đối tác..."
              className="mt-1 w-full rounded-lg border border-slate-300 px-3 py-2 text-sm focus:border-teal-600 focus:outline-none"
            />
          </div>

          {error && (
            <div role="alert" className="rounded-lg border border-red-200 bg-red-50 p-3 text-xs text-red-700">
              {error}
            </div>
          )}

          <div className="flex flex-wrap items-center justify-end gap-2 pt-1">
            <button
              type="button"
              onClick={onClose}
              disabled={submitting}
              className="rounded-lg border border-slate-300 bg-white px-4 py-2 text-sm font-medium text-slate-700 hover:bg-slate-50 disabled:opacity-50"
            >
              Hủy
            </button>
            <button
              type="submit"
              disabled={submitting}
              className="rounded-lg bg-teal-700 px-4 py-2 text-sm font-semibold text-white hover:bg-teal-800 disabled:opacity-60"
            >
              {submitting ? 'Đang áp dụng...' : `Xác nhận cấp gói ${selectedPlan}`}
            </button>
          </div>
        </form>
      </div>
    </div>
  );
}
