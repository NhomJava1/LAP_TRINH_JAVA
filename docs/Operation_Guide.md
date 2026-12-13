# Hướng dẫn Vận hành & Kịch bản Demo End-to-End — OctaPoint MVP

Tài liệu này mô tả cách khởi chạy toàn bộ hệ thống **OctaPoint (Credit-as-a-Service trên Sui Blockchain)** và kịch bản demo 10 bước từ Portal đến SDK, MCP và Sui Testnet Explorer.

---

## 1. Các dịch vụ và cổng mặc định

| Dịch vụ | Công nghệ | URL / Port | Vai trò |
|---|---|---|---|
| **Frontend Portal** | Next.js 16 / React 19 | http://localhost:3000 | Cổng Merchant & System Admin |
| **Backend Core** | Spring Boot 3.5.16 / Java 25 | http://localhost:8080 | API nghiệp vụ, Auth, HMAC, Ledger, Outbox Worker |
| **Swagger / OpenAPI** | springdoc-openapi | http://localhost:8080/swagger-ui.html | Tài liệu API tương tác |
| **Signer Service** | Node.js / TypeScript (`@mysten/sui`) | http://localhost:3001 | Ký và gửi giao dịch lên Sui Testnet |
| **PostgreSQL 15** | Docker Compose (`octapoint_postgres`) | `localhost:5432` | Nguồn dữ liệu có thẩm quyền (SSOT) |
| **Redis 7** | Docker Compose (`octapoint_redis`) | `localhost:6379` | Lưu HMAC nonce chống replay và bộ đếm rate limit |

---

## 2. Khởi chạy toàn bộ hệ thống

### Bước 1: Chuẩn bị môi trường
- Cấu hình file `.env` tại thư mục gốc (copy từ `.env.example` nếu chưa có). Compose chạy Core với production profile và yêu cầu `SETTLEMENT_MODE=LIVE`; không chuyển sang `MOCK` khi chạy stack này.
- Chế độ mock chỉ dành cho backend test profile và các kiểm thử cô lập; khi Testnet gián đoạn, giữ settlement ở trạng thái chờ và chạy lại acceptance sau khi dịch vụ phục hồi.
- Nếu chạy chế độ `LIVE`, đặt `SUI_PRIVATE_KEY`, `SUI_PACKAGE_ID`, `SUI_ADMIN_CAP_ID` và `SUI_CONTRACT_VERSION=v2` trong `.env` gốc; bảo đảm ví Signer có SUI Testnet làm gas. Compose truyền cấu hình này vào Signer.

### Bước 2: Khởi động Backend Stack bằng Docker Compose
```powershell
docker compose up -d --build postgres redis signer core
```
Kiểm tra sức khỏe Backend:
```powershell
curl http://localhost:8080/actuator/health
```

### Bước 3: Khởi động Frontend Portal
```powershell
cd frontend
npm ci
npm run dev
```
Mở trình duyệt tại http://localhost:3000.

---

## 3. Tài khoản Admin khởi tạo
- Email và mật khẩu lấy từ `DEFAULT_ADMIN_EMAIL` và `DEFAULT_ADMIN_PASSWORD` trong `.env` gốc.
- Đổi mật khẩu mẫu trước khi khởi động môi trường dùng chung; không dùng thông tin đăng nhập kiểm thử trong production.

---

## 4. Kịch bản Demo 10 bước (10 phút)

| Bước | Vai trò | Thao tác trên hệ thống | Kết quả kiểm chứng |
|---|---|---|---|
| **1** | Merchant | Vào `/register`, đăng ký doanh nghiệp **"Siêu thị A"** | Tenant tạo thành công ở trạng thái `PENDING` |
| **2** | Admin | Đăng nhập `/login` bằng tài khoản bootstrap đã cấu hình trong `.env`, vào `/admin/tenants`, bấm **Duyệt** | Tenant chuyển sang `APPROVED`, ghi vào Audit Log |
| **3** | Merchant | Đăng nhập tài khoản Merchant, vào `/merchant/api-keys` tạo API Key + vào `/merchant/rule-config` lưu `1000 VND = 1 điểm` | Secret chỉ hiển thị 1 lần; rule được lưu PostgreSQL |
| **4** | Developer / SDK | Gọi `client.issue` cho khách `C1` với đơn hàng `100.000 VND` | Cấp `100` điểm, `settlementStatus = PENDING`, `chainSeq = 0` |
| **5a** | Tester / SDK | Gửi lại request với **cùng `Idempotency-Key`**, timestamp/nonce mới | Trả về đúng `transactionId` cũ, số dư giữ nguyên `100` |
| **5b** | Tester / SDK | Phát lại **đúng nguyên** request đã ký (cùng `X-OP-Nonce`) | Bị chặn `HTTP 401 AUTH_NONCE_REUSED` |
| **5c** | Tester / SDK | Sửa chữ ký `X-OP-Signature` sai | Bị chặn `HTTP 401 AUTH_INVALID_SIGNATURE`, ghi Audit Log |
| **6** | Developer / SDK | Gọi `redeem(30)` rồi gọi `redeem(100)` | `redeem(30)` thành công còn `70`; `redeem(100)` bị từ chối `HTTP 422 INSUFFICIENT_BALANCE` |
| **7** | Merchant | Mở `/merchant/history`, bấm **Làm mới trạng thái** | Thấy số dư `70`, lịch sử `ISSUE` & `REDEEM` chuyển từ `PENDING` → `SETTLED` |
| **8** | Cả nhóm | Bấm vào link `txDigest` trên giao diện | Mở Sui Testnet Explorer hiển thị transaction thực tế |
| **9** | Admin | Mở `/admin` và `/admin/audit-logs` | Thấy tổng số tenant, giao dịch, trạng thái settlement & lịch sử bảo mật |
| **10** | AI / MCP | Tạo API Key scope `READ` tại `/merchant/api-keys`, kết nối `mcp-server/dist/index.js` vào AI Client (`MCP_WRITE_TOOLS_ENABLED=false`) | AI Assistant truy vấn được số dư/lịch sử/rule qua MCP; lệnh ghi bằng key `READ` bị chặn `403 INSUFFICIENT_SCOPE` |

