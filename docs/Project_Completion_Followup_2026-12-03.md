# OctaPoint — cập nhật sau rà soát ngày 03/12/2026

## Các mục đã triển khai

- Giới hạn API merchant theo IP trước xác thực HMAC; sau xác thực, áp dụng thêm hạn mức bằng `keyId` do HMAC phân giải. Không còn dùng trực tiếp `X-OP-Key` chưa xác thực làm khóa rate limit.
- Profile `prod` yêu cầu URL, driver, username và password datasource PostgreSQL; không kế thừa H2 từ cấu hình mặc định.
- Signer xác thực `entryCount` là số nguyên không âm, an toàn trước khi gửi giao dịch; đầu vào sai trả HTTP 400.
- CI khai báo PostgreSQL và Redis để bật integration tests, đồng thời thêm job Sui Move build/test.
- Thêm `verify.ps1` ở thư mục gốc để chạy kiểm thử/build từng module; có thể bỏ riêng bước Docker bằng `-SkipDockerChecks`.
- Cập nhật hướng dẫn vận hành về `.env` gốc, Admin bootstrap, Sui v2, số bước demo và lệnh kiểm thử.

## Kiểm chứng trong lượt cập nhật

- Chạy `verify.ps1` với các container test riêng: backend verify 37/37, không lỗi hoặc skip; PostgreSQL migration và Redis integration tests đã chạy. Java SDK 3/3, TypeScript SDK 14/14, MCP 8/8, Signer 6/6; frontend lint/build thành công; Docker Compose config hợp lệ.
- Kiểm thử hồi quy rate limit được chạy đỏ trước khi sửa và xanh sau khi sửa; kiểm thử đầu vào Signer 6/6.
- Sui Move build thành công và 6/6 test qua. Workflow YAML và cú pháp `verify.ps1` được kiểm tra; `git diff --check` không báo lỗi.

## Còn cần xác nhận

- Chạy workflow CI trên GitHub Actions để xác nhận môi trường hosted. Các lệnh backend, Redis/PostgreSQL, Move và Compose đã chạy local trong container riêng.
- Trước khi phát hành, vẫn cần kiểm thử tải/khả dụng, kiểm tra bảo mật độc lập và một lượt chấp nhận end-to-end trên Sui Testnet. Báo cáo E2E ngày 02/12 là bằng chứng lịch sử, không thay cho lần chạy sau cập nhật.
- Ảnh `docs/images/SCRUM-5.png` không còn được tài liệu hiện tại tham chiếu và đang bị xóa trong working tree; nội dung ảnh chưa khôi phục.

Move build/test hiện đạt 6/6. Hai self-transfer lint warning được chủ động suppress vì các hàm khởi tạo account chuyển quyền sở hữu cho sender; các kiểm thử abort cũng chỉ rõ `location=octapoint`. Vẫn cần audit contract độc lập trước khi phát hành.
