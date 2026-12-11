'use client';

import { useEffect, useState } from 'react';
import { apiFetch } from '@/lib/api';
import { normalizeOfflineBatch, normalizeOfflineSnapshot, offlineResultTone } from '@/features/offline/contracts.mjs';
import { useAuthStore } from '@/store/autoStore';

interface ConflictItem {
  id: string;
  operationId: string;
  idempotencyKey: string;
  operationType: string;
  customerId: string;
  status: string;
  reasonCode: string | null;
  createdAt: string | null;
}

export default function MerchantOfflinePosPage() {
  const { role } = useAuthStore();
  const [snapshots, setSnapshots] = useState<ReturnType<typeof normalizeOfflineSnapshot>[]>([]);
  const [batches, setBatches] = useState<ReturnType<typeof normalizeOfflineBatch>[]>([]);
  const [conflicts, setConflicts] = useState<ConflictItem[]>([]);

  const [customerId, setCustomerId] = useState('');
  const [deviceId, setDeviceId] = useState('POS-TERMINAL-01');
  const [offlineSpendCap, setOfflineSpendCap] = useState('50');
  const [ttlSeconds, setTtlSeconds] = useState('3600');

  const [syncDeviceId, setSyncDeviceId] = useState('POS-TERMINAL-01');
  const [syncSnapshotId, setSyncSnapshotId] = useState('');
  const [syncOpType, setSyncOpType] = useState<'ISSUE' | 'REDEEM'>('REDEEM');
  const [syncCustomerId, setSyncCustomerId] = useState('');
  const [syncAmountOrPoints, setSyncAmountOrPoints] = useState('10');
  const [syncOrderId, setSyncOrderId] = useState('POS-ORD-1');
  const [lastSyncResults, setLastSyncResults] = useState<ConflictItem[] | null>(null);

  const [loading, setLoading] = useState(true);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [message, setMessage] = useState<string | null>(null);

  const loadAll = async () => {
    setLoading(true);
    setError(null);
    try {
      const [snaps, batchRows, conflictRows] = await Promise.all([
        apiFetch<Record<string, unknown>[]>('/api/portal/offline/snapshots'),
        apiFetch<Record<string, unknown>[]>('/api/portal/offline/batches'),
        apiFetch<ConflictItem[]>('/api/portal/offline/conflicts'),
      ]);
      const normalizedSnaps = snaps.map(normalizeOfflineSnapshot);
      setSnapshots(normalizedSnaps);
      setBatches(batchRows.map(normalizeOfflineBatch));
      setConflicts(conflictRows);
      if (!syncSnapshotId && normalizedSnaps.length > 0) {
        setSyncSnapshotId(normalizedSnaps[0].snapshotId);
        setSyncDeviceId(normalizedSnaps[0].deviceId);
        setSyncCustomerId(normalizedSnaps[0].customerId);
      }
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Không thể tải dữ liệu POS Offline.');
    } finally {
      setLoading(false);
    }
  };

  useEffect(() => {
    let active = true;
    Promise.all([
      apiFetch<Record<string, unknown>[]>('/api/portal/offline/snapshots'),
      apiFetch<Record<string, unknown>[]>('/api/portal/offline/batches'),
      apiFetch<ConflictItem[]>('/api/portal/offline/conflicts'),
    ])
      .then(([snaps, batchRows, conflictRows]) => {
        if (!active) return;
        const normalizedSnaps = snaps.map(normalizeOfflineSnapshot);
        setSnapshots(normalizedSnaps);
        setBatches(batchRows.map(normalizeOfflineBatch));
        setConflicts(conflictRows);
        if (normalizedSnaps.length > 0) {
          setSyncSnapshotId(normalizedSnaps[0].snapshotId);
          setSyncDeviceId(normalizedSnaps[0].deviceId);
          setSyncCustomerId(normalizedSnaps[0].customerId);
        }
      })
      .catch((err) => {
        if (active) setError(err instanceof Error ? err.message : 'Không thể tải dữ liệu POS Offline.');
      })
      .finally(() => {
        if (active) setLoading(false);
      });
    return () => {
      active = false;
    };
  }, []);

  const handleIssueSnapshot = async (e: React.FormEvent) => {
    e.preventDefault();
    setBusy(true);
    setError(null);
    setMessage(null);
    try {
      const created = await apiFetch<Record<string, unknown>>('/api/portal/offline/snapshots', {
        method: 'POST',
        body: JSON.stringify({
          customerId: customerId.trim(),
          deviceId: deviceId.trim(),
          offlineSpendCap: offlineSpendCap.trim() ? Number(offlineSpendCap) : undefined,
          ttlSeconds: ttlSeconds.trim() ? Number(ttlSeconds) : undefined,
        }),
      });
      const snap = normalizeOfflineSnapshot(created);
      setSyncSnapshotId(snap.snapshotId);
      setSyncDeviceId(snap.deviceId);
      setSyncCustomerId(snap.customerId);
      setMessage(`Đã cấp Snapshot ${snap.snapshotId} (hạn mức chi offline: ${snap.offlineSpendCap} điểm).`);
      await loadAll();
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Không thể tạo offline balance snapshot.');
    } finally {
      setBusy(false);
    }
  };

  const handleSyncSingleOp = async (e: React.FormEvent) => {
    e.preventDefault();
    setBusy(true);
    setError(null);
    setMessage(null);
    try {
      const value = Number(syncAmountOrPoints);
      const idempotencyKey = `portal-offline-${Date.now()}`;
      const op: Record<string, unknown> = {
        operationId: idempotencyKey,
        idempotencyKey,
        type: syncOpType,
        customerId: syncCustomerId.trim(),
        orderId: syncOrderId.trim() || undefined,
        enqueuedAt: new Date().toISOString(),
      };
      if (syncOpType === 'REDEEM') op.pointsToRedeem = value;
      else op.amountVnd = value;

      const res = await apiFetch<{
        batchId: string;
        acceptedCount: number;
        conflictCount: number;
        rejectedCount: number;
        results: ConflictItem[];
      }>('/api/portal/offline/sync', {
        method: 'POST',
        body: JSON.stringify({
          deviceId: syncDeviceId.trim(),
          snapshotId: syncSnapshotId.trim(),
          operations: [op],
        }),
      });
      setLastSyncResults(res.results);
      setMessage(
        `Đã đồng bộ lô ${res.batchId}: ACCEPTED=${res.acceptedCount}, CONFLICT=${res.conflictCount}, REJECTED=${res.rejectedCount}.`,
      );
      await loadAll();
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Đồng bộ lô POS offline thất bại.');
    } finally {
      setBusy(false);
    }
  };

  const isOwner = role === 'MERCHANT';

  return (
    <div className="max-w-6xl mx-auto space-y-6">
      <div className="flex flex-wrap items-center justify-between gap-3">
        <div>
          <h1 className="text-2xl font-bold text-slate-900">POS Offline-First & Đồng bộ Lô</h1>
          <p className="text-sm text-slate-500 mt-1">
            Cấp Balance Snapshot có chữ ký cho quầy POS/Arcade và đối soát batch giao dịch ngoại tuyến khi có mạng trở lại.
          </p>
        </div>
        <button
          onClick={loadAll}
          disabled={loading || busy}
          className="px-3 py-1.5 rounded-lg border border-slate-300 bg-white text-sm hover:bg-slate-50"
        >
          Làm mới
        </button>
      </div>

      {error && <div className="p-4 rounded-lg bg-red-50 border border-red-200 text-red-700 text-sm">{error}</div>}
      {message && <div className="p-4 rounded-lg bg-emerald-50 border border-emerald-200 text-emerald-700 text-sm">{message}</div>}

      {isOwner && (
        <div className="grid grid-cols-1 lg:grid-cols-2 gap-6">
          <form onSubmit={handleIssueSnapshot} className="min-w-0 bg-white border border-slate-200 rounded-md p-5 space-y-3">
            <h2 className="text-base font-semibold text-slate-900">Cấp Signed Balance Snapshot cho POS</h2>
            <div className="grid grid-cols-1 sm:grid-cols-2 gap-3">
              <div className="min-w-0">
                <label className="block text-xs font-medium text-slate-600 mb-1">Customer ID</label>
                <input
                  value={customerId}
                  onChange={(e) => setCustomerId(e.target.value)}
                  required
                  placeholder="C_ARCADE_01"
                  className="w-full min-w-0 max-w-full px-3 py-2 border border-slate-300 rounded text-sm"
                />
              </div>
              <div className="min-w-0">
                <label className="block text-xs font-medium text-slate-600 mb-1">Device ID</label>
                <input
                  value={deviceId}
                  onChange={(e) => setDeviceId(e.target.value)}
                  required
                  className="w-full min-w-0 max-w-full px-3 py-2 border border-slate-300 rounded text-sm"
                />
              </div>
              <div className="min-w-0">
                <label className="block text-xs font-medium text-slate-600 mb-1">Hạn mức chi offline (điểm)</label>
                <input
                  type="number"
                  min={0}
                  value={offlineSpendCap}
                  onChange={(e) => setOfflineSpendCap(e.target.value)}
                  className="w-full min-w-0 max-w-full px-3 py-2 border border-slate-300 rounded text-sm"
                />
              </div>
              <div className="min-w-0">
                <label className="block text-xs font-medium text-slate-600 mb-1">TTL (giây)</label>
                <input
                  type="number"
                  min={60}
                  max={86400}
                  value={ttlSeconds}
                  onChange={(e) => setTtlSeconds(e.target.value)}
                  className="w-full min-w-0 max-w-full px-3 py-2 border border-slate-300 rounded text-sm"
                />
              </div>
            </div>
            <button
              type="submit"
              disabled={busy}
              className="px-4 py-2 rounded bg-teal-700 text-white text-sm font-medium hover:bg-teal-800 disabled:opacity-60"
            >
              Cấp Snapshot POS
            </button>
          </form>

          <form onSubmit={handleSyncSingleOp} className="min-w-0 bg-white border border-slate-200 rounded-md p-5 space-y-3">
            <h2 className="text-base font-semibold text-slate-900">Đồng bộ Giao dịch Offline (Demo / Kiểm thử)</h2>
            <div className="grid grid-cols-1 sm:grid-cols-2 gap-3">
              <div className="min-w-0">
                <label className="block text-xs font-medium text-slate-600 mb-1">Snapshot ID</label>
                <input
                  value={syncSnapshotId}
                  onChange={(e) => setSyncSnapshotId(e.target.value)}
                  required
                  placeholder="snap_..."
                  className="w-full min-w-0 max-w-full px-3 py-2 border border-slate-300 rounded text-sm font-mono"
                />
              </div>
              <div className="min-w-0">
                <label className="block text-xs font-medium text-slate-600 mb-1">Device ID</label>
                <input
                  value={syncDeviceId}
                  onChange={(e) => setSyncDeviceId(e.target.value)}
                  required
                  className="w-full min-w-0 max-w-full px-3 py-2 border border-slate-300 rounded text-sm"
                />
              </div>
              <div className="min-w-0">
                <label className="block text-xs font-medium text-slate-600 mb-1">Loại &amp; Khách hàng</label>
                <div className="flex flex-col sm:flex-row gap-2">
                  <select
                    value={syncOpType}
                    onChange={(e) => setSyncOpType(e.target.value as 'ISSUE' | 'REDEEM')}
                    className="w-full sm:w-auto min-w-0 max-w-full px-2 py-2 border border-slate-300 rounded text-sm"
                  >
                    <option value="REDEEM">REDEEM</option>
                    <option value="ISSUE">ISSUE</option>
                  </select>
                  <input
                    value={syncCustomerId}
                    onChange={(e) => setSyncCustomerId(e.target.value)}
                    required
                    placeholder="Customer ID"
                    className="w-full min-w-0 max-w-full sm:flex-1 px-2 py-2 border border-slate-300 rounded text-sm"
                  />
                </div>
              </div>
              <div className="min-w-0">
                <label className="block text-xs font-medium text-slate-600 mb-1">
                  {syncOpType === 'REDEEM' ? 'Số điểm trừ' : 'Giá trị hóa đơn (VND)'}
                </label>
                <input
                  type="number"
                  min={1}
                  value={syncAmountOrPoints}
                  onChange={(e) => setSyncAmountOrPoints(e.target.value)}
                  required
                  className="w-full min-w-0 max-w-full px-3 py-2 border border-slate-300 rounded text-sm"
                />
              </div>
            </div>
            <div className="min-w-0">
              <label className="block text-xs font-medium text-slate-600 mb-1">Mã đơn hàng POS</label>
              <input
                value={syncOrderId}
                onChange={(e) => setSyncOrderId(e.target.value)}
                className="w-full min-w-0 max-w-full px-3 py-2 border border-slate-300 rounded text-sm"
              />
            </div>
            <button
              type="submit"
              disabled={busy}
              className="px-4 py-2 rounded bg-slate-900 text-white text-sm font-medium hover:bg-slate-800 disabled:opacity-60"
            >
              Gửi Đồng bộ Lô Offline
            </button>
          </form>
        </div>
      )}

      {lastSyncResults && (
        <div className="bg-white border border-slate-200 rounded-md p-4">
          <h3 className="text-sm font-semibold text-slate-900 mb-2">Kết quả Đồng bộ Vừa Chạy</h3>
          <div className="space-y-1 text-xs">
            {lastSyncResults.map((r) => {
              const tone = offlineResultTone(r.status);
              return (
                <div key={r.id} className="flex flex-wrap items-center justify-between gap-2 border-b border-slate-100 py-1.5 min-w-0">
                  <span className="font-mono break-all min-w-0">{r.operationId} ({r.operationType})</span>
                  <span
                    className={`px-2 py-0.5 rounded font-semibold break-words ${
                      tone === 'success'
                        ? 'bg-emerald-100 text-emerald-700'
                        : tone === 'warning'
                          ? 'bg-amber-100 text-amber-800'
                          : 'bg-red-100 text-red-700'
                    }`}
                  >
                    {r.status}{r.reasonCode ? ` — ${r.reasonCode}` : ''}
                  </span>
                </div>
              );
            })}
          </div>
        </div>
      )}

      {loading ? (
        <div className="text-sm text-slate-500">Đang tải snapshot & lô đồng bộ...</div>
      ) : (
        <div className="grid grid-cols-1 lg:grid-cols-2 gap-6">
          <div className="min-w-0 bg-white border border-slate-200 rounded-md p-5">
            <h2 className="text-base font-semibold text-slate-900 mb-3">Snapshot Đã Cấp ({snapshots.length})</h2>
            {snapshots.length === 0 ? (
              <p className="text-sm text-slate-500">Chưa có snapshot nào.</p>
            ) : (
              <div className="space-y-2 text-xs">
                {snapshots.map((s) => (
                  <div key={s.snapshotId} className="border border-slate-100 rounded p-3 flex flex-wrap justify-between gap-2 min-w-0">
                    <div className="min-w-0">
                      <div className="font-mono font-semibold text-slate-800 break-all">{s.snapshotId}</div>
                      <div className="text-slate-600 break-all">{s.customerId} · {s.deviceId} (v{s.version})</div>
                    </div>
                    <div className="text-right shrink-0">
                      <div>Cap: <strong>{s.offlineSpendCap}</strong> / Bal: {s.spendableBalance}</div>
                      <div className={s.expired ? 'text-red-600' : 'text-emerald-700'}>
                        {s.expired ? 'Đã hết hạn' : 'Còn hiệu lực'}
                      </div>
                    </div>
                  </div>
                ))}
              </div>
            )}
          </div>

          <div className="min-w-0 bg-white border border-slate-200 rounded-md p-5 space-y-4">
            <div>
              <h2 className="text-base font-semibold text-slate-900 mb-2">Lô Đồng bộ Gần đây ({batches.length})</h2>
              {batches.length === 0 ? (
                <p className="text-sm text-slate-500">Chưa có lô đồng bộ nào.</p>
              ) : (
                <div className="space-y-2 text-xs">
                  {batches.map((b) => (
                    <div key={b.batchId} className="border border-slate-100 rounded p-2.5 flex flex-wrap justify-between gap-2 min-w-0">
                      <div className="min-w-0 break-all">
                        <span className="font-mono font-semibold">{b.batchId}</span> ({b.deviceId})
                      </div>
                      <div className="shrink-0">
                        +{b.acceptedCount} OK · {b.conflictCount} Conflict · {b.rejectedCount} Rejected
                      </div>
                    </div>
                  ))}
                </div>
              )}
            </div>

            <div>
              <h2 className="text-base font-semibold text-slate-900 mb-2">Xung đột Số dư Offline ({conflicts.length})</h2>
              {conflicts.length === 0 ? (
                <p className="text-sm text-slate-500">Không có xung đột số dư nào.</p>
              ) : (
                <div className="space-y-2 text-xs">
                  {conflicts.map((c) => (
                    <div key={c.id} className="border border-amber-200 bg-amber-50 rounded p-2.5 min-w-0">
                      <div className="font-mono font-semibold text-amber-900 break-all">{c.customerId} — {c.operationId}</div>
                      <div className="text-amber-800 break-words">{c.reasonCode ?? 'ONLINE_OFFLINE_BALANCE_CONFLICT'}</div>
                    </div>
                  ))}
                </div>
              )}
            </div>
          </div>
        </div>
      )}
    </div>
  );
}
