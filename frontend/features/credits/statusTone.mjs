export function statusToneFor(settlementStatus) {
  switch (settlementStatus) {
    case 'SETTLED': return 'success';
    case 'PENDING': return 'pending';
    case 'PAUSED_GAS_QUOTA': return 'warning';
    case 'FAILED': return 'danger';
    default: return 'neutral';
  }
}

export function toneLabel(tone) {
  switch (tone) {
    case 'success': return 'Thành công';
    case 'pending': return 'Đang chờ';
    case 'warning': return 'Cảnh báo';
    case 'danger': return 'Thất bại';
    default: return 'Không xác định';
  }
}
