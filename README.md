<div align="center">
  <h1>OctaPoint — Credit-as-a-Service Platform</h1>
  <p>
    Nền tảng quản lý tín dụng và điểm thưởng đa doanh nghiệp (multi-tenant), tích hợp settlement bất đồng bộ lên <strong>Sui Blockchain</strong>, <strong>TypeScript / Java SDK</strong> ký HMAC-SHA256 và <strong>MCP Server</strong> cho AI Agent.
  </p>

  <p>
    <img src="https://img.shields.io/badge/Java-25-ED8B00" alt="Java 25" />
    <img src="https://img.shields.io/badge/Backend-Spring%20Boot-6DB33F" alt="Spring Boot" />
    <img src="https://img.shields.io/badge/Web-Next.js%2016-000000" alt="Next.js 16" />
    <img src="https://img.shields.io/badge/SDK%20%26%20MCP-TypeScript-3178C6" alt="TypeScript" />
    <img src="https://img.shields.io/badge/Database-PostgreSQL%2015-4169E1" alt="PostgreSQL 15" />
    <img src="https://img.shields.io/badge/Cache-Redis%207-DC382D" alt="Redis 7" />
    <img src="https://img.shields.io/badge/Blockchain-Sui%20Testnet-4DA2FF" alt="Sui Testnet" />
  </p>

  <p>
    <a href="#kiến-trúc-hệ-thống">Kiến trúc</a> •
    <a href="#tính-năng-chính">Tính năng</a> •
    <a href="#cấu-trúc-dự-án">Cấu trúc</a> •
    <a href="#khởi-động-nhanh">Khởi động nhanh</a> •
    <a href="#tích-hợp-sdk-và-mcp">SDK &amp; MCP</a> •
    <a href="#kiểm-thử">Kiểm thử</a> •
    <a href="#tài-liệu-liên-quan">Tài liệu</a>
  </p>
</div>

---

## Tổng quan

**OctaPoint** cung cấp hạ tầng Credit-as-a-Service giúp doanh nghiệp vận hành hệ thống tích điểm, đổi thưởng, chiến dịch khuyến mãi và đối soát minh bạch trên blockchain mà không phải tự quản lý ví hay khóa ký on-chain. Mỗi doanh nghiệp (tenant) có không gian dữ liệu, quy tắc tích/đổi điểm, phân quyền RBAC và cặp API key riêng biệt.

```text
Đăng ký doanh nghiệp → Admin phê duyệt → Cấp API key → Tích / Đổi / Hết hạn điểm → Outbox PTB Batching → Settlement lên Sui
```

> [!IMPORTANT]
> **Nguyên tắc thiết kế cốt lõi:**
> - **PostgreSQL** là nguồn dữ liệu nghiệp vụ chính; **Redis** bảo vệ nonce chống replay, lưu trạng thái thu hồi token (fail-closed) và giới hạn tần suất request.
> - Giao dịch tích/đổi điểm được ghi sổ cái trước, sau đó **Outbox Worker** đồng bộ lên Sui bất đồng bộ. Phản hồi HTTP `200` không đồng nghĩa giao dịch đã `SETTLED` on-chain.
> - **Signer** giữ độc quyền khóa ký Sui; Portal và SDK không giữ private key của nền tảng.
> - Quyền truy cập và ranh giới tenant luôn được cưỡng chế fail-closed ở backend (`Idempotency-Key` chống trùng giao dịch, nonce chống phát lại request).

---

## Kiến trúc hệ thống

