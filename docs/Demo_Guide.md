# Demo thực tế OctaPoint

## Khởi động

Chỉ dùng **một file `.env` ở thư mục gốc**, tạo từ `.env.example` khi cài mới. Điền thông tin PostgreSQL, admin, các khóa bảo mật và Sui v2 đã publish. Signer cần đúng AdminCap, ví có gas testnet và RPC cùng network. Không đưa `.env` lên Git.

Database demo phải được cấu hình bằng `POSTGRES_DB` riêng. Không trỏ vào database legacy chưa nâng cấp; script không sửa lịch sử Flyway hoặc xóa volume.

Trên Windows, cài Docker Desktop, Java 25/Maven và Node.js 22+, rồi khởi động trực tiếp từ thư mục gốc:

```powershell
docker compose up -d --build postgres redis signer core stripe-cli
Invoke-RestMethod http://127.0.0.1:8080/actuator/health
```

Mở một cửa sổ PowerShell khác để chạy Frontend Portal:

```powershell
cd frontend
npm ci
npm run dev
```

- Portal: http://localhost:3000/login
- Core health: http://localhost:8080/actuator/health
- Admin: dùng `DEFAULT_ADMIN_EMAIL` / `DEFAULT_ADMIN_PASSWORD` trong `.env`.
- Signer: Core dùng `http://signer:3001` trong Docker; `SIGNER_PORT` chỉ là cổng công bố ra host.

## Kịch bản kiểm tra chức năng chạy tay

Thực hiện trực tiếp trên Web Portal (`http://localhost:3000`) và AI Client kết nối `@octapoint/mcp-server` (`stdio`):

| Nhóm | Nội dung kiểm tra |
|---|---|
| Tenant | Đăng ký tại `/register`, duyệt/từ chối/tạm khóa tại `/admin/tenants` |
| API key/HMAC | Tạo key (`READ` / `ISSUE,REDEEM,READ`), xoay vòng, thu hồi tại `/merchant/api-keys` |
| Quyền | Tạo tài khoản `STAFF` để chứng minh chế độ chỉ đọc; dữ liệu/key cách ly giữa tenant |
| Điểm & QR | Dùng ví `/c/<tenant-slug>` tạo mã QR động `opqr1`, quét/cấp/đổi điểm tại `/merchant/transactions` |
| Rule/hạng | Cấu hình `1000 VND = 1 điểm`, hạng BRONZE → SILVER → GOLD (1.2x / 1.5x) tại `/merchant/rule-config` |
| Settlement | Kiểm tra `SETTLED`, mã `txDigest` và liên kết Suiscan tại `/merchant/history` & `/admin/settlements` |
| Webhook | Cấu hình URL webhook tại `/merchant/settings` để nhận sự kiện kèm chữ ký HMAC |
| Gas quota | Theo dõi quota, admin retry và tăng quota tại `/admin/tenants` & `/admin/settlements` |
| Analytics | Thống kê, cảnh báo cấp điểm lớn, giải mã audit evidence tại `/merchant/analytics` & `/merchant/audit` |
| Billing & Modules | Nâng cấp gói, auto-cancel checkout sau 5 phút, Admin cấp gói tại `/admin/billing` và duyệt module tại `/admin/modules` |
| MCP | Kết nối `mcp-server/dist/index.js` vào AI Client, gọi 5 công cụ đọc và luồng 2 bước `prepare`/`confirm` (`FR-32`) |
| Admin Sui | Neo hash ledger (`/admin/anchors`) và chạy đối soát DB ↔ Sui (`/admin/reconciliation`) |

Đối soát hiện so sánh toàn bộ account của Signer với ledger trong database. Nếu dùng lại Signer với database khác, `MISMATCH_ALERT` có thể xuất hiện vì ví còn account của các phiên trước; không diễn giải nó thành `MATCHED`. Muốn đối soát một môi trường độc lập, dùng Signer/package riêng cho môi trường đó.

## Demo trên giao diện

1. Vào `/register` đăng ký cửa hàng mới, sau đó đăng nhập Admin để duyệt tại `/admin/tenants` (và có thể cấp gói/bật module tại `/admin/billing`, `/admin/modules`).
2. Đăng nhập owner vào `/merchant/transactions` (hoặc quét QR `opqr1` từ ví `/c/<tenant-slug>`) để cấp/đổi điểm.
3. Xem **Quy tắc & hạng**, **API key**, **Phân tích & cảnh báo**, **Cài đặt**.
4. Đăng nhập STAFF để chứng minh chế độ chỉ đọc.
5. Đăng nhập admin để xem tenant, quota, settlement, audit, báo cáo đối soát và neo hash.

## Kiểm thử mã nguồn

```powershell
powershell -ExecutionPolicy Bypass -File .\test\verify.ps1
```

PostgreSQL/Redis integration tests chỉ chạy khi khai báo các biến `OCTAPOINT_TEST_POSTGRES_*` và `OCTAPOINT_TEST_REDIS_*` cho dịch vụ test riêng. Không dùng database nghiệp vụ để thay cho database test.

Thư mục `.demo`, `.planning`, `.superpowers`, cache Maven, `node_modules`, build output và cấu hình local được Git bỏ qua. Tài liệu kiến trúc và báo cáo kiểm chứng có ngày được giữ lại.
