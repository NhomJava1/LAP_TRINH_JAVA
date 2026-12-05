# OctaPoint — kế hoạch giao việc Frontend cho Claude

> **For agentic workers:** Thực hiện từng gói bằng `superpowers:executing-plans` nếu skill có sẵn. Dùng các checkbox để theo dõi. Tài liệu này giao phạm vi frontend; không tự mở rộng sang backend, SDK, MCP, Signer hoặc Move.

**Goal:** Hoàn thiện Merchant Portal và Admin Portal theo đề tài OctaPoint gốc, giữ stack đã triển khai, có tích hợp API và bằng chứng kiểm thử cho từng luồng.

**Architecture:** Tiếp tục Next.js App Router trong `frontend/`. Portal gọi Spring Boot Core qua `frontend/lib/api.ts`; tenant và quyền được Core xác thực. Sui settlement, Stripe, danh tính và dịch vụ lưu trữ được biểu diễn đúng trạng thái Core trả về.

**Tech Stack:** Next.js `16.4.6`, React `19.3.0`, TypeScript, Tailwind CSS 4, hệ component shadcn/Base UI hiện có, Lucide và Zustand. Phiên bản là snapshot từ `frontend/package.json` ngày 2026-12-05; kiểm tra lại lockfile khi bắt đầu.

**Spec:** [Thiết kế hoàn thiện đề tài](../specs/2026-12-04-full-proposal-completion-design.md), [kế hoạch toàn hệ thống](2026-12-04-full-proposal-completion.md), cùng các yêu cầu nghiệp vụ được tóm tắt trong tài liệu này. Tài liệu MVP cũ chỉ dùng làm tham khảo kỹ thuật, không giới hạn phạm vi.

**Trạng thái tài liệu:** Bản phân công; các gói bên dưới chưa được thực thi bởi tài liệu này. “Có API” nghĩa là đã thấy controller/service trong source, chưa đồng nghĩa luồng đã được nghiệm thu trên môi trường chạy.

## 1. Ranh giới và quy tắc chung

- Claude sở hữu thay đổi trong `frontend/**`, tài liệu frontend và báo cáo nghiệm thu frontend. Backend/Core, database/migration, SDK, MCP, Signer và Move thuộc đầu việc khác.
- Đọc `AGENTS.md`, `frontend/AGENTS.md`, `frontend/package.json`, OpenAPI và controller tương ứng trước khi làm. Với Next.js, đọc hướng dẫn đúng phiên bản trong `frontend/node_modules/next/dist/docs/` khi dùng API/framework convention.
- Workspace có nhiều thay đổi chưa commit. Ghi nhận `git status --short` trước khi sửa; không reset, stash, clean, checkout đè hoặc format lại toàn bộ repo. Không đưa thay đổi của người khác vào commit.
- Giữ thiết kế đang có, tái sử dụng token/component và sửa tính nhất quán giữa các trang. Không làm lại landing page hoặc đổi framework để hoàn thành một module nghiệp vụ.
- Gọi Core bằng `apiFetch`; truyền `AbortSignal` qua `RequestInit` khi cần hủy request. Không gọi Signer, Stripe secret API hoặc HMAC merchant API trực tiếp từ browser.
- Token/role trong UI chỉ phục vụ phiên và hiển thị; tenant được suy ra từ phiên backend. Không thêm tenantId tùy ý vào payload để chọn doanh nghiệp.
- Secret tạo/rotate API key chỉ hiển thị trong phiên xem một lần; không ghi vào Zustand persist, localStorage, URL, console hoặc analytics. Không đưa khóa Sui, token Signer, Stripe secret hay API master key vào frontend.
- STAFF là chỉ đọc. PENDING/REJECTED/SUSPENDED phải có thông báo và hành động đúng quyền; UI không tự suy ra APPROVED từ trạng thái “online”.
- `HTTP 200`, ghi sổ cái, `SETTLED`, hóa đơn `paid` và chiến dịch `ACTIVE` là các kết quả khác nhau. Chỉ hiển thị kết quả đã được API xác nhận.
- Mỗi trang có loading, empty, error, forbidden, unavailable và dữ liệu cũ khi thích hợp. Không biến request lỗi thành dữ liệu bằng 0 hoặc danh sách trống thành công.
- Dữ liệu fixture chỉ nằm trong test/dev có nhãn rõ; không fallback dữ liệu giả trong luồng sử dụng thật.
- Mỗi mutation khóa nút trong lúc gửi; thao tác có thể lặp dùng idempotency theo contract. Không tự retry mutation bằng khóa mới sau timeout.
- Timestamp lưu/gửi theo UTC, hiển thị có timezone rõ ràng. Số điểm và VND nhận input nguyên dương an toàn; không làm tròn số lớn âm thầm.
- Ngôn ngữ chính: tiếng Việt; nội dung hướng người dùng làm việc, tránh mã FR, tên database hoặc diễn giải triển khai trong thông báo thành công.
- Chỉ người tích hợp sửa shared files: `lib/api.ts`, `store/autoStore.ts`, hai portal layout, root layout, `app/globals.css`, `package.json`, lockfile và test config. Chủ gói khác gửi thay đổi cần thiết cho người tích hợp.
- Nếu có Jira ticket, branch/commit/PR theo `SCRUM-<number>` và target `develop`. Không tự bịa số ticket, không push/merge/deploy trong phạm vi bàn giao này.

**Review Focus — năm nhóm lỗi phải kiểm thử:**

- Timeout/double-click khi cấp điểm, đổi điểm hoặc đổi gói: giữ nguyên định danh yêu cầu, không tạo nghiệp vụ lặp — FE-02/06.
- Đổi tài khoản, logout hoặc 401 trong khi request cũ còn chạy: không lộ dữ liệu tenant cũ và không kết thúc nhầm phiên mới — FE-00/01.
- SSE/reload/response đến sai thứ tự: giữ filter, không ghi đè dữ liệu mới bằng response cũ — FE-02/07.
- Return URL thanh toán, digest, evidence URL hoặc trạng thái local: không đủ để tuyên bố paid/settled/verified — FE-06/09/10.
- API/provider thiếu, lỗi từng panel hoặc số đo cũ: giữ phần còn dùng được, hiển thị unavailable/stale và không thay bằng số liệu giả — FE-05/07/09/10.

