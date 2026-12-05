export const API_KEY_SCOPE_OPTIONS = [
  { value: 'ISSUE,REDEEM,READ', label: 'ISSUE,REDEEM,READ (POS / Full SDK)' },
  { value: 'READ', label: 'READ Only (AI Assistant / MCP)' },
];

export function buildCreateApiKeyBody({ name, scopes }) {
  return { name: name || 'Merchant Key', scopes };
}

export function formatScopes(raw) {
  return String(raw ?? '').split(',').filter(Boolean).join(', ');
}

export function isReadyToTransact({ role, tenantStatus }) {
  return role === 'MERCHANT' && tenantStatus === 'APPROVED';
}
