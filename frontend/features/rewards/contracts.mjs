export function validateStoreSlug(slug) {
  if (slug === null || slug === undefined) {
    return { ok: false, error: 'Slug is required' };
  }
  const cleanSlug = slug.trim();
  if (cleanSlug.length === 0) {
    return { ok: false, error: 'Slug cannot be empty' };
  }
  if (!/^[a-z0-9-]{3,50}$/.test(cleanSlug)) {
    return { ok: false, error: 'Slug must be 3-50 characters: lowercase letters, numbers, hyphens only' };
  }
  const reserved = ['api', 'admin', 'merchant', 'login', 'register', 'c', 'auth'];
  if (reserved.includes(cleanSlug)) {
    return { ok: false, error: 'Slug is reserved: ' + cleanSlug };
  }
  return { ok: true, value: cleanSlug, error: null };
}

export function normalizeVoucherCode(code) {
  if (code === null || code === undefined) {
    return { ok: false, error: 'Voucher code is required', value: '' };
  }
  const trimmed = code.trim().toUpperCase();
  if (trimmed.length === 0) {
    return { ok: false, error: 'Voucher code cannot be empty', value: '' };
  }
  if (!/^OP-[A-Z0-9]{4}-[A-Z0-9]{4}$/.test(trimmed)) {
    return { ok: false, error: 'Invalid format. Expected OP-XXXX-XXXX', value: trimmed };
  }
  return { ok: true, value: trimmed, error: null };
}

export function extractOpqrToken(raw) {
  if (raw === null || raw === undefined) {
    return { ok: false, error: 'OPQR1 token is required', value: '' };
  }
  const trimmed = String(raw).trim();
  if (!trimmed) {
    return { ok: false, error: 'OPQR1 token cannot be empty', value: '' };
  }
  const match = trimmed.match(/OPQR1\.[A-Za-z0-9_-]+\.[A-Za-z0-9_-]+(?![A-Za-z0-9_=+/])/);
  if (!match) {
    return { ok: false, error: 'Mã QR không đúng định dạng thành viên OPQR1.', value: trimmed };
  }
  return { ok: true, value: match[0], error: null };
}

export function buildRewardPayload(data) {
  const payload = {};
  if (data.title !== undefined) payload.title = data.title;
  if (data.description !== undefined) payload.description = data.description;
  if (data.pointsCost !== undefined) payload.pointsCost = Number(data.pointsCost);
  if (data.imageUrl !== undefined) payload.imageUrl = data.imageUrl;
  if (data.stockTotal !== undefined) payload.stockTotal = Number(data.stockTotal);
  if (data.stockRemaining !== undefined) payload.stockRemaining = Number(data.stockRemaining);
  if (data.voucherExpiryDays !== undefined) payload.voucherExpiryDays = Number(data.voucherExpiryDays);
  if (data.active !== undefined) payload.active = Boolean(data.active);
  return payload;
}

export function validateBrandColor(color) {
  if (color === null || color === undefined || color === '') {
    return { ok: true, value: null, error: null };
  }
  const cleanColor = color.trim();
  if (!/^#[0-9a-fA-F]{6}$/.test(cleanColor)) {
    return { ok: false, error: 'Brand color must be a 6-digit hex color (e.g. #0f766e)', value: cleanColor };
  }
  return { ok: true, value: cleanColor, error: null };
}

export function buildBrandingPayload(data) {
  const payload = {};
  if (data.slug !== undefined) payload.slug = data.slug;
  if (data.brandColor !== undefined) payload.brandColor = data.brandColor;
  if (data.logoUrl !== undefined) payload.logoUrl = data.logoUrl;
  return payload;
}