## 2. Hiện trạng đã đối chiếu source

| Khu vực | Đã có | Khoảng trống cần xử lý |
|---|---|---|
| Public/auth | `/`, `/login`, `/register`, Zustand hydration, link theo role | Kiểm thử phiên hết hạn/đổi tài khoản, thông báo trạng thái tenant, luồng OAuth phụ thuộc backend |
| Merchant | Dashboard, analytics, issue/redeem, history/customer balances, API keys, rules, settings | Luồng campaign, developer center, evidence, offline; nhiều trang cần đồng nhất UI và trạng thái lỗi |
| History | HMAC-free portal API, settlement SSE có bearer header | Type frontend chỉ có `ISSUE \| REDEEM`; backend đã sinh `EXPIRE`. SSE refresh hiện bỏ customer filter và nuốt lỗi refresh |
| Billing | Settings có phần gói dịch vụ; Core đã có Stripe adapter và webhook | FE còn thông báo `Simulated Billing`, không gửi idempotency cho đổi gói, chưa dùng Checkout/invoices/payments mới |
| Admin | Dashboard vận hành, tenants, audit logs; settlement/reconciliation/anchor cùng ở `/admin` | Cần phân trang nghiệp vụ rõ, global analytics, danh sách anomaly và thông tin treasury/provider đúng nguồn |
| Monitoring | API summary có các bộ đếm tích lũy | Chưa có contract TPS/p95/p99/uptime/Enoki treasury. Không gắn nhãn TPS cho bộ đếm tích lũy |
| Test | `frontend/test/homeAuthActions.test.mjs`, `frontend/test/sseClient.test.mjs` | Chưa khai báo `test`/`test:e2e` trong package scripts; cần browser acceptance cho nghiệp vụ |

Các file điểm vào cần đọc: `frontend/lib/api.ts`, `frontend/store/autoStore.ts`, `frontend/lib/sseClient.mjs`, hai portal layout và page của gói nhận làm.

## 3. API được dùng ngay và giới hạn

Nguồn contract: `backend/src/main/resources/openapi.yaml`; đối chiếu `portal/PortalController.java`, `portal/PortalTransactionController.java`, `portal/AuthController.java`, `admin/AdminController.java`, `billing/StripeBillingService.java`, `ledger/LedgerService.java`. Nếu schema và source khác nhau, ghi blocker contract trước khi tích hợp field đó; Claude không sửa backend để hợp thức hóa giả định.

| Nghiệp vụ | Endpoint trong source | Ghi chú |
|---|---|---|
| Đăng ký / đăng nhập | `POST /api/portal/auth/register`, `POST /api/portal/auth/login` | Login trả token, role và profile tenant; chưa thấy endpoint OIDC/zkLogin |
| Tổng quan | `GET /api/portal/dashboard` | `{tenant, rule, stats, activeApiKeys, role}`; có `stats.totalExpiredPoints` |
| Lịch sử / khách hàng | `GET /api/portal/transactions?customerId=...`, `GET /api/portal/customers` | History hiện tối đa 100 dòng; filter khác/pagination toàn bộ cần backend bổ sung |
| Giao dịch | `POST /api/portal/transactions/issue`, `POST /api/portal/transactions/redeem` | Header `Idempotency-Key`; body lần lượt `{customerId, orderId, amountVnd}` / `{customerId, orderId, pointsToRedeem}` |
| Realtime merchant | `GET /api/portal/events/stream` | SSE `settlement-update`; giữ helper gửi bearer trong header, không đưa token vào query |
| API credentials | `GET/POST /api/portal/api-keys`, `POST .../{keyId}/rotate`, `POST .../{keyId}/revoke` | Scope là quyền Core cấp, không phải quyền UI tự quyết |
| Rules | `GET/PUT /api/portal/rules` | Earn/redeem ratio, expiry days, silver/gold threshold và multiplier; chưa có campaign CRUD trong snapshot |
| Analytics / cảnh báo | `GET /api/portal/analytics`, `GET /api/portal/anomalies` | Analytics có `totalExpiredPoints`, `daily[].expiredPoints`; chưa có anomaly release/reject |
| Webhook | `GET/PUT /api/portal/webhook`, `GET .../deliveries`, `POST .../test` | Owner-only; response cấu hình có `hasSecret`, không trả raw secret |
| Staff | `GET/POST /api/portal/staff` | Chưa có endpoint sửa role, xóa, vô hiệu hóa hoặc mời nhận tài khoản |
| Billing | `GET /api/portal/billing`, `PUT /api/portal/billing/plan` | Đổi gói phải gửi `Idempotency-Key`; phần Stripe có contract chi tiết ở FE-06 |
| Admin overview / tenants | `GET /api/admin/dashboard`, `GET /api/admin/tenants`, `PATCH /api/admin/tenants/{id}/status`, `PATCH .../{id}/gas-quota` | Quota body `{gasQuotaMist}`; status body `{status}` |
| Admin settlement | `GET /api/admin/settlements?status=...`, `POST .../{eventId}/retry` | Retry hiện chỉ chấp nhận `FAILED` / `PAUSED_GAS_QUOTA` |
| Admin analytics / metrics | `GET /api/admin/analytics`, `GET /api/admin/metrics-summary`, `GET /api/admin/anomalies` | Metrics summary hiện là counter, không phải đo SLA |
| Admin audit | `GET /api/admin/audit-logs` | Không phải API tải bằng chứng audit đã mã hóa |
| Reconciliation / anchor | `POST /api/admin/reconcile`, `GET .../reconcile/reports`, `GET/POST /api/admin/anchors` | Không coi mọi anchor là bằng chứng Walrus/Seal đã kiểm chứng |

