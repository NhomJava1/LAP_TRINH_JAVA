export function offlineResultTone(status) {
  switch (status) {
    case 'ACCEPTED':
      return 'success';
    case 'CONFLICT':
      return 'warning';
    case 'REJECTED':
      return 'danger';
    default:
      return 'neutral';
  }
}

export function normalizeOfflineSnapshot(raw = {}) {
  const expiresAtMs = raw.expiresAt ? Date.parse(raw.expiresAt) : NaN;
  const expired = Number.isFinite(expiresAtMs) ? Date.now() >= expiresAtMs : true;
  return {
    snapshotId: raw.snapshotId ?? '',
    customerId: raw.customerId ?? '',
    deviceId: raw.deviceId ?? '',
    spendableBalance: Number(raw.spendableBalance ?? 0),
    offlineSpendCap: Number(raw.offlineSpendCap ?? 0),
    version: Number(raw.version ?? 1),
    asOf: raw.asOf ?? null,
    expiresAt: raw.expiresAt ?? null,
    expired,
    signatureHex: raw.signatureHex ?? '',
  };
}

export function normalizeOfflineBatch(raw = {}) {
  return {
    batchId: raw.batchId ?? '',
    deviceId: raw.deviceId ?? '',
    snapshotId: raw.snapshotId ?? '',
    submittedCount: Number(raw.submittedCount ?? 0),
    acceptedCount: Number(raw.acceptedCount ?? 0),
    rejectedCount: Number(raw.rejectedCount ?? 0),
    conflictCount: Number(raw.conflictCount ?? 0),
    createdAt: raw.createdAt ?? null,
  };
}