```mermaid
flowchart LR
    Portal["Merchant / Admin Portal<br/>(Next.js 16)"] -->|REST + JWT / SSE| Core["Core API<br/>(Java 25 / Spring Boot)"]
    Merchant["Merchant Systems<br/>(TS / Java SDK)"] -->|HMAC-SHA256| Core
    Agent["AI Agent<br/>(Claude / Cursor / Antigravity)"] -->|stdio| MCP["MCP Server<br/>(@octapoint/mcp-server)"]
    Ollama["Ollama Local GPU<br/>(qwen2.5:3b via demo:ollama)"] -.->|InMemory / Tools| MCP
    MCP -->|SDK + HMAC| Core
    Stripe["Stripe Webhooks"] -->|Signed Webhook| Core

    Core --> PG[("PostgreSQL 15<br/>Tenant · Ledger · Outbox")]
    Core --> Redis[("Redis 7<br/>Nonce · Rate Limit · Revocation")]
    Core -->|mTLS / Service Token| Signer["Sui Signer<br/>(Node.js / PTB Batching)"]
    Signer -->|Enoki / Local Sponsor| Sui["Sui Testnet<br/>(Move CreditAccount & TenantPolicy)"]
```

---

## Tính năng chính

### Merchant Portal & Quản lý điểm
- **Xác thực & Onboarding:** Đăng ký doanh nghiệp, admin phê duyệt, đăng nhập JWT hoặc **Google OIDC + Enoki zkLogin** (hỗ trợ hoàn tất onboarding tạo doanh nghiệp ngay từ màn hình đăng nhập).
- **Phân quyền & Quản trị động:** Vai trò `ADMIN`, `MERCHANT` Owner và `STAFF`; ma trận **RBAC** tùy biến theo tenant và bật/tắt module động (`ONCHAIN_POLICY`, v.v.).
- **Giao dịch & Luật điểm:** Cấp điểm theo hóa đơn, đổi điểm, tra cứu số dư/lịch sử (phân trang phía server, lọc, xuất CSV/JSON), cấu hình tỷ lệ + rule versioning, hạng thành viên Silver/Gold, chiến dịch khuyến mãi (ràng buộc lịch tương lai & hệ số scale-4) và **hết hạn điểm FIFO (`EXPIRE`)**.
- **Giao diện Responsive & Ví Khách hàng PWA:** Toàn bộ 31 route (Public/Auth, **Customer Wallet `/c/[tenantSlug]`** với QR thành viên động `opqr1` + đổi quà/voucher, Merchant, Admin) tối ưu bố cục từ mobile (`375×812`), tablet (`768×1024`) đến desktop (`1024×768`, `1440×900`) — kiểm chứng **144 checks** tự động, hỗ trợ quét QR bằng camera HTTPS hoặc tải ảnh.

### Blockchain & Settlement (Sui Move + Signer)
- **Move Smart Contracts (`contracts/octapoint_move`):** `CreditAccount`, `TenantCap`, `TenantPolicy` (`settle_issue_with_policy`, `settle_redeem_with_policy`, `settle_expire_with_policy`) kèm tự động phát hiện capability và fallback v2.
- **Outbox & Signer:** Multi-worker DB lease, gộp **PTB batching** (tối đa 50 ops/tx), tự động retry propagation `getObject`, giải mã `vector<u8>` Base64 từ Sui gRPC, hỗ trợ **Enoki Gas Sponsorship** (fallback Local Sponsor) và **mutual TLS** (`SIGNER_MTLS_ENABLED`).
- **Đối soát & Minh bạch:** Quản lý gas quota, retry settlement kèm liên kết giao dịch **Suiscan**, đối soát DB ↔ Sui theo phạm vi toàn hệ thống hoặc từng tenant (hiển thị chi tiết lệch từng `CreditAccount`), và neo hash sổ cái lên Sui + Walrus.

### SDK, AI Agent & POS Offline-First
- **TypeScript & Java SDK:** Ký request HMAC-SHA256, quản lý chiến dịch (`campaigns()`), xác minh chữ ký webhook (`OctaPointWebhookListener` / `verifyWebhookSignature`).
- **POS Offline-First:** `OfflinePosManager` và `/api/portal/offline/*` cấp Signed Balance Snapshot, đồng bộ lô giao dịch ngoại tuyến và phát hiện/giải quyết xung đột số dư.
- **MCP Server:** Triển khai đầy đủ 3 trụ cột MCP (**5 Read Tools**, **6 Human-Confirmed Write Tools** theo luồng 2 bước `prepare` → `confirm`, **2 Prompts**, **3 Resources** `octapoint://tenant/*`) kèm bridge chạy trực tiếp với **Ollama Local GPU** (`npm run demo:ollama`).
- **Realtime & Webhook:** Webhook có chữ ký HMAC; Portal nhận cập nhật trạng thái settlement thời gian thực qua SSE.

