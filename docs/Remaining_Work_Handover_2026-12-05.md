# OctaPoint — bàn giao phần việc còn lại

**Ngày chụp trạng thái:** 05/12/2026  
**Mục tiêu:** tiếp tục hoàn thiện theo đề tài gốc, giữ nguyên tech stack đang triển khai.  
**Cơ sở:** working tree tại thời điểm bàn giao; thay đổi hiện có chưa được commit.

## Trạng thái hiện tại

Ước tính trao đổi gần nhất khoảng **71%**, nhưng đây là ước lượng kỹ thuật, chưa phải nghiệm thu và chưa được tính lại bằng cùng một ma trận trọng số sau các thay đổi mới. Không tuyên bố đạt 101% cho tới khi mọi yêu cầu gốc có kiểm thử và bằng chứng phù hợp.

Các phần đã được bổ sung hoặc mở rộng kể từ audit 04/12:

- **Hết hạn điểm:** credit lots, phân bổ khi redeem và worker ghi nhận expiry qua ledger; migration `V8__credit_lots_and_expiry.sql`.
- **Campaign:** domain/service, lịch và lifecycle, audience, multiplier, giới hạn ngân sách, cấp thưởng qua ledger, API merchant và trang `/merchant/campaigns`; migration `V10__loyalty_campaigns.sql`.
- **Billing:** Stripe checkout/subscription, trạng thái invoice/payment và xử lý webhook có chữ ký/idempotency; migration `V9__stripe_subscription_billing.sql`. Đây là tích hợp code, chưa có xác minh sandbox trực tiếp.
- **Offline queue:** SDK có durable queue, snapshot AES-256-GCM và kiểm thử phục hồi/tính toàn vẹn. Chưa có snapshot số dư offline, hạn mức chi offline, reconciliation/conflict policy hoặc batch PTB phía server.
- **SDK/MCP:** SDK đọc campaign; MCP có tool đọc campaign và prompt lập đề xuất, ngoài luồng grant cần xác nhận hai bước sẵn có.
- **Merchant/Admin portal:** có thêm campaign, billing và các trang quản trị analytics/settlement/reconciliation/anchor/anomaly. Các màn hình phụ thuộc API chưa có vẫn phải được đánh dấu blocker.

### Bằng chứng kiểm thử gần nhất

| Phần | Kết quả đã ghi nhận | Phạm vi chưa được chứng minh |
|---|---|---|
| Backend | Bộ test tập trung sau thay đổi campaign: **12 đạt, 0 lỗi**; backend `verify` trước lượt tích hợp MCP campaign: **57 đạt, 0 lỗi, 7 skipped** | Cần chạy lại full `verify` trên working tree cuối; DB PostgreSQL/Redis integration còn phụ thuộc môi trường |
| TypeScript SDK | **21 test đạt**, build đạt | Chưa chứng minh POS offline spend an toàn hoặc batch settlement live |
| MCP | **10 test đạt**, build đạt sau cập nhật assertion số tool | Chưa có campaign mutation/automation đã xác nhận và persisted proposal workflow |
| Frontend | Lint/build đạt; **43 Node tests đạt** trong lượt chạy sạch | Chưa có browser acceptance end-to-end với Core thật, mobile/accessibility acceptance |
| Stripe | Provider/webhook tests **8 đạt** theo bàn giao triển khai | Chưa cấu hình Stripe sandbox và đối chiếu webhook/invoice thực |
| Signer, Java SDK, Move | Chưa có kết quả xác minh mới sau toàn bộ thay đổi hiện tại | Cần chạy lại test/build; Move cần Sui CLI hoặc image Docker đã cấu hình |

Các con số thuộc những lượt chạy khác nhau. Chạy lại bộ xác minh cuối trước khi phát hành báo cáo nghiệm thu. Không xem test/build là bằng chứng live Sui, Stripe, Enoki, Walrus hoặc SLA.

## Phần việc còn lại — theo thứ tự ưu tiên

### P0 — Hoàn tất và khóa nghiệp vụ credit/campaign

- Rà soát credit lot migration trên PostgreSQL thật, đặc biệt chuyển số dư lịch sử, nhiều lần redeem/expiry đồng thời, retry idempotent và khôi phục sau lỗi transaction.
- Bổ sung acceptance test cho campaign: biên thời gian UTC, audience, tier stacking, trần theo khách/chiến dịch, race condition giữa nhiều request và tenant isolation.
- Làm rõ/hoàn thiện rule versioning và policy/capability enforcement trên Move. Java rule hoặc role ở API không thay thế authorization on-chain.
- Bổ sung workflow fraud hold/review/release/reject có người duyệt, audit trail và đảm bảo giao dịch HELD không tạo settlement trước quyết định.
- Đồng bộ OpenAPI, SDK/MCP guide, User Manual và test report với API/route thực tế; các bảng trong báo cáo cũ có thể còn ghi bốn MCP read tools hoặc campaign chưa có.