Không tự tạo thêm URL có vẻ hợp lý như `/api/portal/campaigns`, `/api/admin/billing`, `/api/portal/offline` rồi coi là contract đã thống nhất. Các API thiếu được liệt kê ở mục 7.

## 4. Phân công và thứ tự tích hợp

Các tên dưới đây là vai trò công việc, không yêu cầu phải tạo agent. Có thể dùng nhiều Claude session nếu người giao việc chọn; mọi session phải tuân thủ ownership.

| Gói | Chủ sở hữu đề xuất | Bắt đầu | Sản phẩm có thể review riêng |
|---|---|---|---|
| FE-00 | Claude tích hợp | Trước tiên | Shared UI, API error/session contract, test harness |
| FE-01 | Claude auth | Sau FE-00 | Onboarding, auth và tenant/role states |
| FE-02 | Claude giao dịch | Sau FE-00 | Issue/redeem, balances, history, expiry và SSE |
| FE-03 | Claude loyalty | Rules làm ngay; campaign chờ BE-01 | Rule editor và campaign management |
| FE-04 | Claude developer experience | Sau FE-00 | API keys và SDK/MCP integration center |
| FE-05 | Claude merchant settings | Sau FE-00 | Webhook và staff |
| FE-06 | Claude billing | Ưu tiên ngay sau FE-00 | Stripe Checkout, subscription, invoice/payment UI |
| FE-07 | Claude analytics | Sau FE-00 | Merchant và admin analytics |
| FE-08 | Claude tenant admin | Sau FE-00 | Duyệt doanh nghiệp, quota, trạng thái |
| FE-09 | Claude operations | Sau FE-00 | Settlement, reconciliation, anchors, logs, anomalies |
| FE-10 | Claude integrations UI | Sau khi từng contract được chốt | Identity, evidence, offline, provider health, modules |
| FE-11 | Claude QA / tích hợp | Chuẩn bị sớm; nghiệm thu cuối | Browser tests, accessibility, screenshots, traceability |

Ưu tiên P0: FE-00, FE-02 và FE-06 vì liên quan số dư, retry và thanh toán. Sau đó tích hợp FE-01/04/05/07/08/09 cùng phần rules của FE-03. Campaign và FE-10 tiếp tục theo từng API được bàn giao; không bỏ yêu cầu khỏi phạm vi chỉ vì đang chờ backend.

Chỉ FE-00/Claude tích hợp cập nhật nav khi route của chủ gói đã sẵn sàng. Gói khác dùng `features/<domain>/**` và CSS module riêng; không cùng sửa `app/globals.css`. FE-05 sở hữu `app/merchant/settings/page.tsx`: FE-06 tạo route billing riêng và đề nghị FE-05 thay phần billing cũ bằng link; hai gói không cùng sửa settings.

## 5. Các gói công việc

Mỗi gói đi theo vòng: viết test hành vi quan trọng → xác nhận test thất bại đúng nguyên nhân → triển khai → test đạt → kiểm tra lint/build → bàn giao diff, screenshot và contract blocker. Các đường dẫn ghi “Tạo” là dự kiến mới, không khẳng định đã tồn tại.

### FE-00 — Nền tảng giao diện, API và kiểm thử

**Sửa:** `frontend/lib/api.ts`, `frontend/store/autoStore.ts`, `frontend/app/{layout.tsx,globals.css}`, `frontend/app/merchant/layout.tsx`, `frontend/app/admin/layout.tsx`, `frontend/package.json`, `frontend/package-lock.json`.
**Tạo:** `frontend/components/portal/AsyncState.tsx`, `StatusBadge.tsx`, `ConfirmDialog.tsx` trong cùng thư mục; `frontend/lib/formatters.ts`, `frontend/playwright.config.ts`, `frontend/e2e/fixtures.ts`.
**Interface chung:** Giữ tương thích `apiFetch<T>(path, init?: RequestInit): Promise<T>`. Xuất `ApiError` có `status`, `code`, `correlationId` để các gói phân biệt 401/403/409/422/429/503. Dùng formatter tập trung cho điểm, VND, số tiền minor-unit và UTC timestamp.

- [ ] Bổ sung state UI tái sử dụng, bảng responsive, dialog có focus/keyboard và nút loading; tôn trọng reduced-motion.
- [ ] Chuẩn hóa xử lý 401: kết thúc phiên và dọn dữ liệu thuộc phiên cũ. Response trễ của phiên A không được làm logout hoặc ghi đè dữ liệu phiên B. 403 không biến thành logout toàn ứng dụng.
- [ ] Nav hỗ trợ màn hình nhỏ, active state theo route con, phân biệt owner/staff/admin. Không có link đến route chưa làm xong.
- [ ] Thêm test script cho test `.mjs` hiện có và Playwright browser tests; chỉ thêm test dependencies cần thiết, không nâng runtime stack. FE-11 viết test spec trên harness này.
- [ ] Nghiệm thu bằng test: 401/403 không bị xử lý chung; JSON/non-JSON lỗi giữ status; hai lần submit không tạo hai request; dialog trả focus; unknown status hiện trung tính, không thành công mặc định.

### FE-01 — Auth, onboarding và trạng thái doanh nghiệp

**Sửa:** `frontend/app/login/page.tsx`, `frontend/app/register/page.tsx`, `frontend/app/HomeAuthActions.tsx`, `frontend/app/homeAuthActions.mjs`.
**Tạo:** `frontend/features/auth/{api.ts,contracts.ts,TenantAccessNotice.tsx}`, `frontend/e2e/auth.spec.ts`.
**Dùng:** auth API và tenant/profile trong dashboard. Yêu cầu đổi shared store/layout chuyển FE-00.

