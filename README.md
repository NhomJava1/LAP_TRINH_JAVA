# OctaPoint — Credit-as-a-Service Platform

![Java](https://img.shields.io/badge/Java-25-ED8B00)
![Spring Boot](https://img.shields.io/badge/Backend-Spring%20Boot-6DB33F)
![Next.js](https://img.shields.io/badge/Web-Next.js-000000)
![TypeScript](https://img.shields.io/badge/SDK%20%26%20MCP-TypeScript-3178C6)
![PostgreSQL](https://img.shields.io/badge/Database-PostgreSQL%2015-4169E1)
![Sui](https://img.shields.io/badge/Blockchain-Sui%20Testnet-4DA2FF)

OctaPoint là nền tảng dịch vụ tín dụng và điểm thưởng cho doanh nghiệp, tích hợp Sui Blockchain, SDK cho hệ thống merchant và MCP Server cho AI Agent. Mỗi doanh nghiệp có tenant, API credentials, quy tắc tích/đổi điểm và dữ liệu khách hàng riêng.

Luồng nghiệp vụ chính:

```text
Đăng ký doanh nghiệp → Admin phê duyệt → Cấp API key → Tích/đổi điểm → Settlement lên Sui
```

Kiến trúc triển khai:

```text
Merchant/Admin Portal (Next.js) ── REST + JWT / SSE ──┐
Merchant System ── TypeScript / Java SDK + HMAC ─────┤
AI Agent ── MCP Server ── TypeScript SDK + HMAC ──────┤
                                                   ▼
                                      Core API (Java / Spring Boot)
                                        ├── PostgreSQL: tenant, ledger, outbox
                                        ├── Redis: nonce và rate limit
                                        └── Outbox Worker → Signer → Sui Move
```

## Mục lục

1. [Nguyên tắc triển khai](#nguyên-tắc-triển-khai)
2. [Tính năng chính](#tính-năng-chính)
3. [Cấu trúc dự án](#cấu-trúc-dự-án)
4. [Yêu cầu](#yêu-cầu)
5. [Cấu hình](#cấu-hình)
6. [Khởi động hệ thống](#khởi-động-hệ-thống)
7. [Chạy web](#chạy-web)
8. [Tích hợp SDK và MCP](#tích-hợp-sdk-và-mcp)
9. [Kiểm tra](#kiểm-tra)
10. [Tài liệu liên quan](#tài-liệu-liên-quan)

## Nguyên tắc triển khai

- PostgreSQL là nguồn dữ liệu nghiệp vụ chính; Redis bảo vệ nonce HMAC và giới hạn tần suất request.
- Core xử lý tích/đổi điểm trước, sau đó outbox đồng bộ lên Sui bất đồng bộ. API thành công chưa đồng nghĩa giao dịch đã `SETTLED` trên blockchain.
- Signer giữ khóa ký Sui; portal và SDK merchant không giữ khóa ví của nền tảng.
- Tenant scope và quyền ghi được kiểm tra ở backend. `Idempotency-Key` nhận diện giao dịch nghiệp vụ; nonce chống phát lại từng request.
- Dùng `.env` tại repository root cho môi trường Docker/demo. Không commit `.env`, API secret, service token hoặc private key.
- Dùng database test/demo riêng. Không xóa volume hoặc sửa lịch sử Flyway để bỏ qua lỗi migration trên database đang dùng.

## Tính năng chính

Các mục dưới đây mô tả chức năng đã triển khai đầy đủ trong source và đối chiếu kết quả kiểm chứng tại [Full Proposal Verification — 05/12/2026](docs/Full_Proposal_Verification_2026-12-05.md).

### Merchant và quản lý điểm

- Đăng ký doanh nghiệp, phê duyệt tenant và đăng nhập portal bằng JWT hoặc **Google OIDC + Enoki zkLogin** (hỗ trợ đăng nhập và đăng ký doanh nghiệp mới qua `businessName` ngay trên màn hình đăng nhập).
- Vai trò Admin, Merchant Owner và Staff; hỗ trợ **ma trận phân quyền RBAC** theo từng tenant và **triển khai module động** (`ONCHAIN_POLICY`, v.v.).
- Tạo, xoay vòng và thu hồi API key; phân quyền theo scope.
- Cấp điểm từ giá trị hóa đơn, đổi điểm, tra cứu số dư và lịch sử giao dịch (hỗ trợ phân trang, lọc và export CSV/JSON).
- Cấu hình tỷ lệ tích/đổi điểm, rule versioning, ngưỡng hạng Silver/Gold, hệ số nhân theo hạng, chiến dịch khuyến mãi và **hết hạn điểm FIFO (`EXPIRE`)**.

### Blockchain và settlement

- Move v3 `CreditAccount` và `TenantPolicy` (`TenantCap`, `settle_issue_with_policy`, `settle_redeem_with_policy`, `settle_expire_with_policy`) thực thi on-chain trên Sui; `signer` tự động phát hiện capability và fallback về package v2 khi cần.
- Outbox hỗ trợ multi-worker DB lease, gộp **PTB batching** (tối đa 50 ops/tx), retry và trạng thái `PENDING`, `SETTLED`, `FAILED`, `PAUSED_GAS_QUOTA`.
- Signer hỗ trợ **Enoki Gas Sponsorship** (fallback Local Sponsor), mutual TLS (`SIGNER_MTLS_ENABLED`), Sui gRPC, kiểm tra số dư treasury và đối soát theo từng tài khoản (`accountDiffs`).
- Admin quản lý gas quota, retry settlement, chạy đối soát scoped DB ↔ Sui, và neo hash ledger lên Sui + Walrus.

### SDK, AI Agent và POS Offline-First

- TypeScript SDK và Java SDK ký request HMAC-SHA256, quản lý chiến dịch (`campaigns()`) và xác minh chữ ký webhook (`OctaPointWebhookListener` / `verifyWebhookSignature`).
- TypeScript SDK (`OfflinePosManager`) và backend `/api/portal/offline/*` hỗ trợ **POS Offline-First**: cấp Signed Balance Snapshot, đồng bộ batch ngoại tuyến và phát hiện/giải quyết xung đột số dư.
- MCP Server cung cấp công cụ đọc + công cụ ghi chiến dịch với luồng xác nhận 2 bước (prepare/confirm) cho AI Agent.
- Webhook có chữ ký HMAC; portal nhận cập nhật settlement thời gian thực qua SSE.

### Analytics, Billing, Audit & Bảo mật

- Dashboard tenant/admin, thống kê tích/đổi/hết hạn điểm, hạng khách hàng, **Pre-commit Fraud Hold + Fraud Review** (optimistic locking `RELEASE`/`REJECT`/`DISMISS`), và export audit logs CSV/JSON.
- **Admin Infrastructure & Enoki Monitoring**: giám sát API Gateway TPS, độ trễ `p50`/`p95`/`p99`, tỷ lệ 5xx, hàng đợi Outbox và số dư Enoki/Sui Treasury.
- **Stripe Subscription & Billing**: checkout gói `STARTER`/`GROWTH`/`ENTERPRISE`, webhook Stripe (`stripe-cli` tích hợp sẵn trong Docker Compose), quản lý hóa đơn và dashboard doanh thu Stripe trên Admin Portal.
- **Encrypted Audit Evidence (AES-256-GCM / Seal + Walrus)**: đóng gói manifest kiểm toán mã hóa AES-256-GCM, lưu Walrus/DB, neo hash lên Sui, xác minh mật mã và giải mã JSON trực tiếp trên `/merchant/audit`.
- HMAC-SHA256, chống replay qua Redis, rate limit fail-closed, idempotency và mã hóa API secret bằng AES-GCM.

## Cấu trúc dự án

```text
LAP_TRINH_JAVA/
├── backend/                    Spring Boot Core, Flyway, OpenAPI và kiểm thử
├── frontend/                   Next.js Merchant/Admin Portal
├── sdk-ts/                     TypeScript SDK, ví dụ và kiểm thử HMAC/offline queue
├── sdk-java/                   Java SDK và kiểm thử
├── mcp-server/                 MCP tools cho AI Agent qua SDK
├── signer/                     Dịch vụ ký và gửi giao dịch Sui
├── contracts/octapoint_move/   Move package và kiểm thử smart contract
├── docker/sui/                 Dockerfile cho Sui CLI
├── scripts/                    Helper JavaScript/Python cho demo và browser checks
├── test/                       demo.ps1, verify.ps1 và hướng dẫn chạy
├── docs/                       URD/SRS, UML, kiến trúc, vận hành và báo cáo
├── docker-compose.yml          PostgreSQL, Redis, Signer, Core, Stripe CLI và Sui CLI
├── docker-compose.demo.yml     Override riêng cho kiểm tra demo local
└── .env.example                Mẫu cấu hình; thay placeholder trước khi chạy
```

## Yêu cầu

- Windows 10/11 và PowerShell để dùng các script trong `test/`.
- Docker Desktop và Docker Compose đang hoạt động.
- Node.js 22+ và npm cho frontend, SDK, MCP và Signer.
- Java 25 và Maven để build/kiểm thử backend và Java SDK ngoài Docker.
- Git; Sui CLI có thể chạy qua Docker theo [hướng dẫn Sui](docs/sui-cli/README.md).
- Python và Playwright/Chromium nếu chạy browser acceptance bằng `scripts/demo-browser.py`.

## Cấu hình

PowerShell tại thư mục gốc, chỉ sao chép khi chưa có cấu hình local:

```powershell
if (-not (Test-Path .env)) {
    Copy-Item .env.example .env
}
```

Sửa các giá trị trong `.env` trước khi khởi động:

| Nhóm | Biến cần kiểm tra |
|---|---|
| PostgreSQL | `POSTGRES_DB`, `POSTGRES_USER`, `POSTGRES_PASSWORD` |
| Bảo mật Core | `API_KEY_MASTER_KEY`, `API_KEY_ADMIN_TOKEN`, `JWT_SECRET` |
| Admin bootstrap | `DEFAULT_ADMIN_EMAIL`, `DEFAULT_ADMIN_PASSWORD` |
| Core → Signer | `SIGNER_BASE_URL`, `SIGNER_SERVICE_TOKEN` |
| Sui | `SUI_RPC_URL`, `SUI_PRIVATE_KEY`, `SUI_PACKAGE_ID`, `SUI_MODULE_NAME`, `SUI_ADMIN_CAP_ID`, `SUI_CONTRACT_VERSION` |
| Google OIDC & Enoki | `APP_OIDC_GOOGLE_CLIENT_ID`, `APP_OIDC_GOOGLE_CLIENT_SECRET`, `ENOKI_API_KEY`, `ENOKI_NETWORK` |
| Stripe Billing | `STRIPE_SECRET_KEY`, `STRIPE_WEBHOOK_SECRET`, `STRIPE_PRICE_STARTER`, `STRIPE_PRICE_GROWTH`, `STRIPE_PRICE_ENTERPRISE` |
| Walrus & Seal / Audit | `WALRUS_POC_ENABLED`, `WALRUS_PUBLISHER_URL`, `WALRUS_AGGREGATOR_URL`, `APP_SEAL_MASTER_KEY` |

`API_KEY_MASTER_KEY` nên là khóa ngẫu nhiên 32 byte cho AES-256-GCM. Package v2, AdminCap, ví Signer và RPC phải cùng Sui network; ví Signer cần SUI Testnet để trả gas. Các giá trị mẫu không đủ để chạy live settlement.

Docker Compose thiết lập datasource Core theo nhóm `POSTGRES_*`. Nếu chạy Core ngoài Docker, cấu hình thêm datasource/Redis/Signer theo địa chỉ host tương ứng. Xem [đặc tả database và Move](docs/Database_and_Move_Specification.md) cùng [hướng dẫn Sui](docs/sui-cli/README.md).

## Khởi động hệ thống

### Chạy demo bằng PowerShell

```powershell
powershell -ExecutionPolicy Bypass -File .\test\demo.ps1
```

Script kiểm tra cấu hình, khởi động PostgreSQL/Redis/Signer, tạo database nếu chưa có, build/chạy Core và portal. Database phải là môi trường demo riêng; script không reset database hoặc volume.

Để dùng build hiện có và tạo dữ liệu mẫu qua acceptance:

```powershell
powershell -ExecutionPolicy Bypass -File .\test\demo.ps1 -SkipBuild -Verify
```

`-Verify` tạo tenant/tài khoản mới và gửi giao dịch Sui thật trong môi trường đã cấu hình. Tài khoản mẫu nằm trong `.demo/accounts.local.json`; kết quả và digest ở `.demo/acceptance.json`. Tài khoản admin lấy từ `.env`.

Xem [Demo Guide](docs/Demo_Guide.md) để biết các bước thao tác, webhook demo và giới hạn đối soát khi tái sử dụng Signer với nhiều database.

### Chạy các dịch vụ bằng Docker Compose

Nếu database đã được chuẩn bị và cấu hình Sui hợp lệ:

```powershell
docker compose up -d --build postgres redis signer core stripe-cli
docker compose ps
Invoke-RestMethod http://localhost:8080/actuator/health
```

*(Có thể bỏ `stripe-cli` khỏi lệnh trên nếu không cần forward webhook Stripe local.)*

Chờ các service healthy; Core health trả `status` là `UP` khi sẵn sàng. Lỗi thiếu gas, sai package/AdminCap hoặc Signer chưa cấu hình cần được xử lý trước khi kiểm tra settlement.

| Dịch vụ | Địa chỉ mặc định |
|---|---|
| Portal | <http://localhost:3000> |
| Core health | <http://localhost:8080/actuator/health> |
| Swagger UI | <http://localhost:8080/swagger-ui/index.html> |
| Signer health | <http://localhost:3001/health> |
| PostgreSQL | `localhost:5432` |
| Redis | `localhost:6379` |

Core gọi Signer qua `http://signer:3001` trong mạng Docker. `SIGNER_PORT` cho phép đổi cổng Signer công bố ra host. Health check không thay thế kiểm chứng giao dịch `SETTLED` với digest và số dư on-chain.

## Chạy web

Bỏ qua bước này nếu `test/demo.ps1` đã chạy portal. Để phát triển giao diện, mở terminal riêng:

```powershell
cd frontend
npm ci
npm run dev
```

Mở <http://localhost:3000>. Portal gọi Core qua `NEXT_PUBLIC_API_URL`, mặc định `http://localhost:8080`; portal không kết nối trực tiếp PostgreSQL hoặc giữ khóa Signer.

Để chạy production build ở local, dùng `npm run build` rồi `npm run start` thay cho `npm run dev`. Chỉ chạy một portal trên cùng cổng.

## Tích hợp SDK và MCP

Merchant đăng ký và được admin phê duyệt trước khi tạo API credentials tại `/merchant/api-keys`. API secret dùng ở backend merchant hoặc tiến trình MCP, không đưa vào frontend công khai.

Build TypeScript SDK rồi MCP Server từ repository root:

```powershell
npm --prefix sdk-ts ci
npm --prefix sdk-ts run build
npm --prefix mcp-server ci
npm --prefix mcp-server run build
```

MCP dùng stdio transport. Cấu hình các biến môi trường của tiến trình MCP hoặc MCP client:

| Biến | Ý nghĩa |
|---|---|
| `OCTAPOINT_BASE_URL` | URL Core; mặc định `http://localhost:8080` |
| `OCTAPOINT_API_KEY` | API key của tenant đã được phê duyệt |
| `OCTAPOINT_API_SECRET` | Secret tương ứng, bắt buộc giữ kín |
| `MCP_WRITE_TOOLS_ENABLED` | Mặc định tắt; đặt `true` để đăng ký tools chuẩn bị/xác nhận cấp thưởng |

Sau khi có môi trường phù hợp, chạy `npm --prefix mcp-server start` hoặc cấu hình MCP client gọi `node mcp-server/dist/index.js`. Đọc [SDK & MCP Guide](docs/SDK_and_MCP_Guide.md) để tích hợp TypeScript/Java SDK, HMAC, webhook và quyền công cụ MCP.

## Kiểm tra

### Toàn bộ module

Cài dependencies Node trước lần kiểm thử đầu tiên:

```powershell
foreach ($module in @('frontend', 'sdk-ts', 'mcp-server', 'signer')) {
    npm --prefix $module ci
}

powershell -ExecutionPolicy Bypass -File .\test\verify.ps1
```

Script chạy backend verify, Java SDK tests, TypeScript SDK/MCP/Signer tests và builds, frontend lint/build, Move build/test và Compose config. Dùng `-SkipDockerChecks` nếu muốn bỏ riêng Move/Docker checks; xem [test/README.md](test/README.md).

### Kiểm thử theo module

Chạy từ thư mục tương ứng:

| Module | Lệnh |
|---|---|
| `backend/` | `mvn --batch-mode verify` |
| `sdk-java/` | `mvn --batch-mode test` |
| `sdk-ts/`, `mcp-server/`, `signer/` | `npm ci`, `npm test`, `npm run build` |
| `frontend/` | `npm ci`, `npm run lint`, `npm test`, `npm run build` |
| `contracts/octapoint_move/` | `sui move build`, `sui move test` |

### Integration và acceptance

PostgreSQL/Redis integration tests cần dịch vụ test riêng và các biến `OCTAPOINT_TEST_POSTGRES_*`, `OCTAPOINT_TEST_REDIS_*` theo [hướng dẫn vận hành](docs/Operation_Guide.md). Nếu chưa cấu hình, các test này sẽ bị skip; backend build thành công không chứng minh integration đã chạy.

Sau khi khởi động và seed demo, có thể chạy browser acceptance:

```powershell
python scripts/demo-browser.py
```

Browser acceptance có tạo giao dịch nghiệp vụ và chờ settlement. Kết quả ở `.demo/browser-acceptance.json`, ảnh ở `.demo/screenshots/`. Phân biệt unit/build checks, kiểm tra trình duyệt và live Sui acceptance khi báo cáo kết quả.

## Tài liệu liên quan

| Nhu cầu | Tài liệu |
|---|---|
| Yêu cầu người dùng và phần mềm | [URD](docs/3.URD/user-requiment-document.md), [SRS](docs/1.SRS/srs-v1.0.md) |
| Kiến trúc và luồng dữ liệu | [Architecture](docs/9.Architecture/architecture-v1.0.md) |
| Schema, migration và Move | [Database & Move Specification](docs/Database_and_Move_Specification.md) |
| API và chữ ký request | [OpenAPI](backend/src/main/resources/openapi.yaml), [HMAC Specification](docs/HMAC_SPEC_V1.md) |
| Tích hợp merchant và AI Agent | [SDK & MCP Guide](docs/SDK_and_MCP_Guide.md) |
| Cài Sui CLI, ví và Testnet | [Sui CLI Guide](docs/sui-cli/README.md) |
| Khởi động, vận hành và demo | [Operation Guide](docs/Operation_Guide.md), [Demo Guide](docs/Demo_Guide.md) |
| Kiểm thử và acceptance | [Test Plan](docs/Test_Plan_and_Report.md), [E2E Runbook](docs/E2E_Runbook.md), [PowerShell scripts](test/README.md) |
| Hướng dẫn người dùng | [User Manual](docs/User_Manual.md) |
| Phạm vi thực tế so với đề tài gốc | [Original Proposal Audit — 04/12/2026](docs/Original_Proposal_Audit_2026-12-04.md) |
| Kết quả kiểm chứng có ngày | [Commit Verification — 04/12/2026](docs/Commit_Verification_2026-12-04.md), [Demo Verification — 03/12/2026](docs/Demo_Verification_2026-12-03.md) |

Các báo cáo có ngày phản ánh phiên bản tại thời điểm chạy. Dùng hướng dẫn hiện hành cho lệnh khởi động; không suy diễn kết quả test lịch sử thành nghiệm thu cho mọi thay đổi sau đó.

---

## Cập nhật Hoàn thiện Toàn bộ Dự án (2026-12-05)

Bổ sung hoàn tất toàn bộ yêu cầu đề xuất gốc (giữ nguyên tech stack Java 25 Spring Boot + Next.js 16 + Sui Signer + TypeScript/Java SDKs + MCP Server + Sui Move):
- **Move Smart Contracts (`contracts/octapoint_move`)**: Bổ sung `TenantCap`, `TenantPolicy`, `settle_issue_with_policy`, `settle_redeem_with_policy`, `settle_expire_with_policy` (**12/12 Move tests PASS** qua Docker Sui CLI).
- **Signer (`signer/`)**: Gộp PTB lên tới 50 ops (`/internal/settlements/batch`), Mysten Enoki Sponsor client (`src/enoki.ts`), mutual TLS (`SIGNER_MTLS_ENABLED`), `/internal/treasury`, `/internal/accounts`, `/internal/tenants/policy` (**14/14 tests PASS**).
- **Backend Core (`backend/`, Flyway V1–V13)**: Multi-worker DB outbox lease & PTB batching, Redis `BalanceCacheService`, pre-commit Fraud Hold + optimistic-lock review (`RELEASE`/`REJECT`/`DISMISS`), rule versioning, Governance Dynamic Modules & RBAC matrix, Google OIDC + Enoki zkLogin, Encrypted Audit Evidence (AES-256-GCM + optional Walrus/Seal), Infra Monitoring (TPS/p50/p95/p99), Stripe Admin Billing overview, Offline Balance Snapshots & Batch Conflict Sync (**70/70 tests PASS, 0 skipped** với PostgreSQL 15 + Redis 7 live containers).
- **SDKs & MCP Server**: `OctaPointWebhookListener` + `OfflinePosManager` + campaign methods trên `sdk-ts/` (**26/26 tests PASS**); `campaigns()` & `verifyWebhookSignature` trên `sdk-java/` (**4/4 tests PASS**); 2-step human-confirmed campaign creation/transition tools trên `mcp-server/` (**11/11 tests PASS**).
- **Frontend Portal (`frontend/`)**: Bổ sung `/merchant/audit`, `/merchant/offline`, `/admin/monitoring`, `/admin/billing`, `/admin/modules`; tích hợp OIDC login/identities, server pagination + CSV/JSON export, fraud hold review, scoped reconciliation diffs, rule versions & governance RBAC (**53/53 contract tests PASS**, ESLint 0 errors, Next.js build 28/28 routes).
- Chi tiết ma trận truy vết và ranh giới kiểm chứng sandbox bên thứ ba xem tại [docs/Full_Proposal_Verification_2026-12-05.md](./docs/Full_Proposal_Verification_2026-12-05.md).
