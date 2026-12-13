export function statusToneFor(settlementStatus) {
  switch (settlementStatus) {
    case 'SETTLED': return 'success';
    case 'PENDING': return 'pending';
    case 'PAUSED_GAS_QUOTA': return 'warning';
    case 'FAILED': return 'danger';
    default: return 'neutral';
  }
}
