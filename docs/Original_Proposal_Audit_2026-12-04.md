# Đối chiếu OctaPoint với đề tài gốc — 04/12/2026

## Kết luận và cách chấm

**Ước lượng hoàn thiện khoảng 63%, nên trình bày dưới dạng khoảng 60–70% so với toàn bộ đề tài gốc.** Đây là đánh giá mức bao phủ yêu cầu có trọng số, không phải tỷ lệ dòng code, thời gian đã bỏ ra hay kết quả nghiệm thu chính thức. Những tích hợp chưa triển khai có thể tốn công không tương xứng với phần trăm còn lại.

Đánh giá working tree tại thời điểm rà soát, gồm thay đổi chưa commit. Không dùng nhãn MVP, Should/Could hay Future Work trong docs để loại yêu cầu mà đề tài gốc đã nêu. Không sửa mã ứng dụng trong lượt đánh giá.

Giữ Java 25/Spring Boot, PostgreSQL, Redis, Next.js, TypeScript SDK/MCP, Signer hiện tại và Sui Move. Không trừ điểm chỉ vì Java thay Hono, REST thay gRPC giữa SDK/Core, SSE thay Socket.IO hoặc analytics đang dùng PostgreSQL thay ClickHouse. Đánh giá tính năng và bằng chứng đạt yêu cầu. Enoki/zkLogin, Stripe, Walrus/Seal được ghi là thiếu tích hợp đúng đề tài; bổ sung adapter không đòi hỏi thay Core.

| Nhóm theo đề tài gốc | Trọng số | Hoàn thành ước lượng | Đóng góp |
|---|---:|---:|---:|
| Merchant onboarding, tenant, RBAC, API credentials | 10% | 90% | 9,00 |
| Core credit, ledger, idempotency, bảo vệ API | 15% | 85% | 12,75 |
| Dynamic rules, tier, expiry, campaigns | 12% | 45% | 5,40 |
| Move objects, quyền hạn, settlement và batch | 13% | 65% | 8,45 |
| SDK TypeScript và MCP cho AI Agent | 12% | 80% | 9,60 |
| Walletless authentication và gas sponsorship | 8% | 30% | 2,40 |
| Audit evidence, đối soát, Walrus và mã hóa | 8% | 45% | 3,60 |
| Admin monitoring, analytics, subscription/billing | 8% | 65% | 5,20 |
| Offline-first | 6% | 25% | 1,50 |
| NFR, kiểm chứng và tài liệu toàn đề tài | 8% | 60% | 4,80 |
| **Tổng** | **100%** | | **62,70/100** |

Công thức: tổng(trọng số × mức hoàn thiện). Các mức hoàn thiện là nhận định kỹ thuật từ code và bằng chứng dưới đây; sai số phù hợp khoảng ±5–7 điểm phần trăm. Test/build đạt không đồng nghĩa tính năng đầy đủ hoặc đạt production/SLA.

## Những phần đã có thực chất

