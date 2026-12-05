export function scopesForDisplay(raw) {
  return String(raw ?? '').split(',').map((scope) => scope.trim()).filter(Boolean);
}

export function integrationGuide() {
  return {
    tsSdkSnippet: `import { OctaPointClient } from '@octapoint/sdk';
const client = new OctaPointClient({ baseUrl, apiKey, apiSecret });
const balance = await client.balance(customerId);
// hmac signing and business idempotency are handled by the SDK.`,
    mcpNote: 'MCP Server dùng API key/secret ở tiến trình server, không đưa secret vào browser; công cụ ghi cần prepare/confirm.',
    checklist: [
      'Lưu API secret trong secret manager của backend merchant.',
      'Dùng Idempotency-Key cho mỗi nghiệp vụ issue/redeem.',
      'Không dùng HMAC nonce thay cho idempotency key.',
      'Xác minh chữ ký webhook ở server nhận webhook.',
    ],
  };
}