---

## 5. Kiểm thử tích hợp TypeScript SDK & MCP Server

Sau khi chạy Docker Compose (`postgres`, `redis`, `signer`, `core`), bạn có thể build và tích hợp trực tiếp vào ứng dụng POS hoặc AI Client:

```powershell
# Build TypeScript SDK
npm --prefix sdk-ts ci
npm --prefix sdk-ts run build

# Build và kiểm tra CLI của MCP Server
npm --prefix mcp-server ci
npm --prefix mcp-server run build
node mcp-server/dist/index.js --help
```

Khi cấu hình trên AI Client (Claude Desktop, Cursor, Antigravity), truyền `OCTAPOINT_BASE_URL`, `OCTAPOINT_API_KEY`, và `OCTAPOINT_API_SECRET` tạo từ `/merchant/api-keys`. Đặt `MCP_WRITE_TOOLS_ENABLED="true"` chỉ khi muốn bật 6 tool ghi 2 bước (`FR-32`).

### Tính năng mở rộng Should & Could trên Portal & Admin
- **Merchant Portal**:
  - `/merchant/analytics`: Thống kê tích/đổi điểm theo ngày (`FR-19`) & cảnh báo gian lận (`FR-22`).
  - `/merchant/rule-config`: Hạn sử dụng điểm & hệ số nhân hạng Silver / Gold (`FR-18`).
  - `/merchant/history`: Kết nối realtime Server-Sent Events (`/api/portal/events/stream`, `FR-23`).
  - `/merchant/settings`: Cấu hình HMAC Webhook (`FR-28`), tài khoản `STAFF` chỉ đọc (`FR-31`), gói cước SaaS & hóa đơn tạm tính (`FR-20`).
- **Admin Portal**:
  - `/admin`: Xem Micrometer metrics (`NFR-06`), chạy **Đối soát On-Chain vs DB** (`POST /api/admin/reconcile`, `FR-29`) và **Neo Hash Ledger lên Sui** (`POST /api/admin/anchors`, `FR-30`).
  - `/admin/tenants`: Điều chỉnh **Gas Quota (MIST)** cho từng tenant và tự động mở khóa các event `PAUSED_GAS_QUOTA` (`FR-27`).

---

## 6. Chạy kiểm thử tự động (CI & Local)

- Cài dependencies của các module Node bằng `npm ci` trước lần chạy đầu tiên. Để chạy PostgreSQL/Redis integration tests, dùng một PostgreSQL database dùng riêng cho kiểm thử và Redis dùng riêng; không trỏ các biến này vào database sản xuất:
  ```powershell
  $env:OCTAPOINT_TEST_POSTGRES_URL = "jdbc:postgresql://localhost:5432/octapoint_test"
  $env:OCTAPOINT_TEST_POSTGRES_USER = "octapoint_test"
  $env:OCTAPOINT_TEST_POSTGRES_PASSWORD = "<test-password>"
  $env:OCTAPOINT_TEST_REDIS_HOST = "localhost"
  $env:OCTAPOINT_TEST_REDIS_PORT = "6379"
  ```
- Có thể chạy toàn bộ ma trận bên dưới bằng `./test/verify.ps1` từ thư mục gốc. Cần Java 25, Node.js 22, Docker đang chạy và dependencies của các module Node đã được cài.
- **Backend (Unit + ArchUnit + Integration + Should/Could + NFR-03 Concurrency):**
  ```powershell
  cd backend
  mvn --batch-mode verify
  ```