- **Onboarding và tenant:** đăng ký, đăng nhập password/JWT, admin duyệt/thay đổi trạng thái tenant; role ADMIN/MERCHANT/STAFF; kiểm tra tenant và quyền ghi ở backend. API key tạo/rotate/revoke và scopes. Bằng chứng: `backend/src/main/java/com/octapoint/core/portal/AuthController.java`, `portal/PortalController.java`, `admin/AdminController.java`, `apikey/ApiKeyService.java`.
- **Credit engine:** issue, redeem, balance, history; khóa customer khi ghi; idempotency theo tenant/action; ledger và outbox; retry, ordering theo customer, trạng thái pending/settled/failed/paused gas quota. Bằng chứng: `ledger/LedgerService.java`, `outbox/OutboxSettlementWorker.java`, migrations V1–V7.
- **Bảo vệ API:** HMAC-SHA256, timestamp/nonce, Redis replay/rate limit, key scopes; Redis nonce store trả lỗi khi unavailable. API secrets dùng AES-GCM. Anomaly có hai rule ngưỡng: một lần issue lớn và nhiều giao dịch theo customer trong một phút. Bằng chứng: `security/HmacFilter.java`, `security/RedisNonceStore.java`, `security/*RateLimit*`, `anomaly/AnomalyService.java`.
- **Blockchain:** Move có `CreditAccount`, `AdminCap`, balance/sequence invariants và settlement events; Signer dùng Sui gRPC, tạo account và gửi issue/redeem thật. Đây đã là triển khai object-centric ở mức account, không chỉ lưu transaction hash vào DB. Bằng chứng: `contracts/octapoint_move/sources/octapoint.move`, `signer/src/sui.ts`.
- **Portal:** merchant dashboard, form cấp/đổi điểm, history có trạng thái settlement, API keys, cấu hình rule, analytics, webhook/staff/billing settings; admin tenants, gas quota, settlements/retry, counters, reconcile, anchor và audit logs. Các trang gọi API thật. Bằng chứng: `frontend/app/merchant/`, `frontend/app/admin/`.
- **SDK/MCP:** SDK issue/redeem/balance/history/rules/summary, ký HMAC, xác minh webhook, offline FIFO queue. MCP có bốn read tools và hai tools prepare/confirm bonus grant khi bật write mode. Bằng chứng: `sdk-ts/src/`, `mcp-server/src/server.ts`.
- **Tài liệu:** đã có URD/SRS, UML, architecture, ERD/Move specification, OpenAPI/HMAC, SDK/MCP guide, test plan, installation/operation/demo guide và user manual. Cần mở rộng theo full scope, không cần viết lại từ đầu.

## Khoảng trống theo yêu cầu gốc

