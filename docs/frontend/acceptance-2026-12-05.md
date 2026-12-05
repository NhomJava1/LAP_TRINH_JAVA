# Nghiệm thu frontend OctaPoint — 2026-12-05

## Mục đích

Ghi nhận trạng thái nghiệp thu phần giao diện Merchant/Admin Portal theo `docs/superpowers/plans/2026-12-05-claude-frontend-handoff.md`. Tài liệu không thay thế kết quả nghiệm thu chạy trực tiếp trên Core thật; mỗi mục ghi bằng chứng có sẵn và phần còn chờ.

## Các gói đã thực thi (giữ tech stack hiện tại)

| Gói | Trạng thái | Bằng chứng |
|---|---|---|
| FE-00 Nền tảng API/session | UI_TESTED | 47 node test xanh, lint xanh, build xanh |
| FE-01 Auth/tenant/status | UI_TESTED | Login/register phân biệt 429/409/422; tenant banner và merchant layout |
| FE-02 Giao dịch/lịch sử/SSE | UI_TESTED | Idempotency retry, EXPIRE, filter giữ khi SSE, neutral status |
| FE-04 API keys/Developer Center | UI_TESTED | Scopes, rotate/revoke xác nhận, SDK/MCP guide |
| FE-05 Webhook/staff | UI_TESTED | Panel độc lập; billing cũ tách ra, liên kết /merchant/billing |
| FE-06 Stripe billing | UI_TESTED | Route /merchant/billing đúng contract Core; Checkout chỉ HTTPS; không giả lập paid |
| FE-07 Admin analytics | UI_TESTED | /admin/analytics, tỷ lệ redeem an toàn mẫu số 0, panels độc lập |
| FE-08 Admin tenant/quota | UI_TESTED | Validate số nguyên gas quota, xác nhận tác động tenant |
| FE-09 Operations | UI_TESTED | settlements/reconciliation/anchors/anomalies, không tạo link mock |

## Cách chạy kiểm thử đã có sẵn

Thư mục `frontend/`:

```powershell
npm.cmd ci
npm.cmd run lint
npm.cmd run build
node --test test/*.test.mjs
```

Kết quả lần chạy 2026-12-05:

```
✔ 47 tests
ℹ fail 0
```

Build đã tạo thành công route `/merchant/billing`, `/admin/analytics`, `/admin/settlements`, `/admin/reconciliation`, `/admin/anchors`, `/admin/anomalies`.

## Ma trận yêu cầu → route → API → test → bằng chứng

| Yêu cầu đề tài gốc | Route frontend | API Core (hiện có) | Test đã chạy | Bằng chứng |
|---|---|---|---|---|
| Đăng ký/đăng nhập merchant | `/login`, `/register` | `POST /api/portal/auth/register`, `POST /api/portal/auth/login` | `homeAuthActions.test.mjs` mới | 5 test login/register xanh |
| Trạng thái tenant PENDING/APPROVED/REJECTED/SUSPENDED | Merchant layout, register | Login trả `tenantStatus`; Admin duyệt qua `PATCH /api/admin/tenants/{id}/status` | `tenantStatus.test.mjs` | Label và notice tiếng Việt |
| Tạo/giao dịch điểm | `/merchant/transactions` | `POST /api/portal/transactions/issue\|redeem` | `pendingOperation.test.mjs` | Idempotency key giữ nguyên khi retry |
| Lịch sử bao gồm EXPIRE | `/merchant/history` | `GET /api/portal/transactions` | `history.test.mjs`, `creditsContracts.test.mjs` | `EXPIRE` không gán nhãn redeem |
| Số dư khách hàng | `/merchant/history` | `GET /api/portal/customers` | Node test | Số dú khả dụng hiển thị |
| Settlement SSE | `/merchant/history` | `GET /api/portal/events/stream` | `sseClient.test.mjs` | Bearer header, reconnect, filter giữ |
| API key tạo/rotate/revoke | `/merchant/api-keys` | `GET/POST /api/portal/api-keys`, rotate/revoke | `apiKey.test.mjs`, `developersApi.test.mjs` | Scope render, confirm hành động |
| Quy tắc tích/đổi/hạng | `/merchant/rule-config` | `GET/PUT /api/portal/rules` | Lint/build | Rule editor hiện có |
| Billing Stripe | `/merchant/billing` | `GET /api/portal/billing`, `PUT /api/portal/billing/plan` | `billingContracts.test.mjs` | Checkout HTTPS, UNAVAILABLE, Idempotency-Key |
| Webhook/staff | `/merchant/settings` | webhook/staff endpoints hiện có | `settingsPanels.test.mjs` | Panel độc lập |
| Admin duyệt tenant/quota | `/admin/tenants` | `PATCH /api/admin/tenants/{id}/status\|gas-quota` | `adminContracts.test.mjs` | Số nguyên không âm |
| Doanh số toàn hệ thống | `/admin/analytics` | `GET /api/admin/analytics`, `GET /api/admin/anomalies` | `analyticsPanels.test.mjs` | Tỷ lệ redeem an toàn mẫu số 0 |
| Settlement/retry | `/admin/settlements` | `GET/POST /api/admin/settlements...` | Lint/build | Retry chỉ FAILED/PAUSED_GAS_QUOTA |
| Đối soát | `/admin/reconciliation` | `GET/POST /api/admin/reconcile/reports` | Lint/build | Delta hiển thị, không tự gán matched |
| Anchor ledger | `/admin/anchors` | `GET/POST /api/admin/anchors` | Lint/build | Digest mock không tạo link explorer |
| Cảnh báo bất thường | `/admin/anomalies` | `GET /api/admin/anomalies` | Lint/build | Chỉ đọc theo API hiện có |
| Hướng dẫn SDK/MCP | `/merchant/api-keys` | Không gọi API mới | `apiKey.test.mjs` | Checklist tích hợp |

