# OctaPoint — Credit-as-a-Service

Nền tảng điểm thưởng đa doanh nghiệp: Java 25/Spring Boot xử lý nghiệp vụ, PostgreSQL lưu sổ cái, Redis bảo vệ HMAC và Signer đưa giao dịch lên Sui. Portal dùng Next.js; SDK Java/TypeScript và MCP hỗ trợ tích hợp merchant.

## Chạy demo thực tế

Cần Docker Desktop đang chạy, Node.js 22+ và Java 25/Maven cho kiểm thử. Cấu hình duy nhất nằm ở **`.env` tại thư mục gốc**, theo mẫu `.env.example`. Điền khóa bảo mật, tài khoản admin, database demo riêng và thông tin Sui v2 đã publish; ví Signer cần gas trên đúng network.

```powershell
# Từ thư mục gốc; build và khởi động dịch vụ + portal
powershell -ExecutionPolicy Bypass -File .\test\demo.ps1

# Tạo dữ liệu mẫu và kiểm tra các nhóm chức năng qua API thật/Sui
powershell -ExecutionPolicy Bypass -File .\test\demo.ps1 -SkipBuild -Verify
```

Mở **http://localhost:3000/login**. Tài khoản owner/STAFF mẫu được lưu trong `.demo/accounts.local.json`; tài khoản admin lấy từ `DEFAULT_ADMIN_*` trong `.env`. Kết quả kiểm chứng nằm ở `.demo/acceptance.json`.

Xem [hướng dẫn demo](docs/Demo_Guide.md) để thao tác trên giao diện, xem phạm vi kiểm tra và các giới hạn hiện tại. Billing là hóa đơn dự tính `SIMULATED`; settlement dùng giao dịch Sui thật. Báo cáo đối soát có thể cảnh báo chênh lệch nếu tái sử dụng Signer cho nhiều database.

## Cấu trúc

| Thư mục | Vai trò |
|---|---|
| `backend/` | Spring Boot, Flyway, nghiệp vụ và outbox settlement |
| `frontend/` | Portal Merchant Owner, STAFF và Admin |
| `sdk-ts/`, `sdk-java/` | SDK HMAC cho merchant |
| `mcp-server/` | MCP chỉ đọc và luồng cấp thưởng cần xác nhận |
| `signer/` | Dịch vụ ký và gửi giao dịch Sui |
| `contracts/octapoint_move/` | Package Move chính thức và kiểm thử |
| `test/` | PowerShell entry points để chạy demo và kiểm thử |
| `scripts/` | Cấu hình, kiểm tra demo API và browser |
| `docs/` | Kiến trúc, API, hướng dẫn, báo cáo có ngày |

Artifact demo, file cấu hình local, cache và output build được Git bỏ qua. Không commit `.env`, khóa ví, API secret hoặc token.

## Chạy thủ công

```powershell
docker compose up -d --build postgres redis signer core
npm.cmd --prefix frontend ci
npm.cmd --prefix frontend run build
npm.cmd --prefix frontend run start
```

Core: http://localhost:8080; Signer dùng địa chỉ nội bộ `http://signer:3001`. Dùng `.\test\demo.ps1` nếu database demo chưa tồn tại trong volume PostgreSQL hiện có. Script demo không xóa database hoặc sửa lịch sử Flyway để bỏ qua lỗi.

## Kiểm thử

```powershell
powershell -ExecutionPolicy Bypass -File .\test\verify.ps1
```

Các lệnh tương đương theo module:

| Module | Lệnh |
|---|---|
| Backend | `mvn --batch-mode verify` |
| Java SDK | `mvn --batch-mode test` |
| TypeScript SDK, MCP, Signer | `npm ci`, `npm test`, `npm run build` |
| Frontend | `npm ci`, `npm run lint`, `npm run build` |
| Move | `sui move build`, `sui move test` |

PostgreSQL/Redis integration tests cần biến môi trường `OCTAPOINT_TEST_POSTGRES_*` và `OCTAPOINT_TEST_REDIS_*` trỏ đến dịch vụ test riêng. Kiểm tra trình duyệt tùy chọn sau khi seed demo: `python scripts/demo-browser.py` (cần Playwright và Chromium).

## Tài liệu

- [Hướng dẫn sử dụng](docs/User_Manual.md)
- [Vận hành](docs/Operation_Guide.md)
- [API contract](backend/src/main/resources/openapi.yaml)
- [SDK và MCP](docs/SDK_and_MCP_Guide.md)
- [Kiến trúc](docs/9.Architecture/architecture-v1.0.md)
- [HMAC specification](docs/HMAC_SPEC_V1.md)

Các báo cáo có ngày ghi lại kết quả tại thời điểm chạy; hướng dẫn demo hiện tại là `docs/Demo_Guide.md`.