| Yêu cầu | Thực tế và phần còn thiếu |
|---|---|
| Self-service + dynamic module deployment | Onboarding/approval/API keys có; chưa thấy cơ chế tenant tự triển khai/cấu hình phiên bản module Move hoặc policy module tương đương. |
| Earn/redeem ratios và tiers | Có logic Java, ngưỡng Bronze/Silver/Gold và multiplier. Chưa có rule/policy có thể lập trình và thực thi trên Move như đề tài. |
| Expiration logic | `LedgerService.issue` tạo `expiresAt`; chưa thấy worker trừ điểm hết hạn, phân bổ phần điểm còn hiệu lực khi redeem, hoặc sự kiện expiry đồng bộ lên chain. Lưu ngày hết hạn không phải thực thi hết hạn. |
| Multiplier campaigns | Có multiplier theo tier; chưa thấy campaign entity, thời gian bắt đầu/kết thúc, tập khách hàng mục tiêu, ngân sách/hạn mức, kích hoạt và kết thúc campaign. |
| Object lifecycle + fine-grained permissions | Có account và AdminCap, số dư/sequence. Account được tạo thuộc Signer; dùng AdminCap chung. Chưa có capability/policy theo tenant, đầy đủ quy tắc sở hữu/chuyển giao/hết hạn và rule nâng cao trên chain. Không bắt buộc mỗi điểm phải là một object riêng. |
| High-concurrency batch settlement/PTBs | Có Transaction builder và outbox polling nhưng mỗi event gọi settlement riêng. `processPendingBatch` synchronized, xử lý vòng lặp tuần tự; chưa có PTB chứa nhiều nghiệp vụ hay bằng chứng parallel settlement across merchants. AdminCap dùng chung cần đo contention trước khi tuyên bố mở rộng tuyến tính. |
| Walletless qua Google OAuth/zkLogin | Auth hiện là email/password/JWT; người dùng không cần giữ ví vì Signer giữ khóa. Chưa có luồng OAuth/zkLogin, ánh xạ identity/wallet và phục hồi phiên tương ứng. |
| Gasless qua Enoki Sponsored Transactions | Người dùng không tự trả gas, nhưng Signer tự ký/trả gas và Core có gas quota. Chưa có Enoki sponsor request/policy/treasury integration. Gas quota không tương đương Enoki treasury monitoring. |
| MCP tools/prompts và campaign automation | Read tools và bonus có xác nhận đã có. Chưa có MCP prompts được đăng ký và workflow quản lý/kích hoạt campaign; bonus grant đơn lẻ chưa đáp ứng chiến dịch tự động. |
| SDK webhook listeners | Có webhook backend và helper verify chữ ký; chưa thấy abstraction listener/receiver sẵn dùng trong SDK. SDK hiện dùng HTTP fetch/REST; không trừ điểm chỉ vì transport này. |
| Encrypted audit evidence trên Walrus | `AnchorService` neo hash lên Sui và có upload PoC tùy chọn. Payload Walrus chỉ là project/hash/entryCount/timestamp, chưa phải bộ chứng cứ ledger/invoice có mã hóa; chưa có Seal/access policy, tải về/giải mã/xác minh, retention và phục hồi. |
| Reconciliation | Có so tổng DB settled ledger với tổng Sui account. Chưa thấy đối soát theo account/tenant và phạm vi deployment để tách dữ liệu lịch sử của Signer. Artifact demo ghi MISMATCH_ALERT, delta 140; cần giải quyết nguyên nhân/phạm vi, không coi mismatch là đối soát thành công. |
| Anomaly prevention | Có cảnh báo sau giao dịch bằng rule ngưỡng. Chưa có workflow chặn/giữ giao dịch nghi vấn, cấu hình rule theo tenant hoặc xử lý/đóng cảnh báo. HMAC/Move không tự ngăn gian lận từ người có quyền hợp lệ. |
| Infrastructure monitoring | Có health, Micrometer counters và trạng thái settlement/gas quota. Chưa có hệ thống hoàn chỉnh cho TPS, latency percentiles, chain execution, treasury balance, alerts và lịch sử giám sát. |
| Analytics | Có tổng cấp/đổi, redemption ratio, daily series, top customers và tenant statistics; chưa có đầy đủ redemption velocity theo thời gian và doanh thu thực thu. Đang đọc dữ liệu PostgreSQL và tổng hợp trong Java; cần kiểm chứng ở volume lớn, không bắt buộc chuyển DB chỉ để khớp tên công nghệ. |
| Subscription & Stripe | Có plan, lượng sử dụng tháng, phí dự tính; API trả `billingMode=SIMULATED`. Chưa có Stripe subscription/checkout, webhook billing, payment state, invoice thanh toán, thất bại thanh toán và enforcement theo billing lifecycle. |
| Offline balance checks | Queue chỉ lưu trong RAM, không có cache/snapshot balance dùng offline và không tồn tại qua restart. |
| Offline asynchronous batch write-back | Queue flush tuần tự từng HTTP request, giữ idempotency/order tốt. Chưa có durable queue, conflict reconciliation, offline spending limits/reservations và batch PTB write-back. Không nên xem enqueue redeem là đã redeem offline an toàn. |
| Sub-100ms | Có benchmark script và báo cáo lịch sử cho API off-chain; chưa chạy lại ở code hiện tại. `getBalance` đọc repository trực tiếp, chưa thấy Redis balance cache. Thời gian API response không phải thời gian Sui finality. |
| Enterprise security | Có HMAC/RBAC/AES-GCM cho API secret, nhưng chưa thấy mTLS, Seal hoặc bảo vệ toàn bộ dữ liệu audit ở trạng thái lưu trữ. Hàm AES có thể dùng key 16/24/32 byte, nên không thể suy ra mọi deployment luôn AES-256. |
| HA 99.9% | Có Docker Compose, healthcheck, CI; chưa có bằng chứng redundant Core/Signer/DB, failover, soak/uptime và restore drill. Worker synchronized chỉ điều phối trong một JVM, cần cơ chế claim/lease DB khi chạy nhiều instance. |
| Documents/UML/Test Plan | Đã có nền tài liệu; cần traceability full original proposal → implementation → acceptance evidence, bổ sung luồng còn thiếu và đồng bộ số liệu cũ. Tài liệu đặt tính năng vào Future Work không làm yêu cầu gốc biến mất. |

