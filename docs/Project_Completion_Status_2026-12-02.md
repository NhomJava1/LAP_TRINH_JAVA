# OctaPoint — trạng thái hoàn thiện ngày 02/12/2026

## Quyết định về tech stack

Giữ các công nghệ đã có trong repository: Java 25/Spring Boot cho Core, PostgreSQL + Flyway làm nguồn dữ liệu, Redis cho nonce/rate limit, TypeScript/Next.js cho Portal, TypeScript SDK/MCP/Signer và Sui Move cho contract. Không chuyển Core sang Hono vì sẽ thay thế phần đang chạy và phá các hợp đồng API, migration, test và E2E đã có.

## Đã hoàn thiện và kiểm chứng

- Dashboard tenant dùng ba truy vấn aggregate theo tenant, không tải toàn bộ khách hàng hay giới hạn 100 giao dịch gần nhất.
- Rate limit dùng counter Redis atomic Lua, chia sẻ giữa nhiều Core instance; Redis lỗi trả 503 fail-closed. Test profile dùng store memory rõ ràng.
- Flyway có kiểm chứng PostgreSQL riêng cho V1–V7, trigger append-only và đường phục hồi schema legacy V3.1; kiểm tra table discovery theo schema hiện tại để tránh bảng decoy.
- Offline queue SDK giữ FIFO đến lỗi đầu tiên, không gửi giao dịch sau thao tác lỗi, chống flush chồng lấn và bảo vệ snapshot/idempotency key khỏi mutation.
- MCP write flow giữ token và idempotency key khi kết quả submit không xác định, chặn confirmation đồng thời, chỉ tiêu thụ token sau thành công và giới hạn proposal chưa xử lý.
- Frontend dependency tree được cập nhật theo semver tương thích; `npm audit` kết thúc với 0 advisory, lint/build pass.
- Sui Move build/test, Signer readiness/build, MCP tests/build, TypeScript SDK tests/build, Java SDK tests và backend verify đều có log kiểm chứng trong `.planning/2026-12-02-project-completion/`.

## Phạm vi đề xuất lớn hơn MVP

Enoki/zkLogin sponsored gas, Walrus + Seal, ClickHouse CDC, Stripe thật, mTLS production, Sui Mainnet và uptime production vẫn là future work đã ghi trong SRS/URD và `docs/Future_Work_Architecture.md`. MVP hiện dùng Signer trả gas, PostgreSQL analytics, anchor hash + tùy chọn Walrus PoC, JWT/HMAC và REST. Đây là quyết định giữ tech stack hiện có, không phải tuyên bố các tích hợp ngoài phạm vi đã hoàn tất.

## Giới hạn nghiệm thu

Các kiểm thử hiện tại không thay thế audit Move độc lập, load test NFR-01 mới, backup/restore diễn tập, Redis outage trên production, browser thao tác đầy đủ hoặc settlement testnet mới trong lượt này. Báo cáo E2E ngày 02/12 là bằng chứng lịch sử riêng; production readiness cần cấu hình, secrets, package ID/AdminCap và quy trình vận hành của môi trường triển khai.