**Điều kiện hoàn tất:** migration PostgreSQL từ dữ liệu hiện có chạy được; kiểm thử concurrency/tenant authorization đạt; trạng thái ledger, outbox và chain nhất quán; tài liệu mô tả đúng contract hiện hành.

### P1 — Đóng batch settlement, worker đa instance và đối soát

- Thay điều phối chỉ trong một JVM bằng DB-backed claim/lease có timeout, reclaim và không xử lý lặp khi chạy nhiều worker.
- Thiết kế batch endpoint và PTB cho tập giao dịch tương thích; bảo toàn thứ tự per customer, idempotency và kết quả từng entry. Đo trước khi khẳng định throughput cao.
- Mở rộng Move capability theo tenant/chủ thể và kiểm thử truy cập trái phép, sequence, expiry và batch.
- Định danh reconciliation theo tenant, customer/account, package, network và deployment; điều tra mismatch lịch sử trong demo trước khi ghi nhận “matched”.
- Thêm dashboard/metrics có đơn vị và cửa sổ đo rõ cho TPS, latency, lỗi chain, queue age và trạng thái sponsor; không gắn nhãn TPS cho counter tích lũy.

**Điều kiện hoàn tất:** kiểm thử nhiều worker không duplicate; retry và lease hết hạn hoạt động; reconciliation scoped trả mismatch đúng; Move build/test và batch acceptance có evidence trên testnet khi môi trường sẵn sàng.

### P1 — Hoàn tất offline-first từ snapshot đến đồng bộ

- Bổ sung balance snapshot gắn tenant/customer/device, version, `asOf`, expiry và chữ ký/xác thực nguồn.
- Định nghĩa hạn mức chi offline, reservation và hành vi khi snapshot hết hạn; thiếu hoặc stale snapshot không được phép xác nhận redeem.
- Thiết kế conflict resolution khi redeem offline cạnh tranh với giao dịch online; phân biệt rõ `QUEUED`, `SUBMITTED`, `ACCEPTED`, `REJECTED` và `SETTLED`.
- Bổ sung batch write-back/API/PTB có kết quả per-operation, retry giữ idempotency và recovery sau mất kết nối/crash.
- Chọn storage adapter phù hợp môi trường SDK: file hiện có không tự đáp ứng browser/POS; đưa khóa mã hóa qua cơ chế quản lý an toàn, không lưu khóa cạnh snapshot.

**Điều kiện hoàn tất:** test restart recovery, tamper, stale snapshot, vượt hạn mức, conflict online/offline, unknown submit và retry; UI/MCP không biểu diễn thao tác xếp hàng như số dư đã đổi.

### P1 — Tích hợp các nhà cung cấp theo đề tài gốc

- **Enoki/zkLogin:** identity/OIDC link, zkLogin session/proof, sponsored transaction policy, request status, idempotency, quota/treasury monitoring và lỗi provider. Giữ adapter phía server và ChainClient boundary; không đưa secret vào browser.
- **Stripe:** chạy sandbox với test keys, Checkout, đổi gói, toàn bộ event webhook đã cấu hình, duplicate/replay, payment failed/cancel/renewal và đối chiếu trạng thái trong Stripe Dashboard với DB/portal.
- **Walrus + Seal:** xuất manifest ledger/audit đã mã hóa trước upload; kiểm soát quyền truy cập/giải mã, tải về, verify hash/anchor, retention và lỗi provider. Upload metadata/hash PoC hiện tại không phải audit evidence mã hóa hoàn chỉnh.
- **mTLS:** xác định trust/certificate lifecycle giữa Core và Signer, cấu hình triển khai và kiểm thử từ chối kết nối thiếu/sai chứng chỉ.

**Điều kiện hoàn tất:** adapter contract/failure tests xanh; sandbox evidence lưu riêng và đã làm sạch secrets; trạng thái `UNAVAILABLE`/lỗi không bị trình bày như thành công. Không tuyên bố tích hợp live nếu chỉ chạy mock/fixture.

### P2 — Đóng portal và API còn thiếu

Đối chiếu [frontend acceptance](frontend/acceptance-2026-12-05.md) và [backend contract requests](frontend/backend-contract-requests.md). Các blocker chính cần API/Core xác nhận trước khi gắn UI:

- BE-02: OAuth/zkLogin và identity linking.
- BE-03: audit evidence manifest, download và verify.
- BE-04: metrics theo cửa sổ đo và sponsor treasury.
- BE-05: trạng thái subscription/invoice/payment, doanh thu đã thu.
- BE-06: pagination/filter/export và định nghĩa metric.
- BE-07: module catalog/entitlements và permission matrix.
- BE-08: anomaly hold/review/release/reject.
- BE-09: offline snapshot/cap/conflict/reconciliation.