### Bảo mật, Billing & Giám sát
- **Bảo mật tầng Core:** `RequestPathSanitizer` chặn path mã hóa/traversal trên toàn bộ filter, cưỡng chế ranh giới tenant fail-closed, validate `X-Correlation-Id` (chống JSON injection), kiểm tra đầy đủ claims JWT (`iss`/`aud`/`nbf`/`jti`/`ver`, `exp <= now`), thu hồi token (`POST /api/portal/auth/logout`, `TokenRevocationStore`), kiểm tra trạng thái khóa tài khoản (Flyway `V14`), mã hóa API secret bằng AES-256-GCM.
- **Stripe Subscription & Billing:** Checkout gói `STARTER` / `GROWTH` / `ENTERPRISE`, tự động hủy phiên checkout quá 5 phút chưa thanh toán (`StripeCheckoutExpirationWorker`), cơ chế **Admin cấp gói trực tiếp** (`ADMIN_GRANTED`), xác minh chữ ký webhook kèm băm payload chống xung đột (Flyway `V15`), khóa bi quan (pessimistic locking) theo tenant, dashboard doanh thu Admin và hỗ trợ `stripe-cli` local.
- **Fraud, Audit & Monitoring:** Pre-commit Fraud Hold + duyệt bất thường (optimistic locking `RELEASE`/`REJECT`/`DISMISS`), **Encrypted Audit Evidence** (AES-256-GCM / Walrus / neo hash Sui + giải mã trực tiếp tại `/merchant/audit`), và bảng giám sát hạ tầng (TPS, độ trễ `p50`/`p95`/`p99`, Outbox, Enoki/Sui Treasury).

---

## Cấu trúc dự án

```text
LAP_TRINH_JAVA/
├── backend/                    # Spring Boot Core API (Java 25), Flyway V1–V15, OpenAPI & tests
├── frontend/                   # Next.js 16 Merchant / Admin Portal + Playwright responsive suite
├── signer/                     # Dịch vụ ký, PTB batching & giao tiếp Sui gRPC (Node.js/TS)
├── contracts/octapoint_move/   # Sui Move package & unit tests
├── sdk-ts/                     # TypeScript SDK (HMAC, webhook listener, OfflinePosManager)
├── sdk-java/                   # Java 25 SDK & tests
├── mcp-server/                 # MCP Server (Tools, Prompts, Resources, demo-step10 & demo-ollama)
├── docker/sui/                 # Dockerfile cho Sui CLI
├── scripts/                    # Script demo & browser acceptance (Node.js / Python)
├── test/                       # demo.ps1, verify.ps1 và hướng dẫn chạy
├── docs/                       # URD, SRS, Architecture, OpenAPI/HMAC spec, Operation & Demo guides
├── docker-compose.yml          # PostgreSQL, Redis, Signer, Core, Stripe CLI, Sui CLI & profile Ollama AI
├── docker-compose.demo.yml     # Override cho môi trường demo local
└── .env.example                # Mẫu cấu hình biến môi trường
```

---

## Yêu cầu môi trường

- **Hệ điều hành:** Windows 10/11 (PowerShell) cho bộ script trong `test/` (các lệnh Docker/Maven/npm chạy tương đương trên Linux/macOS).
- **Container:** Docker Desktop & Docker Compose.
- **Runtime:** Node.js `22+` (cho `frontend`, `sdk-ts`, `mcp-server`, `signer`) và Java `25` + Maven (nếu build/test `backend`, `sdk-java` ngoài Docker).
- **Tùy chọn:** Python + Playwright/Chromium để chạy kiểm thử giao diện (`scripts/demo-browser.py`, `frontend/e2e/verify_responsive_layout.py`).

