# Báo cáo chạy thử OctaPoint — 28/11/2026

## Kết luận

Mã nguồn build/test đạt, nghiệp vụ off-chain chạy trên PostgreSQL mới. **Chưa sẵn sàng demo trọn luồng trên cấu hình hiện tại hoặc triển khai production**: database cũ không nâng cấp được, và package Sui đang cấu hình thiếu hàm mà Signer gọi. Không có giao dịch nào trong lần smoke này đạt SETTLED.

Phạm vi là working tree hiện tại, bao gồm các thay đổi backend chưa commit có sẵn trước lần kiểm tra. Không sửa mã nghiệp vụ, không repair/reset/xóa database cũ, không publish contract. Log ở `.planning/2026-11-28-readiness-audit/`.

## Kết quả thực thi

| Thành phần | Lệnh / kiểm tra | Kết quả |
|---|---|---|
| Backend | `mvn --batch-mode verify` | PASS, 14 tests, 0 failure/error/skip; tạo JAR |
| Java SDK | `mvn --batch-mode test` | PASS, 3 tests |
| TypeScript SDK | `npm ci`, `npm test`, `npm run build` | PASS, 4 tests; lần cài đầu lỗi mạng, thử lại thành công |
| MCP server | `npm ci`, `npm test`, `npm run build` | PASS, 2 tests |
| Signer | `npm ci`, `npm test`, `npm run build` | PASS, 2 tests |
| Frontend | `npm ci`, `npm run lint`, `npm run build` | PASS; production server khởi động được |
| Move | `sui move build`, `sui move test` qua container | PASS, 6 tests; có cảnh báo self-transfer |
| Compose | `docker compose up -d --build postgres redis signer core` | Build thành công; Core thoát ở migration V4 |
| Core + DB mới | Database riêng `octapoint_audit_20261128`, cổng 8081 | V1–V7 thành công, health UP |
| Signer | `/health`, authenticated `/internal/balance` | UP, configured v2; đọc Sui balance thành công, accountCount 0 |
| Frontend HTTP | `/`, `/login`, `/register`, `/merchant`, `/admin` | HTTP 200; chưa kiểm thử thao tác/hiển thị bằng trình duyệt |

Tổng 31 tests qua ở 5 module có test và Move. Frontend không có test script trong package.json. Test pass không đồng nghĩa production flow pass.

## Smoke test trên database riêng

Chạy SDK demo với `OCTAPOINT_BASE_URL=http://localhost:8081`:

- Đăng ký merchant, đăng nhập admin, duyệt tenant, đăng nhập merchant, tạo API key và lưu rule: thành công.
- Issue 100.000 VND → 100 điểm; gọi lại cùng idempotency key với nonce mới trả cùng transaction và balance 100.
- Replay cùng nonce → 401 `AUTH_NONCE_REUSED`; chữ ký giả → 401 `AUTH_INVALID_SIGNATURE`.
- Redeem 30 → còn 70; redeem 100 → 422 `INSUFFICIENT_BALANCE`.
- Dashboard và audit logs đọc được; 12 audit records ở cuối demo.
- ISSUE hết 3 retries → FAILED, không có digest; REDEEM → PENDING, retryCount 0 vì có event FAILED trước đó của cùng khách hàng.
- Demo vẫn exit 0 và in `Demo finished cleanly!` dù settlement thất bại.

## Phát hiện và phương án xử lý

### P0 — Database cũ lệch schema/lịch sử migration

Core cổng 8080 dừng ở `V4__mvp_complete_schema.sql`, dòng 31: `relation "customer" does not exist`. PostgreSQL cũ có Flyway V1–V3 đánh dấu thành công nhưng chỉ có tenants, api_keys, balances, ledger_entries, outbox_events và flyway_schema_history; thiếu customer và idempotency_record mà V2 hiện tại định nghĩa.