Campaign API BE-01 đã có triển khai ban đầu; cần cập nhật bảng blocker này sau khi chạy acceptance với Core thật. Hoàn tất browser flows cho merchant onboarding → approval → API key → rules/campaign → issue/redeem/expiry → settlement/history; kiểm tra role STAFF, cross-tenant isolation, viewport mobile/tablet/desktop, keyboard/focus và accessibility.

**Điều kiện hoàn tất:** mỗi luồng được ghi `UI_TESTED`, `INTEGRATED` hoặc `ACCEPTED` theo bằng chứng; API/provider unavailable hiện rõ; không có mock fallback trong portal production.

### P2 — NFR, triển khai và nghiệm thu toàn đề tài

- Chạy benchmark lại trên revision hiện tại; ghi workload, concurrency, dataset, môi trường và p50/p95/p99. Tách API latency khỏi thời gian finality của Sui.
- Kiểm thử Redis unavailable (fail-closed), PostgreSQL restart/recovery, outbox restart, provider timeout, dead-letter/retry, backup/restore và multi-instance failover.
- Đo HA theo khoảng thời gian có ý nghĩa; 99.9% uptime là mục tiêu cho tới khi có dữ liệu vận hành, không được suy ra từ Docker healthcheck.
- Thực hiện threat/security review cho HMAC, nonce, replay, scopes, secrets, PII, fraud flow, Move authorization và webhook signature; hoàn thiện secret scanning và dependency review.
- Cập nhật requirement traceability: từng yêu cầu đề tài gốc → module/source → API/UI → automated test → bằng chứng chấp nhận/trạng thái/blocker.
- Chạy full repo checks, lưu log/ngày/môi trường và cập nhật SRS, URD, architecture, ERD/Move spec, install/operation guide, test plan, demo guide và user manual.

## Lệnh xác minh đề xuất

Chạy từ repository root sau khi cấu hình môi trường kiểm thử; các lệnh live không được chạy với credentials production:

```powershell
powershell -ExecutionPolicy Bypass -File .\test\verify.ps1 -SkipDockerChecks
```

Sau đó chạy Move và Compose nếu Docker/Sui CLI sẵn sàng:

```powershell
powershell -ExecutionPolicy Bypass -File .\test\verify.ps1
```

Chạy Stripe sandbox acceptance riêng theo [Stripe billing guide](stripe-billing.md). Chỉ chạy demo có giao dịch Sui khi chọn đúng Testnet và đã xác nhận package/account cấu hình. Ghi rõ mọi test bị skip do thiếu PostgreSQL, Redis, Docker, Sui CLI hoặc provider credentials.

## Nguyên tắc khi nhận việc

- Giữ Java 25/Spring Boot, PostgreSQL/Flyway, Redis, Next.js, TypeScript SDK/MCP/Signer và Sui Move; không thay công nghệ để làm đẹp độ bao phủ.
- Làm việc trên working tree có nhiều thay đổi chưa commit. Trước khi sửa, ghi lại `git status --short`; không reset/stash/clean hoặc ghi đè thay đổi sẵn có.
- Mọi schema update là migration mới, không sửa migration đã áp dụng.
- Với mỗi tính năng: viết test tập trung, xác nhận lỗi trước khi sửa, implement theo contract, chạy test tương ứng và cập nhật tài liệu cùng lượt.
- Không commit/publish/deploy hay gửi giao dịch chain production trong phạm vi bàn giao này.
- Báo cáo từng gói: hành vi hoàn thành, file thay đổi, API contract, test command/kết quả, môi trường, ảnh/evidence, blocker còn lại và trạng thái `TODO` / `IN_PROGRESS` / `UI_TESTED` / `INTEGRATED` / `ACCEPTED`.

## Tài liệu nguồn để tiếp tục

- [Đối chiếu với đề tài gốc](Original_Proposal_Audit_2026-12-04.md) — audit nền; cần cập nhật lại sau thay đổi campaign, expiry, Stripe và durable queue.
- [Kế hoạch hoàn thiện toàn đề tài](superpowers/plans/2026-12-04-full-proposal-completion.md) — task breakdown kỹ thuật ban đầu.
- [Nghiệm thu frontend](frontend/acceptance-2026-12-05.md) — trạng thái UI và danh sách hợp đồng backend.
- [Yêu cầu contract cho frontend](frontend/backend-contract-requests.md) — API đề xuất/blocker.
- [Hướng dẫn Stripe](stripe-billing.md) và [hướng dẫn SDK/MCP](SDK_and_MCP_Guide.md).
- [Test runner repo](../test/README.md).
