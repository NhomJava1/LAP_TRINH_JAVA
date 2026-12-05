export function tenantStatusLabel(status) {
  switch (status) {
    case 'PENDING': return 'Đang chờ duyệt';
    case 'APPROVED': return 'Đã duyệt';
    case 'REJECTED': return 'Bị từ chối';
    case 'SUSPENDED': return 'Đã tạm khóa';
    default: return 'Không xác định';
  }
}

export function tenantStatusBadge(status) {
  switch (status) {
    case 'PENDING': return 'warning';
    case 'APPROVED': return 'success';
    case 'REJECTED': return 'danger';
    case 'SUSPENDED': return 'danger';
    default: return 'neutral';
  }
}

export function tenantStatusNotice(status) {
  switch (status) {
    case 'PENDING': return 'Tài khoản doanh nghiệp đang chờ Admin duyệt. Bạn chưa thể tạo API Key hay giao dịch điểm.';
    case 'APPROVED': return 'Tài khoản đã được duyệt. Bạn có thể tạo API Key và thực hiện giao dịch.';
    case 'REJECTED': return 'Đăng ký bị từ chối. Vui lòng liên hệ hỗ trợ để biết lý do chi tiết.';
    case 'SUSPENDED': return 'Tài khoản đã bị tạm khóa. Các giao dịch mới không thể thực hiện cho đến khi mở lại.';
    default: return 'Trạng thái tài khoản không xác định. Vui lòng thử lại sau.';
  }
}
