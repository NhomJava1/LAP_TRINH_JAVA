# Demo thực tế OctaPoint

## Khởi động

Chỉ dùng **một file `.env` ở thư mục gốc**, tạo từ `.env.example` khi cài mới. Điền thông tin PostgreSQL, admin, các khóa bảo mật và Sui v2 đã publish. Signer cần đúng AdminCap, ví có gas testnet và RPC cùng network. Không đưa `.env` lên Git.

Database demo phải được cấu hình bằng `POSTGRES_DB` riêng. Không trỏ vào database legacy chưa nâng cấp; script không sửa lịch sử Flyway hoặc xóa volume.

Trên Windows, cài Docker Desktop, Java 25/Maven và Node.js 22+, rồi chạy từ thư mục gốc:

```powershell
powershell -ExecutionPolicy Bypass -File .\test\demo.ps1
```

Script kiểm tra cấu hình, khởi động/build PostgreSQL, Redis, Signer, Core, tạo database nếu chưa có và chạy frontend. Script tự cài dependency frontend khi thiếu; chế độ `-Verify` cũng cài SDK/MCP khi thiếu. Signer được cài bên trong Docker. Muốn dùng bản build hiện có:

```powershell
powershell -ExecutionPolicy Bypass -File .\test\demo.ps1 -SkipBuild
```

- Portal: http://localhost:3000/login
- Core health: http://localhost:8080/actuator/health
- Admin: dùng `DEFAULT_ADMIN_EMAIL` / `DEFAULT_ADMIN_PASSWORD` trong `.env`.
- Signer: Core dùng `http://signer:3001` trong Docker; `SIGNER_PORT` chỉ là cổng công bố ra host.

## Dữ liệu mẫu và kiểm tra chức năng

```powershell
powershell -ExecutionPolicy Bypass -File .\test\demo.ps1 -SkipBuild -Verify
```

Mỗi lần chạy tạo doanh nghiệp và tài khoản mẫu mới, không xóa dữ liệu cũ. Kết quả:

- `.demo/accounts.local.json`: email owner, STAFF và mật khẩu mẫu.
- `.demo/acceptance.json`: kết quả từng nhóm chức năng và digest thật.
- `.demo/portal.log`: log frontend nếu script đã khởi động server.

Bộ kiểm tra chạy trong cùng network namespace với Core để kiểm tra webhook loopback. Chỉ cấu hình demo cho phép localhost; địa chỉ private/reserved khác vẫn bị chặn. Kết thúc kiểm tra, receiver tạm dừng và webhook tạm được gỡ; cấu hình URL webhook thật của merchant để nhận sự kiện trong phiên demo thủ công.

| Nhóm | Nội dung kiểm tra |
|---|---|
| Tenant | Đăng ký, PENDING, từ chối, duyệt và tạm khóa |
| API key/HMAC | Scope READ, xoay vòng, thu hồi, nonce replay, chữ ký sai |
| Quyền | STAFF xem dữ liệu, không được ghi; dữ liệu/key cách ly giữa tenant |
| Điểm | SDK và Portal cấp/đổi điểm, idempotency, không đủ số dư |
| Rule/hạng | BRONZE → SILVER → GOLD; hệ số 1.2 và 1.5 |
| Settlement | SETTLED có digest thật, SSE và webhook sau settlement |
| Webhook | Xác thực HMAC, lỗi receiver, thử lại và giao thành công |
| Gas quota | Tạm dừng khi hết quota, admin retry, tăng quota và tiếp tục |
| Analytics | Thống kê, cảnh báo cấp điểm lớn, audit và metrics |
| Billing | Đổi ba gói cước; hóa đơn dự tính, chế độ SIMULATED |
| MCP | Bốn công cụ đọc; chuẩn bị thưởng, hủy, xác nhận cấp thưởng và chặn dùng lại token |
| Admin Sui | Neo hash ledger và tạo báo cáo đối soát |

Sau khi cấp 100 điểm, cấp thêm 120 điểm ở SILVER, cấp 15 điểm ở GOLD rồi đổi 30 điểm, khách `C1` còn **205 điểm**. Khách `C2` dùng để demo quota; khách `C3` dùng để tạo cảnh báo. Xem giao dịch và liên kết Sui Explorer tại `/merchant/history`.

Đối soát hiện so sánh toàn bộ account của Signer với ledger trong database. Nếu dùng lại Signer với database khác, `MISMATCH_ALERT` có thể xuất hiện vì ví còn account của các phiên trước; không diễn giải nó thành `MATCHED`. Muốn đối soát một môi trường độc lập, dùng Signer/package riêng cho môi trường đó.

## Demo trên giao diện

1. Đăng nhập owner từ `.demo/accounts.local.json`, xem tổng quan và lịch sử.
2. Vào **Tạo giao dịch**, dùng Customer ID mới và Order ID mới để cấp/đổi điểm.
3. Xem **Quy tắc & hạng**, **API key**, **Phân tích & cảnh báo**, **Cài đặt**.
4. Đăng nhập STAFF để chứng minh chế độ chỉ đọc.
5. Đăng nhập admin để xem tenant, quota, settlement, audit, báo cáo đối soát và neo hash.

## Kiểm thử mã nguồn

```powershell
powershell -ExecutionPolicy Bypass -File .\test\verify.ps1
```

PostgreSQL/Redis integration tests chỉ chạy khi khai báo các biến `OCTAPOINT_TEST_POSTGRES_*` và `OCTAPOINT_TEST_REDIS_*` cho dịch vụ test riêng. Không dùng database nghiệp vụ để thay cho database test.

Thư mục `.demo`, `.planning`, `.superpowers`, cache Maven, `node_modules`, build output và cấu hình local được Git bỏ qua. Tài liệu kiến trúc và báo cáo kiểm chứng có ngày được giữ lại.
