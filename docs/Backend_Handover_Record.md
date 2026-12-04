# Biên bản bàn giao backend

**Ngày:** 25/11/2026
**Phạm vi:** Backend Java/Spring Boot và giao tiếp backend với Sui Signer.

## 1. Phần đã hoàn thành

- Luồng production đã chuyển sang `LIVE`: `LedgerService` tạo outbox event, `OutboxSettlementWorker` gọi `ChainClient`, backend gọi Signer HTTP, Signer gửi transaction tới Sui Move.
- ISSUE/REDEEM chạy theo từng `CreditAccount` của khách hàng với `accountId`, `chainSeq` và `eventId`.
- Thêm lưu `customer.sui_account_id` và migration `V7__customer_sui_account.sql`.
- Tạo Sui account theo baseline lịch sử đã settled; kiểm tra account hiện hữu không lệch balance/sequence.
- Retry và xử lý idempotent được giữ ở outbox và Signer.
- Reconciliation đọc tổng balance từ các Sui `CreditAccount`; anchor chỉ bao gồm ledger entry đã settled.
- Mock chain client đã được đưa khỏi `src/main`; mock chỉ còn trong `src/test` phục vụ kiểm thử.
- Production từ chối khởi động nếu không có signer token thật hoặc settlement mode khác `LIVE`.

## 2. Bằng chứng bàn giao

- Backend compile: **PASS** với Maven (`-DskipTests compile`).
- `git diff --check`: **PASS**.
- Các thay đổi chính nằm tại:
  - `backend/src/main/java/com/octapoint/core/chain/`
  - `backend/src/main/java/com/octapoint/core/ledger/CustomerChainAccountService.java`
  - `backend/src/main/java/com/octapoint/core/outbox/OutboxSettlementWorker.java`
  - `backend/src/main/java/com/octapoint/core/reconcile/ReconciliationService.java`
  - `backend/src/main/resources/db/migration/V7__customer_sui_account.sql`

## 3. Phần bàn giao cho Claude

Claude tiếp nhận việc chạy và ký xác nhận:

1. Backend Maven test suite.
2. Kiểm thử integration giữa backend và signer.
3. Signer TypeScript tests.
4. `sui move build` và `sui move test` khi Sui CLI/Docker sẵn sàng.

## 4. Điều kiện để chạy live

- Publish Move package v2.
- Cấu hình `SUI_PACKAGE_ID`, `SUI_ADMIN_CAP_ID`, `SUI_PRIVATE_KEY`, `SUI_RPC_URL`.
- Cấu hình cùng một `SIGNER_SERVICE_TOKEN` cho backend và signer.
- Chạy migration PostgreSQL trước khi bật worker settlement.

## 5. Tiêu chí hoàn tất tiếp theo

Claude trả lại log test, digest transaction thử nghiệm, kết quả Move test và xác nhận không còn fallback mock trong runtime production.