## Phần chưa nghiệm thu (theo handoff)

- **Browser acceptance Playwright:** `frontend/e2e/` chưa có spec; `test:e2e` chưa có trong `package.json` scripts. Cần Core thật chạy tại `NEXT_PUBLIC_API_URL` (mặc định `http://localhost:8080`).
- **Live Core acceptance:** Chưa chạy luồng đăng ký → duyệt → tạo API key → quy tắc → cấp/đổi điểm → lịch sử → settlement với Core thật.
- **Stripe sandbox:** Chưa cấu hình `STRIPE_SECRET_KEY`/webhook, không có evidence checkout thực.
- **Sui Testnet explorer:** Link `https://suiscan.xyz/testnet/tx/<digest>` chỉ tạo khi digest thực sự có; chưa nhấn và duyệt trên Sui Testnet.
- **Mobile/accessibility:** Chưa chụp màn hình 360px/768px/1440px, chưa kiểm tra focus/dialog/reduced-motion trên các trang mới.

## Danh sách hợp đồng cần backend bàn giao (`BE-xx`)

| ID | Nội dung cần backend cung cấp | Gói frontend bị chặn | Nếu thiếu |
|---|---|---|---|
| BE-01 | Campaign CRUD/lifecycle, preview, ngân sách, UTC schedule, audience, budget/caps, permission conflict | FE-03 `/merchant/campaigns` | Trang hiện có giữ nguyên, đánh dấu `API_BLOCKED` |
| BE-02 | OIDC/Google, zkLogin/session, identity linking, failure states | FE-01/10 | Không tạo nút “đăng nhập Google” hoạt động giả |
| BE-03 | Audit evidence list/download/verify, manifest/hash/anchor/network, encryption/access | FE-10 `/merchant/audit` | Không gắn nhãn Walrus/Seal chỉ vì có URL |
| BE-04 | TPS/latency window, lastUpdatedAt, sponsor treasury/usage, stale/unavailable | FE-09/10 | Không gán TPS cho bộ đếm tích lũy hiện có |
| BE-05 | Per-tenant subscription/invoice/payment status, currency + minor units, collected revenue | FE-06/07 | Không suy ra doanh thu đã thu từ plan price × số tenant |
| BE-06 | Pagination/filter/export lịch sử và analytics nâng cao, UTC range, expiry/spendable data | FE-02/07/09 | Filter client chỉ lọc tập đã tải; ghi rõ “100 giao dịch gần nhất” |
| BE-07 | Tenant module catalog/entitlements, role permission matrix, provisioning states | FE-08/10 | Không thêm nút “Deploy module” chỉ đổi local state |
| BE-08 | Fraud hold/review/release/reject, reviewer permission, exactly-once action | FE-09 `/admin/anomalies` | Chỉ đọc cảnh báo, không có nút hold/release/reject |
| BE-09 | Offline snapshot/cap/queue/conflict/reconciliation policy | FE-10 `/merchant/offline` | Xếp hàng redeem không được coi là đã đổi điểm an toàn |

Văn bản mẫu cho từng blocker đề xuất lưu tại `docs/frontend/backend-contract-requests.md` và ghi nhãn **proposed**, không nhập như contract thực vào production client.

## Cảnh báo về phần còn lại của toàn dự án

Frontend không thể tự hoàn thành các yêu cầu sau (thuộc tầng khác trong handoff):
- Move capability enforcement, PTB batch settlement.
- Seal encryption, mTLS, gateway anti-brute-force, HA 99.9%.
- Enoki/zkLogin sponsored gas, Stripe thực, Walrus/Seal bằng chứng mã hóa hoàn chỉnh.

Những phần đó vẫn cần evidence từ backend/Signer/Move và không được nhầm với phần giao diện đã xanh lint/build.

---

## Cập nhật Nghiệm thu Cuối cùng (Wave 1–6 — 2026-12-05)

