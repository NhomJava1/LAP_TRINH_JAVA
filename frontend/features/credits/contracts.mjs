export const TRANSACTION_TYPES = ['ISSUE', 'REDEEM', 'EXPIRE'];

export function transactionTypeLabel(type) {
  switch (type) {
    case 'ISSUE': return 'Cấp điểm';
    case 'REDEEM': return 'Đổi điểm';
    case 'EXPIRE': return 'Hết hạn';
    default: return String(type ?? 'UNKNOWN_TYPE');
  }
}

export function classifySettlementStatus(status) {
  switch (status) {
    case 'SETTLED': return 'success';
    case 'PENDING': return 'pending';
    case 'FAILED': return 'danger';
    case 'PAUSED_GAS_QUOTA': return 'warning';
    default: return 'neutral';
  }
}

export function settlementLabel(status) {
  switch (status) {
    case 'SETTLED': return 'Đã đối soát trên chuỗi';
    case 'PENDING': return 'Đang chờ đối soát';
    case 'FAILED': return 'Không đối soát được';
    case 'PAUSED_GAS_QUOTA': return 'Tạm dừng do hạn mức gas';
    default: return 'Chưa có trạng thái';
  }
}

export function creditAmount(kind, points) {
  if (kind === 'ISSUE') return `+${points}`;
  if (kind === 'REDEEM' || kind === 'EXPIRE') return `-${points}`;
  return String(points);
}
