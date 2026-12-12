export function moduleStatusMeta(status) {
  switch (status) {
    case 'DEPLOYED':
      return { label: 'Đã triển khai', tone: 'success' };
    case 'REQUESTED':
      return { label: 'Đang chờ Admin duyệt', tone: 'pending' };
    case 'DISABLED':
      return { label: 'Đã tạm tắt', tone: 'warning' };
    case 'AVAILABLE':
    default:
      return { label: 'Sẵn sàng kích hoạt', tone: 'neutral' };
  }
}

export function normalizeModuleRow(raw = {}) {
  return {
    tenantId: raw.tenantId ?? null,
    tenantName: raw.tenantName ?? null,
    moduleCode: raw.moduleCode ?? '',
    displayName: raw.displayName ?? raw.name ?? raw.moduleCode ?? '',
    description: raw.description ?? '',
    category: raw.category ?? '',
    version: raw.version ?? '1.0.0',
    status: raw.status ?? 'AVAILABLE',
    suiCapObjectId: raw.suiCapObjectId ?? null,
    suiPolicyObjectId: raw.suiPolicyObjectId ?? null,
    requestedBy: raw.requestedBy ?? null,
    approvedBy: raw.approvedBy ?? null,
    deployedAt: raw.deployedAt ?? null,
  };
}

export const MODULE_GUIDE_BY_CODE = {
  CORE_LEDGER: {
    title: 'Sổ tích & đổi điểm',
    group: 'core',
    groupLabel: 'Cơ bản (mặc định)',
    summary: 'Ghi nhận lịch sử cộng điểm, trừ điểm chính xác và tránh cộng trùng lặp khi bấm nhầm.',
    whenToUse: 'Luôn tự động bật cho mọi cửa hàng để tính điểm tại quầy.',
    href: '/merchant/transactions',
    actionLabel: 'Mở Tích & đổi điểm',
  },
  EXPIRY_LOTS: {
    title: 'Tự động hết hạn điểm',
    group: 'core',
    groupLabel: 'Cơ bản (mặc định)',
    summary: 'Ưu tiên dùng điểm sắp hết hạn trước và tự động xóa điểm quá hạn theo số ngày bạn cài.',
    whenToUse: 'Luôn tự động bật giúp khuyến khích khách quay lại tiêu điểm sớm.',
    href: '/merchant/history',
    actionLabel: 'Xem Lịch sử điểm',
  },
  CAMPAIGNS: {
    title: 'Khuyến mãi nhân điểm (x2, x3)',
    group: 'core',
    groupLabel: 'Cơ bản (mặc định)',
    summary: 'Tạo chương trình nhân hệ số điểm theo khung giờ vàng, ngày lễ hoặc giới hạn ngân sách.',
    whenToUse: 'Luôn bật sẵn khi bạn muốn chạy chiến dịch thu hút khách hàng.',
    href: '/merchant/campaigns',
    actionLabel: 'Mở Chiến dịch',
  },
  FRAUD_HOLD: {
    title: 'Chống gian lận & duyệt đơn lớn',
    group: 'operations',
    groupLabel: 'An toàn & vận hành',
    summary: 'Tự động tạm giữ các giao dịch cấp điểm bất thường để chủ cửa hàng kiểm tra trước khi cộng điểm.',
    whenToUse: 'Nên bật khi cửa hàng có nhiều nhân viên hoặc hay có đơn giá trị cao.',
    href: '/merchant/analytics',
    actionLabel: 'Xem Cảnh báo gian lận',
  },
  OFFLINE_POS: {
    title: 'Tích điểm khi mất mạng',
    group: 'operations',
    groupLabel: 'An toàn & vận hành',
    summary: 'Cho phép máy quầy POS vẫn tích/đổi điểm lúc chập chờn Wi-Fi và tự đồng bộ khi có mạng lại.',
    whenToUse: 'Phù hợp cho quầy di động, sự kiện hội chợ hoặc cửa hàng mạng không ổn định.',
    href: '/merchant/offline',
    actionLabel: 'Mở POS ngoại tuyến',
  },
  AUDIT_WALRUS_SEAL: {
    title: 'Lưu hồ sơ đối soát chống sửa',
    group: 'operations',
    groupLabel: 'An toàn & vận hành',
    summary: 'Đóng gói và mã hóa an toàn lịch sử giao dịch theo kỳ để làm bằng chứng đối soát minh bạch.',
    whenToUse: 'Phù hợp khi cần lưu chứng từ kiểm toán hoặc đối soát tài chính định kỳ.',
    href: '/merchant/audit',
    actionLabel: 'Mở Bằng chứng kiểm toán',
  },
  ONCHAIN_SETTLEMENT: {
    title: 'Đồng bộ điểm minh bạch (Blockchain)',
    group: 'advanced',
    groupLabel: 'Nâng cao & trợ lý AI',
    summary: 'Tự động ghi nhận giao dịch điểm lên mạng lưới công khai Sui để khách hàng tự kiểm chứng.',
    whenToUse: 'Phù hợp với gói Growth/Enterprise muốn minh bạch điểm thưởng tuyệt đối.',
    href: '/merchant/billing',
    actionLabel: 'Xem Gói dịch vụ',
  },
  ONCHAIN_POLICY: {
    title: 'Khóa quy tắc điểm chống thay đổi',
    group: 'advanced',
    groupLabel: 'Nâng cao & trợ lý AI',
    summary: 'Lưu cố định tỷ lệ tích điểm và giới hạn an toàn trên hệ thống chống chỉnh sửa trái phép.',
    whenToUse: 'Phù hợp cho chuỗi cửa hàng muốn khóa chặt chính sách điểm cho đối tác.',
    href: '/merchant/rule-config',
    actionLabel: 'Xem Quy tắc điểm',
  },
  AI_MCP: {
    title: 'Kết nối trợ lý AI cửa hàng',
    group: 'advanced',
    groupLabel: 'Nâng cao & trợ lý AI',
    summary: 'Cho phép trợ lý AI xem báo cáo nhanh và hỗ trợ tạo chiến dịch hoặc tra cứu điểm qua API.',
    whenToUse: 'Bật nếu bạn dùng công cụ AI bên ngoài để quản lý hoặc hỏi đáp số liệu.',
    href: '/merchant/api-keys',
    actionLabel: 'Mở API Key & tích hợp',
  },
};

