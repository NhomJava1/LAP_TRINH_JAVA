# Kiểm chứng demo sau dọn dẹp — 03/12/2026

## Thay đổi

- Chỉ còn cấu hình runtime `.env` ở root; cấu hình phụ E2E đã được hợp nhất và xóa. Bản cũ được backup local trong thư mục Git bỏ qua.
- Xóa thư mục Move trùng rỗng; package chính thức ở `contracts/octapoint_move`. Gom ảnh/script UI tạm vào `.demo/ui-review`.
- Thêm `.dockerignore` để loại secrets, cache và build output khỏi build context; bổ sung ignore artifact local.
- Đưa script demo ra `scripts/`, thêm `demo.ps1` để khởi động có kiểm tra sẵn sàng, dùng database riêng và không sửa Flyway history.
- Sửa hóa đơn tháng: đếm đầy đủ giao dịch của tenant trong khoảng tháng UTC, thay vì lấy tối đa 100 giao dịch lịch sử. Test hồi quy tái hiện 125 → 100 trước sửa, đạt 125 sau sửa, kiểm tra cả biên tháng và tenant khác.

## Kiểm thử mã nguồn

`verify.ps1` đạt đầy đủ trên PostgreSQL/Redis test tạm, không gắn volume nghiệp vụ:

| Thành phần | Kết quả |
|---|---|
| Backend | 38 test, 0 lỗi, 0 bỏ qua; gồm migration PostgreSQL và Redis integration |
| Java SDK | 3 test đạt |
| TypeScript SDK | 14 test và build đạt |
| MCP | 8 test và build đạt |
| Signer | 6 test và build đạt |
| Frontend | ESLint và production build đạt |
| Move | Build đạt, 6/6 test đạt |
| Compose | Cấu hình hợp lệ |

Hai container PostgreSQL/Redis test đã được xóa sau kiểm chứng. Không xóa volume/database demo hoặc legacy.

## Demo trực tiếp

Lượt API đã qua các nhóm trong [Demo Guide](Demo_Guide.md), gồm giao dịch Sui thật, webhook HMAC/SSE, quota pause/resume, retry, phân quyền STAFF, key rotation/revoke, analytics, cảnh báo, billing plan, MCP đọc và luồng hủy/xác nhận thưởng, anchor ledger. Bộ browser đã qua 12 mục, gồm form cấp/đổi điểm thật và chờ SETTLED, các màn hình merchant/admin, STAFF bị chặn ghi.

Report chi tiết ở `.demo/acceptance.json`; browser report và ảnh ở `.demo/browser-acceptance.json`, `.demo/screenshots`. Đây là artifact local, không chứa trong source được commit. Thông tin đăng nhập mẫu chỉ ở `.demo/accounts.local.json`.

## Phạm vi và kết quả cần đọc đúng

- Billing vẫn là hóa đơn dự tính `SIMULATED`, chưa kết nối thu tiền thật.
- Đối soát hiện so tổng account của Signer với ledger của database đang chạy. Signer testnet được tái sử dụng từ các phiên database trước nên kết quả `MISMATCH_ALERT` là cảnh báo thật, không phải `MATCHED`. Không xóa account hay chỉnh ledger để che chênh lệch.
- Kiểm thử webhook chỉ mở localhost trong cấu hình demo; IP private/reserved vẫn bị chặn. Receiver test và cấu hình webhook tạm được dọn sau khi chạy.
- Reviewer độc lập đã kiểm tra thay đổi; lỗi thứ tự rebuild/frontend readiness được sửa và lượt rà soát sau không còn nhận xét mức cao/trung bình.