- [ ] Đăng ký hiển thị rõ cần duyệt; login điều hướng đúng ADMIN/MERCHANT/STAFF và giữ trạng thái hydration hiện có.
- [ ] Thông báo phân biệt PENDING, APPROVED, REJECTED, SUSPENDED; có nút cập nhật trạng thái từ API, không chỉ đọc giá trị persist cũ.
- [ ] Validation email/password và lỗi trùng email/429; không lộ credential ra log/URL. Logout rồi login tenant khác không thấy dữ liệu tenant cũ.
- [ ] Test browser: reload khi đã đăng nhập, token hết hạn, STAFF mở direct URL owner-only, merchant mở `/admin`, tenant vừa bị suspended.
- [ ] Google/OIDC/zkLogin chỉ nối sau BE-02; trước đó không đặt nút “đăng nhập Google” hoạt động giả hoặc yêu cầu seed phrase.

### FE-02 — Giao dịch, lịch sử, số dư và điểm hết hạn

**Sửa:** `frontend/app/merchant/transactions/page.tsx`, `frontend/app/merchant/history/page.tsx`, `frontend/lib/sseClient.mjs` và test SSE tương ứng.
**Tạo:** `frontend/features/credits/{api.ts,contracts.ts,TransactionDetail.tsx,pendingOperation.mjs}`, `frontend/test/pendingOperation.test.mjs`, `frontend/e2e/credits.spec.ts`.
**Dùng:** portal issue/redeem/history/customers và SSE. Domain type phải hỗ trợ `ISSUE | REDEEM | EXPIRE` cùng fallback cho loại mới.

- [ ] Giữ khóa idempotency và payload gốc khi request chưa rõ kết quả; double-click chỉ gửi một lần. Không trộn nội dung form mới vào retry cũ.
- [ ] Phân biệt lỗi business 422 với timeout chưa rõ kết quả. Chỉ báo “đã ghi nhận, đang xử lý” khi Core đã trả kết quả tương ứng; có đường đến lịch sử để kiểm tra.
- [ ] History hiển thị expiry debit, tier, expiresAt, chainSeq, settlement mode/status và lỗi đã làm sạch. Link explorer dùng đúng network đã biết; thiếu network/digest thì không tạo URL giả.
- [ ] SSE refresh giữ customer filter đang áp dụng, bỏ response cũ đến muộn và thông báo mất kết nối/dữ liệu cũ; cleanup stream khi logout/unmount.
- [ ] Định nghĩa rõ `balance` của customer API đang là số dư khả dụng; không hiển thị aggregate `circulatingPoints` như số có thể chi tiêu nếu chưa có contract bảo đảm.
- [ ] Test: `EXPIRE` không bị gắn nhãn redeem; timeout retry giữ khóa; 422 không báo thành công; filter không mất sau SSE; session cũ không cập nhật session mới.
- [ ] Filter client chỉ lọc tập đang tải, ghi rõ “100 giao dịch gần nhất” theo giới hạn hiện tại. Export toàn bộ/pagination chờ BE-06, không gọi dữ liệu cục bộ là toàn lịch sử.

### FE-03 — Rules, hạng thành viên và campaigns

**Sửa:** `frontend/app/merchant/rule-config/page.tsx`.
**Tạo:** `frontend/features/loyalty/{api.ts,contracts.ts,RulePreview.tsx}`, `frontend/app/merchant/campaigns/page.tsx`, `frontend/features/campaigns/{api.ts,contracts.ts,CampaignEditor.tsx,CampaignDetail.tsx}`, `frontend/e2e/loyalty.spec.ts`.
**Dùng ngay:** GET/PUT rules. **Campaign phụ thuộc:** BE-01; type/URL chính thức được lấy từ contract bàn giao.

- [ ] Rules đủ earn/redeem ratio, expiry days, silver/gold thresholds và multipliers; validation khớp backend; báo lỗi field và trạng thái lưu.
- [ ] Preview chỉ là ước tính trên rule hiện tại, không cấp điểm. Kiểm tra đúng thứ tự làm tròn bằng test biên; không tự diễn giải hiệu lực của rule với lot cũ.
- [ ] Campaign quản lý draft, schedule, activate, cancel, completed; thời gian UTC, audience, multiplier/bonus, tổng budget, cap mỗi khách và version theo BE-01.
- [ ] Chi tiết campaign có budget đã dùng/còn lại và giải thích điều kiện. Preview audience không đồng nghĩa đã thực thi chiến dịch.
- [ ] Backend từ chối activate/conflict budget phải tải lại trạng thái; không trừ budget hoặc cộng điểm thật trong browser.
- [ ] Test rules với threshold không hợp lệ; campaign hết budget, sửa version cũ, thời điểm bắt đầu/kết thúc, owner/staff và tenant khác.
- [ ] Campaign còn chờ API được ghi `API_BLOCKED`; có thể review UI với fixture ở test, chưa được đánh dấu tích hợp hoàn tất.

### FE-04 — API keys và Developer Center cho SDK/MCP

**Sửa:** `frontend/app/merchant/api-keys/page.tsx`.
**Tạo:** `frontend/app/merchant/developers/page.tsx`, `frontend/features/developers/{api.ts,contracts.ts,SecretReveal.tsx,IntegrationGuide.tsx}`, `frontend/e2e/developers.spec.ts`.
**Dùng:** key endpoints; đọc public interfaces/example hiện có trong `sdk-ts/` và `mcp-server/` để viết hướng dẫn đúng code, không chỉnh hai module đó.

- [ ] Create/scope/rotate/revoke có xác nhận và trạng thái request riêng. Secret hiển thị một lần, copy theo hành động người dùng, đóng view thì dọn khỏi state.
- [ ] Hướng dẫn tích hợp TypeScript SDK ở merchant backend; phân biệt business idempotency và HMAC nonce. Browser không chứa merchant API secret.
- [ ] MCP guide đúng tool/prompt hiện tồn tại, endpoint/transport thực tế và prepare/confirm; không tuyên bố chat UI tự có quyền cấp điểm.
- [ ] Cung cấp ví dụ bằng placeholder, link tài liệu tích hợp có thật, checklist kết nối; không test key bằng cách gửi secret tới dịch vụ bên ngoài.
- [ ] Test: reload không khôi phục secret, STAFF không tạo key, rotate/revoke thất bại không báo hoàn tất, example không chứa secret thật.