export function merchantModuleStatusMeta(status) {
  switch (status) {
    case 'DEPLOYED':
      return { label: 'Đang bật', tone: 'success' };
    case 'REQUESTED':
      return { label: 'Đang chờ duyệt', tone: 'pending' };
    case 'DISABLED':
      return { label: 'Đã tạm tắt', tone: 'warning' };
    case 'AVAILABLE':
    default:
      return { label: 'Chưa bật', tone: 'neutral' };
  }
}

export function presentModuleForMerchant(moduleRow = {}) {
  const code = String(moduleRow.moduleCode ?? '').trim();
  const status = moduleRow.status ?? 'AVAILABLE';
  const guide = MODULE_GUIDE_BY_CODE[code] ?? null;
  const meta = merchantModuleStatusMeta(status);
  const canRequest = status === 'AVAILABLE' || status === 'DISABLED';
  return {
    moduleCode: code,
    title: guide?.title ?? moduleRow.displayName ?? code,
    summary: guide?.summary ?? moduleRow.description ?? '',
    whenToUse: guide?.whenToUse ?? 'Liên hệ quản trị viên khi cửa hàng cần dùng tính năng này.',
    group: guide?.group ?? 'advanced',
    groupLabel: guide?.groupLabel ?? 'Tính năng mở rộng',
    statusLabel: meta.label,
    statusTone: meta.tone,
    canRequest,
    requestButtonLabel: status === 'DISABLED' ? 'Yêu cầu bật lại' : 'Yêu cầu bật',
    href: guide?.href ?? null,
    actionLabel: guide?.actionLabel ?? null,
  };
}

export function buildRbacUpdatePayload({ tenantId, roleName, permissionCode, granted }) {
  if (!tenantId || !roleName || !permissionCode) {
    throw new Error('Cần chọn đầy đủ tenantId, vai trò và quyền để cập nhật.');
  }
  return {
    tenantId: String(tenantId).trim(),
    roleName: String(roleName).trim().toUpperCase(),
    permissionCode: String(permissionCode).trim().toUpperCase(),
    granted: Boolean(granted),
  };
}