Database sạch áp dụng đủ V1–V7 và Core khởi động, xác nhận đây là lỗi đường nâng cấp database cũ. Dữ liệu và lịch sử hiện tại không tương ứng với V2 nguồn hiện tại; không thể suy ra chính xác mọi thay đổi lịch sử chỉ từ lần kiểm tra này. Lỗi DNS postgres lúc đầu không còn xuất hiện sau Compose recreate.

**Xử lý:** backup trước; trích schema/history và kiểm tra dữ liệu cũ, tạo bản sao để thử nâng cấp. Thiết kế bước tương thích chạy trước V4 hoặc quy trình chuyển dữ liệu sang schema chuẩn, có mapping balances/ledger/customer và đối soát. Chỉ thêm V8 sẽ không cứu được DB bị dừng tại V4. Không tiếp tục dùng Flyway repair như cách thay thế việc khôi phục schema. Nếu chỉ cần demo mới, dùng DB riêng sạch đã kiểm chứng; không xóa volume cũ.

**Nghiệm thu:** snapshot database cũ nâng cấp qua V7, dữ liệu/balance đối soát đúng, Core 8080 UP, restart lặp lại thành công.

### P0 — Package Sui không khớp giao diện Signer v2

Log Signer khi tạo account: `unable to find function ...::octapoint::create_credit_account`. Hàm này có trong source Move hiện tại, nhưng package trên mạng mà Signer gọi không cung cấp được. `configured=true` chỉ chứng minh cấu hình hiện diện, không xác nhận tương thích contract.

**Xử lý:** xác nhận RPC/network và ABI của package đã publish; publish/upgrade đúng source v2 theo quy trình triển khai, lấy đúng package ID và AdminCap cùng mạng/đúng quyền, kiểm tra gas, rồi cập nhật cấu hình ngoài Git và recreate Signer. Việc publish chưa thực hiện trong lần kiểm tra. Sau đó dùng endpoint admin retry event FAILED; worker hiện có cơ chế retry thủ công và giữ thứ tự theo customer, nên không tạo lại issue để tránh cộng điểm hai lần.

**Nghiệm thu:** ISSUE rồi REDEEM đều SETTLED, digest thật, balance on-chain bằng off-chain 70 và sequence khớp; retry không tạo tác động kép.

### P1 — Kiểm thử có thể báo xanh khi triển khai lỗi

Backend test profile dùng H2, `ddl-auto=create-drop`, Flyway tắt, nonce memory và mock chain. CI hiện build Docker nhưng không chạy smoke runtime; không có job Move. SDK demo không assert settlement sau vòng đợi, nên exit 0 với FAILED/PENDING.

**Xử lý:** thêm PostgreSQL+Redis integration tests chạy Flyway trên DB mới và snapshot schema cũ; kiểm tra fail-closed khi Redis mất kết nối và HMAC thật. Demo phải fail nếu timeout, FAILED hoặc thiếu digest; assert idempotency/replay/balance thay vì chỉ log. Thêm Move build/test và Compose health + smoke trong CI, tách live Sui smoke theo môi trường có credentials.

**Nghiệm thu:** cấu hình/package sai hoặc migration lỗi làm pipeline đỏ; cấu hình đúng đạt SETTLED và đối soát.

### P1 — Thông tin đăng nhập bootstrap chưa phù hợp production

Code mặc định tự tạo admin `admin@octapoint.io` / `admin123`; smoke đăng nhập được bằng mặc định này trên DB mới ở profile prod. Compose không truyền DEFAULT_ADMIN_EMAIL/PASSWORD, trong khi JWT_SECRET cũng có fallback cố định.

**Xử lý:** prod bắt buộc secret/admin bootstrap riêng; truyền biến cần thiết vào Compose; bỏ mật khẩu mặc định ở prod, bootstrap một lần và buộc đổi mật khẩu. Đổi JWT secret và thông tin admin của môi trường triển khai. Không đưa giá trị thật vào repo.