### FE-05 — Webhooks và Staff

**Sửa:** `frontend/app/merchant/settings/page.tsx`.
**Tạo:** `frontend/features/settings/{api.ts,contracts.ts,WebhookSettings.tsx,WebhookDeliveries.tsx,StaffSettings.tsx}`, `frontend/e2e/settings.spec.ts`.
**Dùng:** webhook/staff endpoints hiện có. FE-05 thay billing cũ trong settings bằng link `/merchant/billing` sau khi FE-06 bàn giao.

- [ ] Tách loading/error/mutation state của webhook, staff và phần điều hướng billing; billing provider lỗi không làm mất màn hình webhook/staff.
- [ ] Webhook form chỉ biết đã có secret hay chưa, giữ nguyên secret khi người dùng không nhập thay thế; xóa input sau khi lưu thành công.
- [ ] Danh sách deliveries có status, attempt, HTTP code và thời gian; test delivery chỉ hiển thị kết quả server trả, không có nút retry nếu API chưa hỗ trợ.
- [ ] Tạo staff chỉ theo contract hiện tại; không thêm role editor/delete giả. Không hiển thị password sau khi gửi, không persist form password.
- [ ] Test: lỗi một panel không chặn panel khác; save webhook thất bại giữ dữ liệu cần sửa; staff email trùng; 403/429; confirm tác động của đổi webhook.

### FE-06 — Stripe subscription, Checkout và hóa đơn

**Tạo:** `frontend/app/merchant/billing/page.tsx`, `frontend/features/billing/{api.ts,contracts.ts,SubscriptionPanel.tsx,InvoiceTable.tsx,PaymentTable.tsx,planChange.mjs}`, `frontend/test/planChange.test.mjs`, `frontend/e2e/billing.spec.ts`.
**Đọc:** `docs/stripe-billing.md`; `PortalController#getBilling/updatePlan` và `StripeBillingService#portalSummary`. Settings do FE-05 sửa, nav do FE-00 sửa.

**Contract hiện tại cần dùng chính xác:**

- `GET /api/portal/billing`: top-level `plan`, gas quota/usage, `monthlyTransactions`, `baseFeeVnd`, `usageFeeVnd`, `totalInvoiceVnd`, `invoicePeriod`, `billingMode: STRIPE | UNAVAILABLE`, và `stripeBilling`.
- `stripeBilling`: `provider`, `subscriptionPlan`, `subscriptionStatus`, `pendingPlan`, `checkoutSessionId`, `checkoutUrl`, `currentPeriodStart`, `currentPeriodEnd`, `cancelAtPeriodEnd`, `latestInvoiceId`, `invoices`, `payments`.
- Invoice: `invoiceId`, `status`, `currency`, `amountDueMinor`, `amountPaidMinor`, `periodStart`, `periodEnd`, `hostedInvoiceUrl`, `createdAt`. Payment: `paymentIntentId`, `invoiceId`, `status`, `currency`, `amountMinor`, `failureCode`, `createdAt`.
- `PUT /api/portal/billing/plan`: `{plan: STARTER | GROWTH | ENTERPRISE}`, header `Idempotency-Key`; trả `{plan, status, checkoutSessionId, checkoutUrl, changed}`. Checkout mới trả `CHECKOUT_PENDING`.

- [ ] Thay hoàn toàn thông báo “Simulated Billing”. `UNAVAILABLE` có thông báo thanh toán chưa khả dụng, không tạo session giả.
- [ ] Người dùng xác nhận gói trước khi gửi. Retry cùng yêu cầu dùng cùng idempotency key; đang pending thì có cách tiếp tục Checkout, không tạo thêm thanh toán.
- [ ] Chỉ mở URL Checkout HTTPS hợp lệ từ response đã xác thực theo provider policy; xử lý URL null, thiếu, sai scheme bằng lỗi. Không lấy redirect target trực tiếp từ query string.
- [ ] Khi quay lại từ Checkout, tải lại billing từ Core; query `success=true`/`paid=true` không đủ để báo đã thanh toán hoặc đổi entitlement. Poll có giới hạn/dừng khi unmount, có nút tải lại khi webhook chưa tới.
- [ ] Phân biệt ước tính phí VND top-level với invoice/payment Stripe; không hiển thị `totalInvoiceVnd` là hóa đơn đã thu. Format minor-unit theo currency, không mặc định mọi currency đều chia 100.
- [ ] Invoice/payment đúng paid/failed/past_due/canceled/pending; không có nút cancel/refund/download PDF nếu backend chưa cấp contract hoặc URL tương ứng.
- [ ] Test: 503 unavailable, 409 checkout pending, timeout giữ khóa, return URL giả không báo paid, webhook tới trễ, invoice nhiều currency và null hosted URL.
- [ ] Admin subscription/revenue view chờ BE-05. Không suy ra doanh thu đã thu từ plan price nhân số tenant.

### FE-07 — Analytics doanh nghiệp và toàn nền tảng

**Sửa:** `frontend/app/merchant/page.tsx`, `frontend/app/merchant/analytics/page.tsx`.
**Tạo:** `frontend/app/admin/analytics/page.tsx`, `frontend/features/analytics/{api.ts,contracts.ts,CreditChart.tsx}`, `frontend/e2e/analytics.spec.ts`.
**Dùng:** portal dashboard/analytics/anomalies và admin analytics. `/admin/page.tsx` thuộc FE-09.