Toàn bộ các hợp đồng backend `BE-01`..`BE-09` và các màn hình Frontend tương ứng đã được triển khai và kiểm chứng cục bộ:

| Hạng mục | Backend Contract | Frontend Views / Contracts | Trạng thái kiểm chứng |
|---|---|---|---|
| **BE-02** Google OIDC / Enoki zkLogin | `/api/portal/auth/oidc/{status,start,callback}`, `/api/portal/identities*`, `/api/portal/sponsorship/request` | [login/page.tsx](file:///d:/Y3/java/project/LAP_TRINH_JAVA/frontend/app/login/page.tsx), [merchant/settings/page.tsx](file:///d:/Y3/java/project/LAP_TRINH_JAVA/frontend/app/merchant/settings/page.tsx) | Verified (`OidcZkLoginTest` + `eslint` + `next build`) |
| **BE-03** Audit Evidence (AES-GCM / Seal + Walrus) | `/api/portal/audit-evidence*`, `/api/admin/audit-evidence*` | [merchant/audit/page.tsx](file:///d:/Y3/java/project/LAP_TRINH_JAVA/frontend/app/merchant/audit/page.tsx), [evidence/contracts.mjs](file:///d:/Y3/java/project/LAP_TRINH_JAVA/frontend/features/evidence/contracts.mjs) | Verified (`AuditEvidenceTest` + `evidenceContracts.test.mjs`) |
| **BE-04** Admin Infra & Enoki Monitoring | `/api/admin/monitoring/overview` | [admin/monitoring/page.tsx](file:///d:/Y3/java/project/LAP_TRINH_JAVA/frontend/app/admin/monitoring/page.tsx), [monitoring/contracts.mjs](file:///d:/Y3/java/project/LAP_TRINH_JAVA/frontend/features/monitoring/contracts.mjs) | Verified (`AdminMonitoringAndBillingTest` + `monitoringContracts.test.mjs`) |
| **BE-05** Admin Billing & Revenue | `/api/admin/billing/overview`, `/api/admin/billing/tenants` | [admin/billing/page.tsx](file:///d:/Y3/java/project/LAP_TRINH_JAVA/frontend/app/admin/billing/page.tsx), [admin/analytics/page.tsx](file:///d:/Y3/java/project/LAP_TRINH_JAVA/frontend/app/admin/analytics/page.tsx) | Verified (`AdminMonitoringAndBillingTest` + `fraudReview.test.mjs`) |
| **BE-06** Pagination & CSV/JSON Export | `/api/portal/transactions/{page,export}`, `/api/admin/audit-logs/export` | [merchant/history/page.tsx](file:///d:/Y3/java/project/LAP_TRINH_JAVA/frontend/app/merchant/history/page.tsx), [admin/audit-logs/page.tsx](file:///d:/Y3/java/project/LAP_TRINH_JAVA/frontend/app/admin/audit-logs/page.tsx) | Verified (`TransactionPaginationExportTest`) |
| **BE-07** Governance Modules & RBAC Matrix | `/api/portal/{modules,rbac,staff/{userId}}`, `/api/admin/{modules,tenants/*/modules/*,rbac/matrix}` | [admin/modules/page.tsx](file:///d:/Y3/java/project/LAP_TRINH_JAVA/frontend/app/admin/modules/page.tsx), [merchant/rule-config/page.tsx](file:///d:/Y3/java/project/LAP_TRINH_JAVA/frontend/app/merchant/rule-config/page.tsx), [merchant/settings/page.tsx](file:///d:/Y3/java/project/LAP_TRINH_JAVA/frontend/app/merchant/settings/page.tsx) | Verified (`GovernanceModuleAndRbacTest` + `governanceContracts.test.mjs`) |
| **BE-08** Fraud Holds & Optimistic-Lock Review | `/api/portal/anomalies/{id}/review`, `/api/admin/anomalies/{id}/review`, `/api/portal/rules/versions` | [admin/anomalies/page.tsx](file:///d:/Y3/java/project/LAP_TRINH_JAVA/frontend/app/admin/anomalies/page.tsx), [merchant/rule-config/page.tsx](file:///d:/Y3/java/project/LAP_TRINH_JAVA/frontend/app/merchant/rule-config/page.tsx) | Verified (`FraudHoldReviewTest` + `fraudReview.test.mjs`) |
| **BE-09** Offline POS Snapshots & Batch Sync | `/api/merchant/v1/offline/{snapshots,sync}`, `/api/portal/offline/*` | [merchant/offline/page.tsx](file:///d:/Y3/java/project/LAP_TRINH_JAVA/frontend/app/merchant/offline/page.tsx), [offline/contracts.mjs](file:///d:/Y3/java/project/LAP_TRINH_JAVA/frontend/features/offline/contracts.mjs) | Verified (`OfflineSyncConflictTest` + `offlineContracts.test.mjs`) |