---

## Cấu hình

Tạo file `.env` ở thư mục gốc từ `.env.example` (chỉ copy khi chưa có):

```powershell
if (-not (Test-Path .env)) {
    Copy-Item .env.example .env
}
```

Cập nhật các nhóm biến cần thiết trong `.env`:

| Nhóm | Biến môi trường chính |
| :--- | :--- |
| **PostgreSQL** | `POSTGRES_DB`, `POSTGRES_USER`, `POSTGRES_PASSWORD` |
| **Bảo mật Core** | `API_KEY_MASTER_KEY`, `API_KEY_ADMIN_TOKEN`, `JWT_SECRET` |
| **Admin mặc định** | `DEFAULT_ADMIN_EMAIL`, `DEFAULT_ADMIN_PASSWORD` |
| **Core → Signer** | `SIGNER_BASE_URL`, `SIGNER_SERVICE_TOKEN` |
| **Sui Blockchain** | `SUI_RPC_URL`, `SUI_PRIVATE_KEY`, `SUI_PACKAGE_ID`, `SUI_MODULE_NAME`, `SUI_ADMIN_CAP_ID`, `SUI_CONTRACT_VERSION` |
| **OIDC & Enoki** | `APP_OIDC_GOOGLE_CLIENT_ID`, `APP_OIDC_GOOGLE_CLIENT_SECRET`, `ENOKI_API_KEY`, `ENOKI_NETWORK` |
| **Stripe Billing** | `STRIPE_SECRET_KEY`, `STRIPE_WEBHOOK_SECRET`, `STRIPE_PRICE_STARTER`, `STRIPE_PRICE_GROWTH`, `STRIPE_PRICE_ENTERPRISE` |
| **Walrus & Audit** | `WALRUS_POC_ENABLED`, `WALRUS_PUBLISHER_URL`, `WALRUS_AGGREGATOR_URL`, `APP_SEAL_MASTER_KEY` |

> [!WARNING]
> Không commit `.env`, API secret, service token hay private key lên Git. `API_KEY_MASTER_KEY` cần là khóa ngẫu nhiên 32 byte cho AES-256-GCM; ví Signer cần có SUI Testnet để trả gas và dùng chung network với `SUI_PACKAGE_ID` / `SUI_ADMIN_CAP_ID`. Không xóa volume hoặc sửa lịch sử Flyway trên database đang dùng.

---

## Khởi động nhanh

### Cách 1: Chạy trọn bộ demo bằng PowerShell

```powershell
powershell -ExecutionPolicy Bypass -File .\test\demo.ps1
```

Script tự kiểm tra cấu hình, khởi động PostgreSQL/Redis/Signer, build và chạy Core + Portal. Để tái sử dụng build sẵn và tạo dữ liệu mẫu kèm kiểm thử acceptance:

```powershell
powershell -ExecutionPolicy Bypass -File .\test\demo.ps1 -SkipBuild -Verify
```

> [!NOTE]
> Cờ `-Verify` tạo tenant/tài khoản demo tại `.demo/accounts.local.json`, gửi giao dịch Sui thật và lưu digest tại `.demo/acceptance.json`. Xem thêm [Demo Guide](docs/Demo_Guide.md).

### Cách 2: Khởi động từng dịch vụ bằng Docker Compose + Next.js

```powershell
# 1. Khởi động hạ tầng & Core API (có thể bỏ stripe-cli nếu không test webhook Stripe local)
docker compose up -d --build postgres redis signer core stripe-cli
docker compose ps
Invoke-RestMethod http://127.0.0.1:8080/actuator/health

# (Tùy chọn) Bật thêm Ollama GPU local để chat demo với MCP Server
docker compose --profile ai up -d ollama

# 2. Chạy Frontend Portal (ở terminal riêng)
cd frontend
npm ci
npm run dev
```