## Bằng chứng kiểm chứng

### Chạy mới trong lượt đánh giá 04/12/2026

Dùng dependencies đang cài; không chạy lại npm ci, không thay dependency hoặc khởi động lại dịch vụ nghiệp vụ.

| Module | Lệnh | Kết quả |
|---|---|---|
| Backend | `mvn --batch-mode verify` | BUILD SUCCESS; 36 test tổng, 29 thực thi, 7 skipped; 0 failure/error |
| TS SDK | `npm test`, `npm run build` | 14/14 đạt; build đạt |
| MCP | `npm test`, `npm run build` | 8/8 đạt; build đạt |
| Signer | `npm test`, `npm run build` | 6/6 đạt; build đạt |
| Frontend | `npm run lint`, `npm run build` | Cả hai exit 0 |

7 backend test bị skip gồm 3 Redis integration và 4 PostgreSQL migrations do chưa cung cấp môi trường integration. Không suy diễn backend verify lần này thành đã kiểm chứng PostgreSQL/Redis thật. Log mới nằm trong `.planning/2026-12-04-original-proposal-audit-2026-12-04/`.

Chưa chạy mới Java SDK, Move build/test, browser acceptance, live Sui, Walrus, benchmark/load hoặc failover trong lượt audit này. Không publish, upgrade hay gửi giao dịch chain mới.

### Bằng chứng lịch sử, không phải kết quả chạy mới

- `docs/E2E_Verification_2026-12-02.md`: package/digests và account state trên Sui Testnet đã được ghi lại.
- `docs/Demo_Verification_2026-12-03.md` và `.demo/acceptance.json`: luồng SDK/portal/MCP, HMAC/webhook/SSE, quota/retry, anchor có kết quả; reconciliation MISMATCH_ALERT, deltaPoints 140.
- `.demo/browser-acceptance.json`: danh sách 12 checks của portal; artifact không cung cấp chi tiết từng assertion.
- `docs/Test_Plan_and_Report.md`: ghi p95 off-chain issue 69,18 ms; redeem 66,70 ms; balance 36,85 ms, 20 VU, 1.000 request/endpoint, gasQuota=0. Có script benchmark, nhưng đây là số liệu lịch sử và không chứng minh throughput settlement trên Sui hay latency của code hiện tại.
- Báo cáo 03/12 ghi 38 backend tests với PostgreSQL/Redis và 6 Move tests. Không dùng những con số này để thay cho kết quả chạy mới ở trên.

## Thứ tự hoàn thiện đề xuất trên stack hiện có

1. **Đóng đúng nghiệp vụ loyalty:** expiry thật có ledger event và settlement; campaign scheduling/targeting/budget; rule version và policy/capability Move theo tenant. Bổ sung acceptance tests cho hết hạn, campaign và authorization.
2. **Đóng ba luồng tích hợp sản phẩm:** OAuth/zkLogin + sponsor adapter/treasury; billing Stripe thực; encrypted audit evidence trên Walrus với quy trình tải về và xác minh. Giữ ChainClient và Core hiện tại.
3. **Đóng offline và batch:** queue bền vững, balance snapshot có phiên bản, giới hạn chi tiêu offline và conflict handling; batch API/PTB; worker claim/lease khi nhiều instance; đo throughput thực tế.
4. **Đóng vận hành/nghiệm thu:** reconcile theo tenant/account/deployment, mTLS, giám sát TPS/latency/treasury và cảnh báo, kiểm thử Redis failure/DB restore/failover, load test code hiện tại, audit độc lập và E2E full scope. Đồng bộ URD/SRS/UML/test traceability.

Phần còn lại là một số luồng nghiệp vụ và tích hợp lớn, không chỉ chỉnh UI hoặc bổ sung tài liệu. Nền core/portal/SDK/MCP đủ rõ để tiếp tục trên kiến trúc hiện có; chưa có cơ sở gọi hoàn thành toàn đề tài hay sẵn sàng enterprise production.