- [ ] Hiển thị issued, redeemed, expired, customers, settlement backlog và tier/customer data đúng contract; chart có bảng dữ liệu thay thế và trạng thái không có dữ liệu.
- [ ] Tỷ lệ redemption dùng công thức/dữ liệu API; label đúng ngày UTC. Chọn range ở client không được giả làm server analytics toàn bộ nếu API chưa hỗ trợ range.
- [ ] Giữ riêng credit circulation và spendable balance; không cộng EXPIRE vào redemption. Thiếu field mới phải hiển thị chưa có dữ liệu, không tự gán 0 như số đo thật.
- [ ] Admin global analytics tách khỏi dữ liệu tenant hiện đăng nhập; không dùng endpoint merchant cho số liệu toàn hệ thống.
- [ ] Test zero denominator, expired-only day, số lớn, partial API failure và response trễ; chart không sinh NaN/Infinity.
- [ ] Active merchants, redemption velocity theo khoảng thời gian, platform collected revenue chờ định nghĩa và dữ liệu BE-05/06; hiển thị counter đang có bằng đúng tên.

### FE-08 — Tenant admin, approval và quota

**Sửa:** `frontend/app/admin/tenants/page.tsx`.
**Tạo:** `frontend/features/tenants/{api.ts,contracts.ts,TenantDetail.tsx,TenantStatusDialog.tsx}`, `frontend/e2e/tenants.spec.ts`.
**Dùng:** admin tenants/status/gas-quota. Không thêm tenant CRUD hoặc multi-tenant switcher khi backend chưa có.

- [ ] Tìm/lọc tập tenant đã nhận; chi tiết status, subscriptionPlan và quota usage. Không gọi danh sách là “active merchants” nếu API chỉ nói approved.
- [ ] APPROVED/REJECTED/SUSPENDED có dialog chỉ rõ doanh nghiệp và tác động. Thành công tải lại state server; API từ chối giữ trạng thái cũ.
- [ ] Gas quota nhập đúng MIST nguyên không âm, hiển thị đơn vị; hiển thị `resumedEvents` server trả, không suy luận quota tăng nghĩa mọi settlement đã xong.
- [ ] Test 403, quota=0, giá trị vượt giới hạn JavaScript an toàn, cập nhật đồng thời và response lỗi. Không sửa tenantId để lách tenant scope.
- [ ] Module deployment/permission groups/role matrix nâng cao chờ BE-07; tránh nút “Deploy module” chỉ đổi local state.

### FE-09 — Operations, settlement, reconciliation, audit và fraud

**Sửa:** `frontend/app/admin/page.tsx`, `frontend/app/admin/audit-logs/page.tsx`.
**Tạo:** `frontend/app/admin/settlements/page.tsx`, `frontend/app/admin/reconciliation/page.tsx`, `frontend/app/admin/anchors/page.tsx`, `frontend/app/admin/anomalies/page.tsx`, `frontend/features/operations/{api.ts,contracts.ts,SettlementTable.tsx,ReconciliationTable.tsx}`, `frontend/e2e/operations.spec.ts`.
**Dùng:** admin endpoints mục 3. Nav/shared badges qua FE-00.

- [ ] Tách luồng hiện có ở `/admin` thành trang nghiệp vụ, giữ overview gọn và liên kết đầy đủ; không xóa thao tác đang chạy được khi tách.
- [ ] Settlement lọc status, xem tenant/customer/eventId/chainSeq/retry/error và retry đúng trạng thái; refresh không gửi lại mutation.
- [ ] Reconciliation hiển thị `dbSettledIssuePoints`, `dbSettledRedeemPoints`, `dbSettledExpiredPoints`, `chainBalanceValue`, `deltaPoints`, status/details; không tự đổi mismatch thành matched vì chỉ tổng số dư gần nhau.
- [ ] Anchor phân biệt record/tx digest/storage evidence; chỉ link explorer khi network và digest hợp lệ. MOCK không tạo link Sui giả hoặc badge đã kiểm chứng.
- [ ] Audit logs tìm/lọc tập đã tải, copy correlation/resource ID, xử lý nội dung dài và XSS bằng render text. Chưa có export server toàn bộ thì ghi rõ phạm vi export.
- [ ] Anomalies hiển thị read-only với API hiện có; hold/release/reject/approval chờ BE-08. Mọi nút mới cần quyền và response backend, không review bằng cách xóa dòng cục bộ.
- [ ] Counters hiện tên counter; TPS/latency/treasury chi tiết chờ BE-04. Test retry lỗi, paused quota, EXPIRE report, mock digest, malicious log text, lỗi một panel và số dư chain chưa sẵn sàng.

### FE-10 — Giao diện các tích hợp còn chờ contract

**Tạo sau khi chốt từng API:** `frontend/app/merchant/audit/page.tsx`, `frontend/app/merchant/offline/page.tsx`, `frontend/app/admin/providers/page.tsx`, `frontend/app/merchant/modules/page.tsx`; domain files dưới `frontend/features/{evidence,offline,providers,modules}/`. Auth UI bổ sung qua FE-01.
**Phụ thuộc:** BE-02/03/04/07/09; không giả định toàn bộ cùng sẵn sàng.

- [ ] Identity: Web2 login/link status và lỗi consent/session từ API; không yêu cầu private key/seed/gas. Không tự viết zkLogin proof hoặc cất provider secret ở client.
- [ ] Evidence: danh sách/phạm vi/thời gian, quyền xem/tải, hash và kết quả verify; phân biệt “đã tải”, “đã đối chiếu hash”, “đã xác minh anchor”. Không dán nhãn Walrus/Seal chỉ vì record có URL.
- [ ] Offline: pending/submitting/accepted/conflict/rejected, last-sync, snapshot version/time/expiry, cap và lý do từ chối. Xếp hàng redeem không phải đổi điểm đã được chấp nhận.
- [ ] Không import adapter file/crypto Node của `sdk-ts` vào browser. Durable storage browser cần contract/storage adapter riêng; không tự đưa plaintext point/secret queue vào localStorage rồi gọi là offline an toàn.
- [ ] Providers: health/readiness, network/deployment, dữ liệu treasury/budget có timestamp; missing/stale/unavailable khác nhau. Không hiển thị khóa hoặc cho phép top-up/gửi tiền khi chưa có nghiệp vụ.
- [ ] Modules: catalog, entitlement, enable/deployment status đúng contract; trạng thái `REQUESTED` không đồng nghĩa đã deploy Move module.
- [ ] Viết browser test tương ứng khi mỗi contract được bàn giao: `frontend/e2e/{identity,evidence,offline,providers,modules}.spec.ts`.
- [ ] Ghi rõ phần nào mới UI-tested bằng fixture và phần nào đã chạy API thực. Tính năng chưa có backend vẫn là việc còn lại của dự án.