| Dịch vụ | Địa chỉ mặc định |
| :--- | :--- |
| **Web Portal** | <http://127.0.0.1:3000> |
| **Core Health** | <http://127.0.0.1:8080/actuator/health> |
| **Swagger / OpenAPI UI** | <http://127.0.0.1:8080/swagger-ui/index.html> *(trong profile `prod` mặc định tắt; đặt `SWAGGER_ENABLED=true` để bật)* |
| **Signer Health** | <http://127.0.0.1:3002/health> *(ánh xạ `SIGNER_PORT:3001` từ host)* |
| **Ollama AI API** *(profile `ai`)* | <http://127.0.0.1:11434/api/tags> |
| **PostgreSQL / Redis** | `127.0.0.1:5432` / `127.0.0.1:6379` |

---

## Tích hợp SDK và MCP

Merchant sau khi được admin phê duyệt có thể tạo API credentials tại `/merchant/api-keys` (giao diện có sẵn 3 tab copy nhanh: `SDK`, `Chat AI (Ollama)`, và `AI Client (MCP JSON)`).

### 1. Build SDK & MCP Server (Monorepo Local)

```powershell
npm --prefix sdk-ts ci
npm --prefix sdk-ts run build
npm --prefix mcp-server ci
npm --prefix mcp-server run build
```

### 2. Thành phần `@octapoint/mcp-server`

| Nhóm | Thành phần | Mô tả |
| :--- | :--- | :--- |
| **Read Tools (5)** (`FR-17`) | `get_customer_balance`, `list_customer_transactions`, `get_tenant_rules`, `get_tenant_summary`, `list_loyalty_campaigns` | Đọc số dư, lịch sử, quy tắc điểm, tổng quan và chiến dịch của tenant (có `readOnlyHint: true`) |
| **Write Tools 2 bước (6)** (`FR-32`) | `prepare_bonus_grant`/`confirm_bonus_grant`, `prepare_loyalty_campaign`/`confirm_loyalty_campaign`, `prepare_campaign_transition`/`confirm_campaign_transition` | Chỉ mở khi `MCP_WRITE_TOOLS_ENABLED=true`; tạo proposal TTL 5 phút và chỉ thực thi khi `humanApproved=true` |
| **Prompts (2)** | `loyalty_customer_insights`, `campaign_proposal_review` | Phân tích 1 khách hàng (chỉ đọc) & soạn đề xuất chiến dịch (giới hạn tối đa 20 `customerIds`) |
| **Resources (3)** | `octapoint://tenant/rules`, `octapoint://tenant/summary`, `octapoint://tenant/campaigns` | Dữ liệu JSON tĩnh theo tenant để MCP client gắn trực tiếp vào ngữ cảnh |

### 3. Cấu hình AI Client (`stdio` transport)

| Biến | Mô tả |
| :--- | :--- |
| `OCTAPOINT_BASE_URL` | URL Core API (mặc định `http://127.0.0.1:8080`) |
| `OCTAPOINT_API_KEY` | API key của tenant đã phê duyệt (`ak_...`) |
| `OCTAPOINT_API_SECRET` | API secret tương ứng *(chỉ giữ trên tiến trình server/MCP, không đưa lên frontend)* |
| `MCP_WRITE_TOOLS_ENABLED` | Mặc định `false`; đặt `"true"` để bật 6 công cụ ghi `FR-32` |

