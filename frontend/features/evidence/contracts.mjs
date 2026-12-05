export function normalizeEvidenceBundle(raw = {}) {
  const hasWalrusBlob = typeof raw.walrusBlobId === 'string' && raw.walrusBlobId.trim().length > 0;
  const hasAnchorDigest = typeof raw.suiTxDigest === 'string' && raw.suiTxDigest.trim().length > 0;
  return {
    id: raw.id ?? '',
    tenantId: raw.tenantId ?? null,
    periodStart: raw.periodStart ?? null,
    periodEnd: raw.periodEnd ?? null,
    entryCount: Number(raw.entryCount ?? 0),
    manifestSha256: raw.manifestSha256 ?? '',
    suiTxDigest: raw.suiTxDigest ?? null,
    walrusBlobId: raw.walrusBlobId ?? null,
    hasWalrusBlob,
    hasAnchorDigest,
    encryptionAlgorithm: raw.encryptionAlgorithm ?? 'AES-256-GCM',
    encryptionMode: raw.encryptionMode ?? 'LOCAL_AES_GCM',
    sealPolicyId: raw.sealPolicyId ?? null,
    status: raw.status ?? 'UNKNOWN',
    createdBy: raw.createdBy ?? '',
    createdAt: raw.createdAt ?? null,
    expiresAt: raw.expiresAt ?? null,
  };
}

export function classifyEvidenceVerification(verification, bundle) {
  if (!verification) {
    if (bundle?.hasWalrusBlob && bundle?.hasAnchorDigest) {
      return {
        label: 'Chưa xác minh mật mã (đã ghi Walrus + Sui)',
        tone: 'pending',
        verified: false,
      };
    }
    return {
      label: 'Chưa chạy xác minh mật mã',
      tone: 'neutral',
      verified: false,
    };
  }

  const hashMatches = verification.hashMatches === true;
  const anchorRecorded = verification.anchorRecorded === true;
  const verified = verification.verified === true && hashMatches && anchorRecorded;

  if (verified) {
    return {
      label: verification.walrusAccessible
        ? 'Đã xác minh (AES-GCM + SHA-256 + Sui + Walrus)'
        : 'Đã xác minh (AES-GCM + SHA-256 + Sui, bản sao lưu cục bộ)',
      tone: 'success',
      verified: true,
    };
  }

  return {
    label: verification.error
      ? `Xác minh thất bại: ${verification.error}`
      : 'Chưa xác minh đầy đủ (thiếu anchor hoặc lệch SHA-256)',
    tone: 'danger',
    verified: false,
  };
}