### FE-11 — Nghiệm thu và tài liệu frontend

**Sở hữu:** `frontend/e2e/acceptance.spec.ts`, test xuyên module, `frontend/README.md`, `docs/frontend/acceptance-2026-12-05.md`, `docs/frontend/screenshots/`, `docs/frontend/backend-contract-requests.md`. Test config/package do FE-00 cập nhật.

- [ ] Chạy lại test hiện có và mọi test mới; chạy lint/build trên trạng thái cuối cùng đã tích hợp, không chỉ trên từng gói rời.
- [ ] Chụp màn hình desktop/mobile của auth, merchant dashboard/history/rules/billing và admin tenants/settlements/audit. Dùng dữ liệu test, che bí mật/PII; screenshot không thay cho kiểm thử hành động.
- [ ] Browser acceptance có 2 tenant, ADMIN/MERCHANT/STAFF, pending/approved/suspended; thử direct URL chứ không chỉ kiểm tra menu ẩn.
- [ ] Kiểm tra 360px/768px/1440px, table overflow, bàn phím, focus, dialog, label, trạng thái loading/error/empty, contrast và reduced-motion.
- [ ] Test fixture/API interception để tái hiện lỗi; chạy một lượt với Core thật cho luồng đăng ký/duyệt/key/rules/issue/redeem/history. Ghi riêng backend failure, không đổi assertion để che lỗi ledger/settlement.
- [ ] Stripe sandbox, OAuth, Walrus/Seal, Enoki và Sui Testnet có evidence riêng khi đủ môi trường; build/frontend mock tests không chứng minh các dịch vụ này hoạt động thật.
- [ ] Lập bảng requirement → route → API → test → evidence → status. Không quy đổi số màn hình hoặc số test thành “101% hoàn thiện”.

## 6. Thứ tự chạy và cổng chất lượng

1. FE-00 ghi nhận baseline/diff, chốt shared contract và browser-test harness. Không chạy nhiều `npm ci`/build cùng một thư mục.
2. Hoàn thành FE-02 và FE-06, sau đó FE-05 chuyển settings sang route billing mới. Chạy test hồi quy các luồng cũ.
3. Tích hợp các gói API sẵn có; FE-00 cập nhật nav từng route đã đạt test. Phần campaigns và integration UI tiếp tục theo lịch bàn giao backend.
4. FE-11 chạy cả fixture acceptance và connected acceptance, ghi mọi blocker cùng log/correlationId đã làm sạch.

Lệnh từ `frontend/` trên Windows; mỗi lệnh chạy riêng:

```powershell
npm.cmd ci
node --test test/*.test.mjs
npm.cmd run lint
npm.cmd run build
```

Sau FE-00 thêm scripts, chạy thêm `npm.cmd run test:e2e` trên môi trường test đã cấu hình. `test:e2e` chưa tồn tại ở snapshot hiện tại. Node test runner hiện có chạy được helper `.mjs`; component/form cần browser test, không chỉ test chuỗi source.

Nếu môi trường gặp Node `os.userInfo()` lỗi, file SWC bị khóa, registry không truy cập hoặc Core chưa sẵn sàng: ghi nguyên nhân và lệnh thất bại; không đổi test/runtime product chỉ để có dấu xanh. Không dừng Node process không rõ chủ sở hữu.

Mỗi gói phải có diff giới hạn đúng ownership, kết quả lệnh và screenshot cho UI đã đổi. Test snapshot/ảnh đẹp một mình không đủ nghiệm thu nghiệp vụ.

## 7. Danh sách contract cần backend bàn giao

Các mã sau là ID trong tài liệu, không phải Jira ticket. Chủ backend quyết định URL/schema chính thức; frontend chỉ tích hợp khi có contract, ví dụ response và lỗi tương ứng.

| ID | Cần backend cung cấp | Gói FE nhận | Điều kiện hợp đồng tối thiểu |
|---|---|---|---|
| BE-01 | Campaign CRUD/lifecycle, preview và ngân sách | FE-03 | Tenant scope, rule version/concurrency token, lịch UTC, audience, budget/caps, transition/action permissions, conflict/errors, audit IDs |
| BE-02 | OIDC/Google, zkLogin/session và identity linking | FE-01/10 | Start/callback/session contract, state/nonce/audience validation phía server, link/unlink policy, failure states; không trả secret |
| BE-03 | Audit evidence list/download/verify | FE-10 | Scope/permission, manifest/hash/anchor/network, encryption/access status, expiry/availability và verify result có ý nghĩa rõ |
| BE-04 | Monitoring và sponsorship/treasury health | FE-09/10 | TPS/latency window+unit, lastUpdatedAt, network/deployment, sponsor budget/usage/status và stale/unavailable; không secret |
| BE-05 | Admin billing/paid revenue và subscription actions còn thiếu | FE-06/07 | Per-tenant subscription/invoice/payment status, currency+minor units, refund/cancel policy nếu hỗ trợ, measured collected revenue |
| BE-06 | Pagination/filter/export lịch sử và analytics nâng cao | FE-02/07/09 | Cursor/page, ordering, full-result scope, UTC range, dữ liệu expiry/spendable, metric definitions; quyền export tenant/admin |
| BE-07 | Tenant modules và access approval nâng cao | FE-08/10 | Catalog/version, entitlements, role permission matrix, approval workflow, provisioning/deployment states và audit |
| BE-08 | Fraud hold/review/release/reject | FE-09 | Reviewer permission, state/version, reason, exactly-once action, linkage ledger/outbox và audit; held chưa được settle |
| BE-09 | Offline authorization, sync và conflict handling | FE-10 | Tenant/customer/device-bound snapshot, version/asOf/expiresAt, caps, operation IDs/idempotency, per-operation outcome, reconciliation policy |