```json
{
  "mcpServers": {
    "octapoint": {
      "command": "node",
      "args": ["mcp-server/dist/index.js"],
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
> `npm --prefix mcp-server start` (tức `node mcp-server/dist/index.js`) là server JSON-RPC chạy qua `stdio` để host AI (Claude Desktop, Cursor, Antigravity) gọi, không phải khung chat gõ tay trên terminal.

### 4. Chạy Demo API Key & MCP trực tiếp

- **Demo tự động 7 bước + chứng minh chặn `403 INSUFFICIENT_SCOPE`:**
  ```powershell
  npm --prefix mcp-server run demo
  ```
- **Chat tiếng Việt trực tiếp với Ollama GPU (`qwen2.5:3b` trên RTX 3050 / local GPU):**
  ```powershell
  docker compose --profile ai up -d ollama
  npm --prefix mcp-server run demo:ollama
  ```
  *(Hoặc truyền `$env:OCTAPOINT_API_KEY` và `$env:OCTAPOINT_API_SECRET` từ `/merchant/api-keys` để AI thao tác trực tiếp trên cửa hàng thật; thêm `-- --readonly` nếu muốn khóa chỉ đọc.)*

Chi tiết API HMAC, Java SDK, TypeScript SDK và MCP xem thêm tại [mcp-server/README.md](mcp-server/README.md) và [SDK & MCP Guide](docs/SDK_and_MCP_Guide.md).

---

## Kiểm thử

### Chạy toàn bộ pipeline kiểm chứng

```powershell
foreach ($module in @('frontend', 'sdk-ts', 'mcp-server', 'signer')) {
    npm --prefix $module ci
}

powershell -ExecutionPolicy Bypass -File .\test\verify.ps1
```

> [!TIP]
> Dùng `-SkipDockerChecks` nếu chỉ muốn chạy kiểm thử mã nguồn mà không build Sui CLI / Move qua Docker.

### Kiểm thử từng module

| Module | Lệnh kiểm thử |
| :--- | :--- |
| **`backend/`** | `mvn --batch-mode verify` |
| **`sdk-java/`** | `mvn --batch-mode test` |
| **`sdk-ts/`**, **`signer/`** | `npm test && npm run build` |
| **`mcp-server/`** | `npm run typecheck && npm test && npm run build` |
| **`frontend/`** | `npx tsc --noEmit -p tsconfig.json && npm run lint && npm test && npm run build` |
| **`contracts/octapoint_move/`** | `sui move build && sui move test` |

### Integration & Browser E2E

- **PostgreSQL / Redis Integration Tests:** Yêu cầu các biến `OCTAPOINT_TEST_POSTGRES_*` và `OCTAPOINT_TEST_REDIS_*` (xem [Operation Guide](docs/Operation_Guide.md)); nếu chưa cấu hình, các test phụ thuộc môi trường này sẽ được bỏ qua.
- **Browser Acceptance (end-to-end trên trình duyệt):**
  ```powershell
  python scripts/demo-browser.py
  ```
- **Multi-Viewport Responsive Regression (144 checks — 31 routes PC/Mobile & interactive):**
  ```powershell
  python frontend/e2e/verify_responsive_layout.py
  ```

---

## Tài liệu liên quan

| Chủ đề | Tài liệu |
| :--- | :--- |
| Yêu cầu nghiệp vụ & phần mềm | [URD](docs/3.URD/user-requiment-document.md) · [SRS](docs/1.SRS/srs-v1.0.md) |
| Kiến trúc & Database / Move | [Architecture](docs/9.Architecture/architecture-v1.0.md) · [Database & Move Specification](docs/Database_and_Move_Specification.md) |
| API & Bảo mật request | [OpenAPI Spec](backend/src/main/resources/openapi.yaml) · [HMAC Specification](docs/HMAC_SPEC_V1.md) |
| Tích hợp SDK, MCP & Sui CLI | [SDK & MCP Guide](docs/SDK_and_MCP_Guide.md) · [Sui CLI Guide](docs/sui-cli/README.md) |
| Vận hành, Demo & Người dùng | [Operation Guide](docs/Operation_Guide.md) · [Demo Guide](docs/Demo_Guide.md) · [User Manual](docs/User_Manual.md) |
| Kế hoạch & Báo cáo kiểm chứng | [Test Plan & Report](docs/Test_Plan_and_Report.md) · [E2E Runbook](docs/E2E_Runbook.md) · [Verification Scripts](test/README.md) · [Full Proposal Verification](docs/Full_Proposal_Verification_2026-12-05.md) |
