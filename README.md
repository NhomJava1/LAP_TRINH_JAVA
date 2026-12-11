<div align="center">
  <img src="frontend/app/icon.svg" alt="OctaPoint Logo" width="56" height="56" />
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
    Agent["AI Agent"] -->|stdio| MCP["MCP Server<br/>(TypeScript)"]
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
- **Giao diện Responsive đa màn hình:** Toàn bộ 30 route (Public/Auth, Merchant, Admin) tối ưu bố cục từ mobile (`375×812`), tablet (`768×1024`) đến desktop (`1024×768`, `1440×900`) với thanh điều hướng thích ứng và bảng dữ liệu chống tràn.

### Blockchain & Settlement (Sui Move + Signer)
- **Move Smart Contracts (`contracts/octapoint_move`):** `CreditAccount`, `TenantCap`, `TenantPolicy` (`settle_issue_with_policy`, `settle_redeem_with_policy`, `settle_expire_with_policy`) kèm tự động phát hiện capability và fallback v2.
- **Outbox & Signer:** Multi-worker DB lease, gộp **PTB batching** (tối đa 50 ops/tx), tự động retry propagation `getObject`, giải mã `vector<u8>` Base64 từ Sui gRPC, hỗ trợ **Enoki Gas Sponsorship** (fallback Local Sponsor) và **mutual TLS** (`SIGNER_MTLS_ENABLED`).
- **Đối soát & Minh bạch:** Quản lý gas quota, retry settlement kèm liên kết giao dịch **Suiscan**, đối soát DB ↔ Sui theo phạm vi toàn hệ thống hoặc từng tenant (hiển thị chi tiết lệch từng `CreditAccount`), và neo hash sổ cái lên Sui + Walrus.

### SDK, AI Agent & POS Offline-First
- **TypeScript & Java SDK:** Ký request HMAC-SHA256, quản lý chiến dịch (`campaigns()`), xác minh chữ ký webhook (`OctaPointWebhookListener` / `verifyWebhookSignature`).
- **POS Offline-First:** `OfflinePosManager` và `/api/portal/offline/*` cấp Signed Balance Snapshot, đồng bộ lô giao dịch ngoại tuyến và phát hiện/giải quyết xung đột số dư.
- **MCP Server:** Cung cấp công cụ đọc dữ liệu và công cụ ghi chiến dịch theo luồng xác nhận 2 bước (`prepare` → `confirm`) cho AI Agent.
- **Realtime & Webhook:** Webhook có chữ ký HMAC; Portal nhận cập nhật trạng thái settlement thời gian thực qua SSE.

### Bảo mật, Billing & Giám sát
- **Bảo mật tầng Core:** `RequestPathSanitizer` chặn path mã hóa/traversal trên toàn bộ filter, cưỡng chế ranh giới tenant fail-closed, validate `X-Correlation-Id` (chống JSON injection), kiểm tra đầy đủ claims JWT (`iss`/`aud`/`nbf`/`jti`/`ver`, `exp <= now`), thu hồi token (`POST /api/portal/auth/logout`, `TokenRevocationStore`), kiểm tra trạng thái khóa tài khoản (Flyway `V14`), mã hóa API secret bằng AES-256-GCM.
- **Stripe Subscription & Billing:** Checkout gói `STARTER` / `GROWTH` / `ENTERPRISE`, xác minh chữ ký webhook kèm băm payload chống xung đột (Flyway `V15`), khóa bi quan (pessimistic locking) theo tenant, dashboard doanh thu Admin và hỗ trợ `stripe-cli` local.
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
├── mcp-server/                 # MCP Server (stdio) cho AI Agent
├── docker/sui/                 # Dockerfile cho Sui CLI
├── scripts/                    # Script demo & browser acceptance (Node.js / Python)
├── test/                       # demo.ps1, verify.ps1 và hướng dẫn chạy
├── docs/                       # URD, SRS, Architecture, OpenAPI/HMAC spec, Operation & Demo guides
├── docker-compose.yml          # PostgreSQL, Redis, Signer, Core, Stripe CLI, Sui CLI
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
Invoke-RestMethod http://localhost:8080/actuator/health

# 2. Chạy Frontend Portal (ở terminal riêng)
cd frontend
npm ci
npm run dev
```

| Dịch vụ | Địa chỉ mặc định |
| :--- | :--- |
| **Web Portal** | <http://localhost:3000> |
| **Core Health** | <http://localhost:8080/actuator/health> |
| **Swagger / OpenAPI UI** | <http://localhost:8080/swagger-ui/index.html> |
| **Signer Health** | <http://localhost:3001/health> *(hoặc cổng `SIGNER_PORT` trên host)* |
| **PostgreSQL / Redis** | `localhost:5432` / `localhost:6379` |

---

## Tích hợp SDK và MCP

Merchant sau khi được admin phê duyệt có thể tạo API credentials tại `/merchant/api-keys`.

```powershell
npm --prefix sdk-ts ci
npm --prefix sdk-ts run build
npm --prefix mcp-server ci
npm --prefix mcp-server run build
```

Cấu hình biến môi trường cho MCP Server (`stdio` transport) trước khi chạy `npm --prefix mcp-server start` hoặc khai báo `node mcp-server/dist/index.js` trong MCP client:

| Biến | Mô tả |
| :--- | :--- |
| `OCTAPOINT_BASE_URL` | URL Core API (mặc định `http://localhost:8080`) |
| `OCTAPOINT_API_KEY` | API key của tenant đã phê duyệt |
| `OCTAPOINT_API_SECRET` | API secret tương ứng *(chỉ dùng phía server/tiến trình MCP, không đưa lên frontend)* |
| `MCP_WRITE_TOOLS_ENABLED` | Mặc định `false`; đặt `true` để bật công cụ ghi 2 bước (prepare/confirm) |

Chi tiết tích hợp TypeScript/Java SDK, HMAC và webhook xem tại [SDK & MCP Guide](docs/SDK_and_MCP_Guide.md).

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
- **Multi-Viewport Responsive Regression (26 routes × 4 viewports):**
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
