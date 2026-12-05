# Frontend backend contract requests — 2026-12-05

Các mục dưới đây là blocker contract cho frontend, không phải endpoint đã tồn tại. Không triển khai production client dựa trên URL/schema proposed cho đến khi backend bàn giao contract chính thức, ví dụ request/response và lỗi.

## BE-01 — Campaign lifecycle

- **Gói bị chặn:** FE-03 campaign phần nâng cao.
- **Cần:** tenant scope; campaign id/name; draft/scheduled/active/completed/cancelled transitions; version/concurrency token; UTC `startsAt`/`endsAt`; audience; multiplier/bonus; total budget; per-customer/per-transaction caps; conflict/budget errors; audit IDs.
- **Tình trạng frontend:** `/merchant/campaigns` hiện có UI theo API campaign đang được bổ sung trong workspace nhưng cần xác nhận controller/OpenAPI trước khi gọi `INTEGRATED`.

## BE-02 — OIDC/Google/zkLogin

- **Gói bị chặn:** FE-01/FE-10.
- **Cần:** start/callback/session contract; state/nonce/audience validation phía server; identity link/unlink policy; consent/session errors; không trả provider secret.
- **Không được làm:** thêm nút Google/OIDC hoạt động giả hoặc yêu cầu seed phrase/private key.

## BE-03 — Audit evidence

- **Gói bị chặn:** FE-10 evidence.
- **Cần:** list/download/verify; scope/permission; manifest/hash/anchor/network; encryption/access status; expiry/availability; verify result có ý nghĩa; Walrus/Seal state thật.
- **Không được làm:** coi `walrusBlobId` hoặc URL là bằng chứng đã mã hóa/xác minh.

## BE-04 — Monitoring/sponsorship

- **Gói bị chặn:** FE-09/FE-10.
- **Cần:** TPS/latency p95/p99 có window + unit; lastUpdatedAt; network/deployment; Enoki sponsor budget/usage/status; stale/unavailable states; không trả secret.
- **Tình trạng hiện tại:** metrics summary là counter tích lũy, không được đặt nhãn TPS.

## BE-05 — Admin billing/revenue

- **Gói bị chặn:** FE-06/FE-07 phần admin.
- **Cần:** per-tenant subscription/invoice/payment; currency + minor units; collected revenue đo từ provider; refund/cancel policy nếu hỗ trợ.
- **Tình trạng hiện tại:** merchant billing đã nối `STRIPE|UNAVAILABLE`, nhưng admin paid revenue chưa có contract.

## BE-06 — Pagination/filter/export

- **Gói bị chặn:** FE-02/FE-07/FE-09 phần nâng cao.
- **Cần:** cursor/page; ordering; full-result scope; UTC range; expiry/spendable definitions; tenant/admin export permissions.
- **Tình trạng hiện tại:** history hiển thị tập API trả, tối đa 100 dòng theo Core.

## BE-07 — Modules/access approval

- **Gói bị chặn:** FE-08/FE-10.
- **Cần:** catalog/version; entitlement; role permission matrix; approval workflow; provisioning/deployment states; audit linkage.

## BE-08 — Fraud review workflow

- **Gói bị chặn:** FE-09 anomalies.
- **Cần:** reviewer permission; state/version; reason; exactly-once hold/release/reject; linkage tới ledger/outbox/audit; held transaction không được settle.
- **Tình trạng hiện tại:** `/admin/anomalies` read-only; không thêm nút giả.

## BE-09 — Offline authorization/sync

- **Gói bị chặn:** FE-10 offline.
- **Cần:** tenant/customer/device-bound snapshot; `version/asOf/expiresAt`; spending caps; operation IDs/idempotency; per-operation outcome; conflict/reconciliation policy; durable storage adapter.
- **Không được làm:** persist plaintext credit/secret queue vào localStorage hoặc coi enqueue redeem là accepted.
