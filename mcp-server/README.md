# `@octapoint/mcp-server`

Model Context Protocol (MCP) server chính thức của **OctaPoint Credit-as-a-Service**, cung cấp đầy đủ **Tools**, **Prompts**, và **Resources** cho AI Assistant (Claude Desktop, Cursor, Antigravity) hoặc Local LLM qua Ollama GPU.

---

## Tính năng & Thành phần MCP

### 1. Read-Only Tools (`FR-17` — luôn bật mặc định)
Tất cả 5 tool đọc đều gắn `annotations: { readOnlyHint: true, destructiveHint: false, idempotentHint: true }` và tự scope dữ liệu theo `API Key` của tenant trên Core Gateway:

| Tool | Tham số | Mô tả |
| :--- | :--- | :--- |
| `get_customer_balance` | `customerId` | Số dư, `spendableBalance`, điểm tích lũy, hạng (`BRONZE`/`SILVER`/`GOLD`) và trạng thái settlement |
| `list_customer_transactions` | `customerId?` | Lịch sử giao dịch `ISSUE` / `REDEEM` / `EXPIRE` kèm `txDigest` |
| `get_tenant_rules` | — | Tỷ lệ tích/đổi điểm, hạn điểm và hệ số hạng thành viên |
| `get_tenant_summary` | — | Tổng điểm lưu hành, số khách hàng và thống kê Outbox |
| `list_loyalty_campaigns` | — | Danh sách chiến dịch khuyến mãi, lịch chạy và ngân sách còn lại |

### 2. Human-in-the-Loop Write Tools (`FR-32` — chỉ bật khi `MCP_WRITE_TOOLS_ENABLED=true`)
Mọi thao tác ghi phải qua 2 bước (`prepare_*` → `confirmationToken` TTL 5 phút → người dùng duyệt → `confirm_*` với `humanApproved=true`):

| Bước 1 (`prepare_*`) | Bước 2 (`confirm_*`) | Nghiệp vụ |
| :--- | :--- | :--- |
| `prepare_bonus_grant` | `confirm_bonus_grant` | Tặng điểm thưởng cho khách hàng (giữ nguyên `idempotencyKey` khi retry) |
| `prepare_loyalty_campaign` | `confirm_loyalty_campaign` | Tạo chiến dịch khuyến mãi ở trạng thái `DRAFT` (validate lịch tương lai & multiplier scale-4) |
| `prepare_campaign_transition` | `confirm_campaign_transition` | Chuyển trạng thái chiến dịch (`SCHEDULED` / `ACTIVE` / `COMPLETED` / `CANCELLED`) |

### 3. MCP Prompts (`2`)
- `loyalty_customer_insights`: Phân tích hành vi & số dư của đúng 1 `customerId` (ràng buộc chỉ đọc).
- `campaign_proposal_review`: Soạn đề xuất chiến dịch kèm kiểm tra tối đa 20 `customerIds` hợp lệ và ngân sách VND.

### 4. MCP Resources (`3`)
- `octapoint://tenant/rules` (`application/json`) — Quy tắc tích/đổi điểm hiện hành của tenant
- `octapoint://tenant/summary` (`application/json`) — Tổng quan điểm lưu hành và hàng đợi settlement
- `octapoint://tenant/campaigns` (`application/json`) — Danh sách chiến dịch khuyến mãi của tenant

---

## Cài đặt & Build (Monorepo Local)

> Gói sử dụng dependency nội bộ `"@octapoint/sdk": "file:../sdk-ts"` nên cần build `sdk-ts` trước.

```powershell
cd d:\Y3\java\project\LAP_TRINH_JAVA
npm --prefix sdk-ts ci
npm --prefix sdk-ts run build
npm --prefix mcp-server ci
npm --prefix mcp-server run build
```

Kiểm tra nhanh CLI:
```powershell
node mcp-server/dist/index.js --help
```

---

## Biến môi trường

| Biến | Bắt buộc | Mặc định | Mô tả |
| :--- | :---: | :--- | :--- |
| `OCTAPOINT_API_KEY` | Có | — | API Key của cửa hàng (`ak_...`), tạo tại `/merchant/api-keys` |
| `OCTAPOINT_API_SECRET` | Có | — | API Secret tương ứng (chỉ giữ trên tiến trình MCP Server, không lộ ra output) |
| `OCTAPOINT_BASE_URL` | Không | `http://127.0.0.1:8080` | URL Core API Backend |
| `MCP_WRITE_TOOLS_ENABLED` | Không | `false` | Đặt `"true"` để mở 6 công cụ ghi `FR-32` |

---

## Kết nối với AI Client (`stdio` transport)

Thêm vào cấu hình `mcpServers` của Claude Desktop, Cursor hoặc Antigravity:

```json
{
  "mcpServers": {
    "octapoint": {
      "command": "node",
      "args": ["D:/Y3/java/project/LAP_TRINH_JAVA/mcp-server/dist/index.js"],
      "env": {
        "OCTAPOINT_BASE_URL": "http://127.0.0.1:8080",
        "OCTAPOINT_API_KEY": "ak_...",
        "OCTAPOINT_API_SECRET": "sec_...",
        "MCP_WRITE_TOOLS_ENABLED": "false"
      }
    }
  }
}
```

> [!NOTE]
> `npm --prefix mcp-server start` (tức `node dist/index.js`) giao tiếp qua JSON-RPC `stdio` cho host AI, **không phải khung chat gõ tay trong terminal**.

---

## Chạy Demo

### 1. Script demo tự động Read-Only + Scope Enforcement (`demo-step10.ts`)
```powershell
cd mcp-server
npm run demo
```
Tự động đọc `DEFAULT_ADMIN_EMAIL` / `DEFAULT_ADMIN_PASSWORD` từ `.env` ở thư mục gốc, tạo store demo, tích điểm qua HMAC, gọi các MCP tools và chứng minh API Key `READ` bị chặn `403 INSUFFICIENT_SCOPE` khi cố gọi `/issue`.

### 2. Chat trực tiếp với Ollama Local GPU (`demo-ollama.ts`)
Khởi động Ollama (nếu dùng profile trong Compose):
```powershell
docker compose --profile ai up -d ollama
```
Chạy chat tương tác (mặc định dùng model `qwen2.5:3b`):
```powershell
# Chế độ tự tạo store mẫu
npm --prefix mcp-server run demo:ollama

# Hoặc nối thẳng vào cửa hàng thật bằng API Key của bạn
$env:OCTAPOINT_BASE_URL = "http://127.0.0.1:8080"
$env:OCTAPOINT_API_KEY = "ak_..."
$env:OCTAPOINT_API_SECRET = "sec_..."
npm --prefix mcp-server run demo:ollama
```
*(Thêm `-- --readonly` để khóa chỉ còn 5 tool đọc.)*

---

## Kiểm thử

```powershell
cd mcp-server
npm run typecheck
npm test
npm run build
```
