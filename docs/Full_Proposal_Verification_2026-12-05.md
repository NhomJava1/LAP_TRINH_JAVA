# OctaPoint — Ma trận Xác minh Toàn bộ Đề xuất Gốc (2026-12-05)

Tài liệu đối chiếu **100% yêu cầu trong đề xuất gốc** với mã nguồn thực tế (giữ nguyên tech stack: Java 25 / Spring Boot 3.5, PostgreSQL 15 + Flyway, Redis 7, Next.js 16 / React 19 / Zustand, Node/TS Signer, Sui Move, TypeScript SDK, Java 25 SDK, MCP Server) và kết quả kiểm chứng thực tế đã chạy.

---

## 1. Ma trận Truy vết Yêu cầu Chức năng & Phi chức năng

| Hạng mục Đề xuất Gốc | Thành phần / File Hiện thực Chính | Kiểm thử Tự động Bao phủ |
|---|---|---|
| **Turnkey Developer SDKs (TS & Java)** | [OctaPointClient](file:///d:/Y3/java/project/LAP_TRINH_JAVA/sdk-ts/src/client.ts), [OctaPointWebhookListener](file:///d:/Y3/java/project/LAP_TRINH_JAVA/sdk-ts/src/webhookListener.ts), [OfflinePosManager](file:///d:/Y3/java/project/LAP_TRINH_JAVA/sdk-ts/src/offlineQueue.ts), [OctaPointJavaClient](file:///d:/Y3/java/project/LAP_TRINH_JAVA/sdk-java/src/main/java/com/octapoint/sdk/OctaPointJavaClient.java) | `sdk-ts` **26/26 PASS**, `sdk-java` **4/4 PASS** |
| **AI Agent Ready (MCP Integration)** | [mcp-server/src/server.ts](file:///d:/Y3/java/project/LAP_TRINH_JAVA/mcp-server/src/server.ts) (5 read tools + 2 prompts + 6 human-confirmed write tools khi bật cờ) | `mcp-server` **11/11 PASS** |
| **Gasless & Walletless (Google OIDC + Enoki zkLogin & Sponsored Tx)** | [OidcZkLoginService](file:///d:/Y3/java/project/LAP_TRINH_JAVA/backend/src/main/java/com/octapoint/core/oidc/OidcZkLoginService.java), [GoogleEnokiOidcClient](file:///d:/Y3/java/project/LAP_TRINH_JAVA/backend/src/main/java/com/octapoint/core/oidc/GoogleEnokiOidcClient.java), [enoki.ts](file:///d:/Y3/java/project/LAP_TRINH_JAVA/signer/src/enoki.ts), [login/page.tsx](file:///d:/Y3/java/project/LAP_TRINH_JAVA/frontend/app/login/page.tsx) | `OidcZkLoginTest`, `signer/test/enoki-and-mtls.test.ts` |
| **Object-Centric Smart Contracts & Move Policy Rules** | [octapoint.move](file:///d:/Y3/java/project/LAP_TRINH_JAVA/contracts/octapoint_move/sources/octapoint.move) (`CreditAccount`, `TenantCap`, `TenantPolicy`, `settle_*_with_policy`) | `octapoint_tests.move` **12/12 PASS** |
| **Anti-Fraud, Anti-Spam & Pre-commit Fraud Hold** | `HmacFilter`, `RateLimitFilter`, [FraudReviewService](file:///d:/Y3/java/project/LAP_TRINH_JAVA/backend/src/main/java/com/octapoint/core/anomaly/FraudReviewService.java), [admin/anomalies/page.tsx](file:///d:/Y3/java/project/LAP_TRINH_JAVA/frontend/app/admin/anomalies/page.tsx) | `FraudHoldReviewTest`, `fraudReview.test.mjs`, `HmacCodecTest` |
| **Offline-First POS & Batch PTB Write-Back** | [OfflineSyncService](file:///d:/Y3/java/project/LAP_TRINH_JAVA/backend/src/main/java/com/octapoint/core/offline/OfflineSyncService.java), [OfflinePosManager](file:///d:/Y3/java/project/LAP_TRINH_JAVA/sdk-ts/src/offlineQueue.ts), [merchant/offline/page.tsx](file:///d:/Y3/java/project/LAP_TRINH_JAVA/frontend/app/merchant/offline/page.tsx), PTB [sui.ts](file:///d:/Y3/java/project/LAP_TRINH_JAVA/signer/src/sui.ts) | `OfflineSyncConflictTest`, `OutboxLeaseAndBatchTest`, `offlineContracts.test.mjs`, `signer` batch tests |
| **Dynamic Modules & Tenant Governance / RBAC** | [GovernanceService](file:///d:/Y3/java/project/LAP_TRINH_JAVA/backend/src/main/java/com/octapoint/core/governance/GovernanceService.java), [admin/modules/page.tsx](file:///d:/Y3/java/project/LAP_TRINH_JAVA/frontend/app/admin/modules/page.tsx), [merchant/rule-config/page.tsx](file:///d:/Y3/java/project/LAP_TRINH_JAVA/frontend/app/merchant/rule-config/page.tsx) | `GovernanceModuleAndRbacTest`, `governanceContracts.test.mjs` |
| **Encrypted Audit Evidence (AES-256-GCM / Seal + Walrus)** | [AuditEvidenceService](file:///d:/Y3/java/project/LAP_TRINH_JAVA/backend/src/main/java/com/octapoint/core/evidence/AuditEvidenceService.java), [DefaultSealEncryptionProvider](file:///d:/Y3/java/project/LAP_TRINH_JAVA/backend/src/main/java/com/octapoint/core/evidence/DefaultSealEncryptionProvider.java), [merchant/audit/page.tsx](file:///d:/Y3/java/project/LAP_TRINH_JAVA/frontend/app/merchant/audit/page.tsx) | `AuditEvidenceTest`, `evidenceContracts.test.mjs` |
| **Infra Monitoring, Stripe Admin Billing & Analytics** | [MonitoringService](file:///d:/Y3/java/project/LAP_TRINH_JAVA/backend/src/main/java/com/octapoint/core/monitoring/MonitoringService.java), [AdminBillingService](file:///d:/Y3/java/project/LAP_TRINH_JAVA/backend/src/main/java/com/octapoint/core/billing/AdminBillingService.java), [admin/monitoring/page.tsx](file:///d:/Y3/java/project/LAP_TRINH_JAVA/frontend/app/admin/monitoring/page.tsx), [admin/billing/page.tsx](file:///d:/Y3/java/project/LAP_TRINH_JAVA/frontend/app/admin/billing/page.tsx) | `AdminMonitoringAndBillingTest`, `StripeBillingWorkflowTest`, `monitoringContracts.test.mjs` |
| **High Perf / Cache / mTLS / Scoped Reconciliation** | [BalanceCacheService](file:///d:/Y3/java/project/LAP_TRINH_JAVA/backend/src/main/java/com/octapoint/core/ledger/BalanceCacheService.java), [ReconciliationService](file:///d:/Y3/java/project/LAP_TRINH_JAVA/backend/src/main/java/com/octapoint/core/reconcile/ReconciliationService.java), `ChainClientConfig` mTLS, [server.ts](file:///d:/Y3/java/project/LAP_TRINH_JAVA/signer/src/server.ts) mTLS | `BalanceCacheTest`, `ScopedReconciliationTest`, `PostgresMigrationIntegrationTest` (`V1`–`V13`) |

---

## 2. Kết quả Xác minh Cục bộ đã Chạy Trực tiếp (2026-12-05)

1. **`backend/` (`mvn --batch-mode verify` với container `postgres:15-alpine` + `redis:7-alpine` thật)**:
   - **70 tests run, 0 failures, 0 errors, 0 skipped**.
   - Bao gồm: `PostgresMigrationIntegrationTest` (`7/7` — verify Flyway `V1`–`V13` trên PostgreSQL 15.19), Redis replay nonce/rate-limit/cache integration tests, `MvpFlowAndConcurrencyTest` (`NFR-03` 20 luồng đồng thời), `OpenApiSyncTest`, `ArchitectureTest` (`3/3`), `OutboxLeaseAndBatchTest`, `ScopedReconciliationTest`, `FraudHoldReviewTest`, `GovernanceModuleAndRbacTest`, `TransactionPaginationExportTest`, `BalanceCacheTest`, `OidcZkLoginTest`, `AuditEvidenceTest`, `AdminMonitoringAndBillingTest`, `OfflineSyncConflictTest`.
2. **`contracts/octapoint_move/` (`docker run ... lap_trinh_java-sui-cli:latest move test`)**: **12/12 PASS**.
3. **`signer/` (`npm test && npm run build`)**: **14/14 PASS** + `tsc` exit 0.
4. **`sdk-ts/` (`npm test && npm run build`)**: **26/26 PASS** + `tsc` exit 0.
5. **`sdk-java/` (`mvn --batch-mode test`)**: **4/4 PASS**.
6. **`mcp-server/` (`npm test && npm run build`)**: **11/11 PASS** + `tsc -p tsconfig.build.json` exit 0.
7. **`frontend/` (`npm run lint && npm test && npm run build`)**: ESLint **0 errors / 0 warnings**, `node --test test/*.test.mjs` **53/53 PASS**, `next build` biên dịch thành công **28/28 routes**.
8. **`docker compose --env-file .env.example config --quiet`**: **PASS (exit 0)**.

---

## 3. Ranh giới Nghiệm thu Bên thứ ba (External Third-Party Credentials Required)

Các kiểm thử tự động ở mục 2 xác minh toàn bộ logic nghiệp vụ, schema PostgreSQL V1–V13, tích hợp Redis, Move smart contract, chữ ký HMAC, mTLS/AES-GCM, PTB builders và giao diện Next.js trong môi trường cục bộ với fake/mock HTTP ports cho dịch vụ bên ngoài. Khi triển khai môi trường Staging/Testnet thực tế cần cấu hình bổ sung thông tin nhạy cảm ngoài source control (`.env`):
- **Google OAuth**: `APP_OIDC_GOOGLE_CLIENT_ID`, `APP_OIDC_GOOGLE_CLIENT_SECRET`, `APP_OIDC_GOOGLE_REDIRECT_URI`.
- **Mysten Enoki**: `ENOKI_API_KEY` (Signer) và `APP_OIDC_ENOKI_API_KEY` (Core).
- **Sui Testnet**: Deploy gói `contracts/octapoint_move` mới lên Sui Testnet để điền `SUI_PACKAGE_ID`, `SUI_ADMIN_CAP_ID`, và khóa ký ví Signer có SUI gas (`SUI_PRIVATE_KEY`).
- **Walrus / Seal Testnet**: `APP_WALRUS_POC_ENABLED=true`, `WALRUS_PUBLISHER_URL`, `WALRUS_AGGREGATOR_URL`, `APP_SEAL_MASTER_KEY`.
- **Stripe**: `STRIPE_SECRET_KEY`, `STRIPE_WEBHOOK_SECRET`, `STRIPE_PRICE_PRO`, `STRIPE_PRICE_ENTERPRISE`.
