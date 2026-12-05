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
    displayName: raw.displayName ?? raw.moduleCode ?? '',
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