- **Java 25 SDK (`FR-25`):**
  ```powershell
  docker run --rm -v octapoint-m2:/root/.m2 -v "${PWD}/sdk-java:/workspace" -w /workspace maven:3.9-eclipse-temurin-25 mvn --batch-mode test
  ```
- **TypeScript SDK (`FR-26`, `FR-28`):** `cd sdk-ts && npm test && npm run build`
- **MCP Server (`FR-17`, `FR-32`):** `cd mcp-server && npm test && npm run build`
- **Sui Signer (`FR-26`, `FR-29`, `FR-30`):** `cd signer && npm test && npm run build`
- **Move Contract:**
  ```powershell
  docker build -f docker/sui/Dockerfile -t octapoint-sui-cli .
  docker run --rm -v "${PWD}/contracts:/workspace/contracts" -w /workspace/contracts/octapoint_move octapoint-sui-cli move build
  docker run --rm -v "${PWD}/contracts:/workspace/contracts" -w /workspace/contracts/octapoint_move octapoint-sui-cli move test
  ```
- **Frontend:** `cd frontend && npm run lint && npm run build`
- **Load Test hiệu năng `NFR-01` (20 VU × 1.000 request/endpoint, yêu cầu Docker stack đang chạy):**
  ```powershell
  cd sdk-ts
  npm run benchmark
  ```

---

## 7. Danh mục Tài liệu Hệ thống (Task Package 5)

| Tài liệu | Nội dung |
|---|---|
| [SDK_and_MCP_Guide.md](./SDK_and_MCP_Guide.md) | Hướng dẫn HMAC ADR-0003, TypeScript SDK, Java 25 SDK và MCP Server (`FR-17`, `FR-32`) |
| [Database_and_Move_Specification.md](./Database_and_Move_Specification.md) | Đặc tả PostgreSQL Flyway `V1`–`V7` và Move Smart Contract `octapoint.move` |
| [Test_Plan_and_Report.md](./Test_Plan_and_Report.md) | Kế hoạch kiểm thử, ma trận xác minh FR/NFR và báo cáo Load Test `NFR-01` |
| [User_Manual.md](./User_Manual.md) | Hướng dẫn sử dụng Portal cho Merchant Owner, Staff và System Admin |
| [Future_Work_Architecture.md](./Future_Work_Architecture.md) | Kiến trúc định hướng `v2.0` (`FR-16` zkLogin/Enoki, `FR-21` Walrus/Seal, `FR-24` ClickHouse CDC, Mainnet) |
| [Project_Completion_Status_2026-12-02.md](./Project_Completion_Status_2026-12-02.md) | Quyết định giữ tech stack hiện có, kết quả kiểm chứng và giới hạn nghiệm thu |
| [Project_Completion_Followup_2026-12-03.md](./Project_Completion_Followup_2026-12-03.md) | Các sửa đổi sau rà soát, kết quả kiểm thử và xác nhận còn lại |

---

## 8. Cập nhật Tính năng Mở rộng Portal & Vận hành Nâng cao

### Biến môi trường Tùy chọn mới (`.env.example`)
- **Signer mTLS & Enoki**: `SUI_NETWORK`, `ENOKI_API_KEY`, `ENOKI_BASE_URL`, `SIGNER_MTLS_ENABLED`, `SIGNER_MTLS_CERT_PATH`, `SIGNER_MTLS_KEY_PATH`, `SIGNER_MTLS_CA_PATH`.
- **Google OIDC / zkLogin**: `APP_OIDC_GOOGLE_CLIENT_ID`, `APP_OIDC_GOOGLE_CLIENT_SECRET`, `APP_OIDC_GOOGLE_REDIRECT_URI`, `APP_OIDC_ENOKI_API_KEY`.
- **Walrus / Seal & Cache & Stripe**: `WALRUS_PUBLISHER_URL`, `WALRUS_AGGREGATOR_URL`, `APP_WALRUS_POC_ENABLED`, `APP_SEAL_MASTER_KEY`, `APP_CACHE_BALANCE_ENABLED`, `STRIPE_SECRET_KEY`, `STRIPE_WEBHOOK_SECRET`, `STRIPE_PRICE_PRO`, `STRIPE_PRICE_ENTERPRISE`.

### Màn hình Portal & Admin Mới
- **Merchant Portal**: `/merchant/audit` (Gói bằng chứng kiểm toán mã hóa AES-256-GCM & xác minh Walrus/Sui), `/merchant/offline` (Cấp Balance Snapshot cho POS offline & đối soát lô đồng bộ).
- **Admin Portal**: `/admin/monitoring` (TPS gateway, p50/p95/p99 latency, outbox lag & Enoki gas treasury), `/admin/billing` (Tổng hợp doanh thu & subscription Stripe), `/admin/modules` (Duyệt/triển khai module động & chỉnh sửa ma trận RBAC).