**Nghiệm thu:** prod thiếu cấu hình bắt buộc không khởi động; mật khẩu mặc định không đăng nhập được.

### P1 — Phụ thuộc frontend có advisory

`npm audit` sau cài báo 13 mục: 12 moderate, 1 high. High thuộc dependency bắc cầu body-parser; shadcn là dependency trực tiếp nằm trong chuỗi cảnh báo. Báo cáo JSON lưu trong thư mục log. Chưa chứng minh các advisory có thể khai thác qua đường phục vụ Next.js hiện tại; số lượng audit không phải số lỗ hổng độc lập.

**Xử lý:** xem dependency tree và advisory, nâng package gốc trong chuỗi, chuyển CLI chỉ dùng khi phát triển sang devDependencies nếu phù hợp; cập nhật lockfile và chạy lint/build/test lại. Không chạy audit fix tự động trong lượt đánh giá này.

**Nghiệm thu:** xử lý high hoặc có phân tích reachability và quyết định chấp nhận rõ ràng; build/lint giữ xanh.

### P2 — Hoàn thiện vận hành và kiểm thử giao diện

- Frontend mặc định gọi localhost:8080; Core kiểm tra riêng ở 8081 nên HTTP 200 của trang không chứng minh portal kết nối được backend. Cần chọn backend đích và build với NEXT_PUBLIC_API_URL đúng, hoặc dùng reverse proxy cùng origin, rồi kiểm thử UI đăng ký/duyệt/issue/history/settings và phân quyền.
- Compose chưa có healthcheck/readiness cho dịch vụ và depends_on chỉ thể hiện thứ tự start. Thêm kiểm tra sẵn sàng DB/Redis/Signer/Core, timeout và restart policy phù hợp.
- Cần cảnh báo event FAILED/PENDING lâu, hướng dẫn retry/reconciliation và diễn tập backup/restore. REDEEM chờ sau ISSUE lỗi là cơ chế giữ sequence; cần hiển thị rõ nguyên nhân và thời gian chờ.
- README ghi Node 18+ trong khi CI dùng 22 và máy lần chạy dùng 26; chuẩn hóa phiên bản hỗ trợ và toolchain. Sui Dockerfile lấy testnet và Move dependency theo nhánh framework/testnet; cân nhắc pin version/revision để build tái lập.
- Chưa kiểm chứng tải, backup/restore, webhook đích thật, Redis outage, reconciliation/anchor live, hoặc browser E2E trong lượt này. Không suy ra các phần này đã hỏng hay đã đạt.

## Thứ tự thực hiện đề xuất

1. Giữ backup DB cũ, dùng DB sạch cho môi trường demo; xử lý package Sui để có một luồng SETTLED làm mốc.
2. Sửa smoke assertions và thêm PostgreSQL/Flyway integration gate để khóa lỗi tái diễn.
3. Hoàn tất đường nâng cấp DB cũ và đối soát dữ liệu trước khi chuyển môi trường hiện tại.
4. Khóa bootstrap admin/JWT, xử lý advisory, cấu hình URL frontend và chạy browser E2E.
5. Bổ sung readiness, giám sát, backup/restore, tải và CI Move/live integration trước production.

## Trạng thái môi trường sau kiểm tra

- PostgreSQL, Redis, Signer được giữ chạy; Core Compose chính vẫn không lên do DB cũ.
- Đã tạo và giữ DB riêng `octapoint_audit_20261128` để điều tra, có 1 tenant demo và 2 giao dịch thử (ISSUE FAILED, REDEEM PENDING).
- Core kiểm tra cổng 8081 và frontend production cổng 3000 được dừng sau kiểm tra để không tiếp tục worker hoặc để portal trỏ nhầm backend. DB thử và logs giữ lại; dependencies/build artifacts đã được tạo lại.
- Không thay đổi cấu hình `.env` thật, không publish contract, không retry giao dịch sau khi xác định package sai.