Thiếu API thì ghi vào `docs/frontend/backend-contract-requests.md`: màn hình/động tác bị chặn, dữ liệu cần, request/response ví dụ đề xuất, lỗi cần xử lý và test bị chặn. URL/schema đề xuất phải được gắn nhãn **proposed**, không nhập như contract thực vào production client.

## 8. Truy vết về yêu cầu đề tài gốc

| Yêu cầu | Gói frontend | Bằng chứng cần có |
|---|---|---|
| Merchant onboarding, tenant/access/approval | FE-01/08/10 | Auth/approval/RBAC browser flows và BE-07 cho quyền nâng cao |
| Earn/redeem, expiry, tiers, multiplier campaigns | FE-02/03 | Transaction retry/history EXPIRE, rules, campaign lifecycle + API |
| TypeScript SDK và AI-ready MCP | FE-04 | Hướng dẫn đúng module thật, credential flow; SDK/MCP runtime thuộc phần khác |
| Walletless/gasless | FE-01/09/10 | Web2 identity flow, sponsor status + provider evidence; không seed/gas prompt |
| Anti-fraud/anti-spam | FE-01/09/11 | 429/forbidden UI, anomaly review theo BE-08; HMAC/rate limit engine thuộc Core |
| Offline-first | FE-10 | Snapshot/cap/queue/conflict browser tests + BE-09 |
| Verifiable history, encrypted audit evidence | FE-02/09/10 | Settlement/explorer đúng network và evidence verify theo BE-03 |
| Infrastructure/chain/treasury monitoring | FE-09/10 | Đúng đơn vị, thời gian đo, stale/error states + BE-04 |
| Credit circulation, merchants, redemption, revenue | FE-07/06 | Charts/API definitions; revenue đã thu chờ BE-05 |
| Subscription/usage billing/Stripe | FE-06 | Idempotent Checkout, webhook-delayed state, invoice/payment, sandbox evidence |
| Fast response, security, HA, scalability | FE-00/02/11 | UI responsiveness/accessibility/failure handling; SLA và tải toàn hệ thống nghiệm thu riêng |
| User manual, installation, test documentation | FE-04/11 | README, hướng dẫn theo role, screenshots và requirement matrix |

Frontend không thể tự hoàn thành Move capability enforcement, PTB settlement, Seal encryption, mTLS, chống brute-force ở gateway hoặc uptime 99.9%. Các yêu cầu đó vẫn nằm trong phạm vi toàn dự án và phải có evidence của tầng chịu trách nhiệm.

## 9. Mẫu báo cáo bàn giao của từng gói

```text
Gói: FE-xx
Kết quả: người dùng thực hiện được hành động gì, với role nào
Files thay đổi: đường dẫn cụ thể, không gom thay đổi người khác
API đã nối: method/path + contract nguồn
Test đã chạy: command, số pass/fail/skip, ngày và môi trường
Ảnh: đường dẫn desktop/mobile và state quan trọng
Lỗi còn lại: mô tả tái hiện + correlationId/log đã làm sạch
Backend blocker: BE-xx, API/field cần và tiêu chí mở chặn
Trạng thái: TODO / IN_PROGRESS / UI_TESTED / API_BLOCKED / INTEGRATED / ACCEPTED
```

`UI_TESTED` chỉ có bằng chứng fixture/component/browser; `INTEGRATED` đã nối Core thật; `ACCEPTED` có luồng/role/error acceptance được kiểm chứng. Một gói có thể ghi riêng trạng thái các phần, ví dụ rules `ACCEPTED`, campaigns `API_BLOCKED`.

## 10. Prompt đưa cho Claude

```text
Bạn phụ trách frontend OctaPoint theo tài liệu:
docs/superpowers/plans/2026-12-05-claude-frontend-handoff.md

Đọc AGENTS.md, frontend/AGENTS.md và tài liệu này trước khi sửa.
Mục tiêu là yêu cầu đề tài gốc, giữ tech stack hiện có và thiết kế đang dùng.
Chỉ sửa frontend và tài liệu frontend; backend/SDK/MCP/Signer/Move do đầu việc khác xử lý.
Giữ nguyên các thay đổi chưa commit của người khác. Đối chiếu source/OpenAPI
hiện tại vì backend đang thay đổi; đừng dựa vào snapshot cũ như bằng chứng đã chạy.

Bắt đầu bằng kiểm kê diff và FE-00, tiếp theo FE-02 + FE-06.
Thực hiện từng gói có test hành vi, API thật và screenshot theo quyền truy cập.
Chỉ người tích hợp sửa shared API/store/layout/global CSS/package/test config.
Nếu chia nhiều session, giao file ownership và contract trước để tránh cùng sửa file.

API thiếu: ghi backend-contract-requests với ví dụ proposed, làm tiếp phần độc lập,
không dựng endpoint hoặc dữ liệu giả rồi báo đã hoàn tất.
Ưu tiên sửa billing simulated cũ, hỗ trợ EXPIRE, giữ idempotency khi timeout,
giữ customer filter khi SSE refresh và thể hiện đúng quyền STAFF/tenant status.

Cuối mỗi gói báo files, hành vi, test commands/results, screenshots và blocker.
Cuối đợt chạy lint/build/test + browser acceptance với Core thật, lập requirement
matrix. Chỉ báo ACCEPTED cho luồng đã có bằng chứng; phân biệt provider sandbox
acceptance với fixture tests và giao diện chưa có backend.
```
