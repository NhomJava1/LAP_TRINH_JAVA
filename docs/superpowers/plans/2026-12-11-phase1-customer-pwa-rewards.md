# Phase 1 Customer PWA, Dynamic QR, Rewards & Plan-Gated Sui Settlement Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use `multi-agent-orchestrator` (`SKILL.md`) to execute Task 0 sequentially on the base branch, then run Wave 1 (`task-1`, `task-2`, `task-3`) in parallel across isolated worktrees, merge sequentially, run Wave 2 (`task-4`, `task-5`) in parallel, merge sequentially, and complete Task 6 verification. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Deliver the end-to-end B2B2C loyalty loop for OctaPoint: Customer PWA (`/c/[tenantSlug]`), 60s anti-screenshot Dynamic Member QR (`OPQR1`) wired into both Merchant Portal and HMAC POS APIs, atomic Reward/Voucher Catalog (`/merchant/rewards` + `/api/merchant/v1/vouchers/redeem`), Vietnamese phone normalization + legacy alias aggregation, and plan-gated off-chain/on-chain settlement (`ONCHAIN_SETTLEMENT`).

**Architecture:** Task 0 establishes the shared Flyway `V16` schema, JPA entities/repositories, security/phone utilities, frontend `qrcode` package, and `ONCHAIN_SETTLEMENT` governance contract on the base branch before fanning out. Wave 1 implements 3 strictly disjoint backend modules (Ledger/Plan-Gating, Customer Auth/QR, Rewards/Public/Wallet) in parallel worktrees; Wave 2 implements the standalone Customer PWA and Merchant Rewards + Member QR verification UIs in parallel against the merged backend.

**Tech Stack:** Java 25, Spring Boot, PostgreSQL 15 / H2 (`MODE=PostgreSQL`), Flyway `V16`, Redis 7, Next.js 16 App Router, TypeScript, Tailwind v4, `qrcode` (client SVG QR), Playwright.

**Spec:** [2026-12-11-phase1-customer-pwa-rewards-design.md](../specs/2026-12-11-phase1-customer-pwa-rewards-design.md)

## Global Constraints

- Additive Flyway migration `V16__customer_pwa_and_rewards.sql` only; never modify `V1`–`V15`.
- Strict JWT isolation: `CustomerJwtService` (`aud = octapoint-customer`, `role = CUSTOMER`) is rejected on `/api/portal/**` and `/api/admin/**`; `JwtService` (`aud = octapoint-portal`) is rejected on `/api/customer/**`.
- Customer PWA and Merchant counter UI must never expose Web3/wallet/gas/Sui jargon (`STARTER` defaults off-chain `OFFCHAIN_ONLY`; `GROWTH`/`ENTERPRISE` settle on Sui; once settled on-chain, disabling `ONCHAIN_SETTLEMENT` returns `409 ONCHAIN_ACCOUNTS_EXIST`).
- Preserve `app.settlement.plan-gating-enabled: false` in `backend/src/test/resources/application.yaml` so existing regression tests run untouched, while `backend/src/main/resources/application.yaml` defaults to `true` and dedicated `PlanGatedSettlementTest` verifies `plan-gating-enabled=true`.
- Keep all UI routes free of horizontal overflow (`scrollWidth <= clientWidth`) across `375x812`, `768x1024`, `1024x768`, `1440x900`.
- Render all QR codes client-side via local `qrcode` SVG generation — never external QR image URLs.

## Review Focus

- **Legacy `09...` phone + new `+84...` phone dual balances:** A customer issued points under `0901234567` prior to V16 logs into `/c/{slug}` with `0901234567` (normalized `+84901234567`); `CustomerWalletService` and `RewardService` must aggregate legacy `09...`/`84...` aliases when reading/redeeming and debit deterministically across alias rows without violating `ledger_entries` immutability triggers.
- **Upgrade `STARTER -> GROWTH` reconciliation & first-tx `REDEEM`:** A `STARTER` tenant earns 500 off-chain points (`onchain_seq = -1`), upgrades to `GROWTH`, and first on-chain action is `REDEEM 300`; `CustomerChainAccountService.ensureAccount` must seed `createAccount(initialBalance=500, nextSeq=0)` and `ReconciliationService` must include `onchain_baseline_points` so `deltaPoints == 0` (`MATCHED`).
- **Concurrent voucher stock & single-use redemption:** Two parallel `POST /api/customer/rewards/{id}/redeem` requests for the last 1 stock item must allow exactly 1 success and 1 `409 REWARD_OUT_OF_STOCK` (via `FOR UPDATE` reward lock), and two parallel `POST /api/portal/vouchers/redeem` calls for the same `OP-...` code must allow only 1 redemption.
- **OTP brute-force & cooldown:** Requesting OTP twice within 30s returns `429 OTP_COOLDOWN`; 5 wrong codes lock the challenge (`429 OTP_MAX_ATTEMPTS`); `devOtp` is never returned when `app.customer.otp.expose-in-response=false`.
- **Cross-tenant & cross-role QR/Voucher isolation:** Merchant B scanning Merchant A's `OPQR1` token or `OP-...` voucher code must fail (`403`/`404`) without leaking customer info or consuming Merchant A's nonce.

---

### Task 0: Shared Foundation, Schema `V16`, Entities & Frontend `qrcode` Setup (Sequential on Base Branch)

**Files:**
- Create: `backend/src/main/resources/db/migration/V16__customer_pwa_and_rewards.sql`
- Create: `backend/src/main/java/com/octapoint/core/shared/PhoneNormalizer.java`
- Create: `backend/src/main/java/com/octapoint/core/security/CustomerPrincipal.java`
- Create: `backend/src/main/java/com/octapoint/core/customerportal/CustomerAccount.java`, `CustomerAccountRepository.java`, `CustomerOtpChallenge.java`, `CustomerOtpChallengeRepository.java`
- Create: `backend/src/main/java/com/octapoint/core/reward/Reward.java`, `RewardRepository.java`, `CustomerVoucher.java`, `CustomerVoucherRepository.java`
- Modify: `backend/src/main/java/com/octapoint/core/tenant/Tenant.java`, `TenantRepository.java`, `Customer.java`, `LedgerEntry.java`, `GovernanceService.java`
- Modify: `backend/src/main/resources/application.yaml`, `backend/src/test/resources/application.yaml`
- Modify: `frontend/package.json`, `frontend/package-lock.json`, `frontend/app/globals.css` (only `@media print` `.qr-print-sheet` utility)
- Create: `frontend/components/QrCodeSvg.tsx` (client-side SVG QR generator using `qrcode`, shared by both Customer PWA and Merchant Counter QR print modal)
- Create: `backend/src/test/java/com/octapoint/core/shared/PhoneNormalizerTest.java`

**Interfaces Produced (for Wave 1 & Wave 2):**
- `PhoneNormalizer.normalizeVnPhoneOrNull(String raw) -> String` (e.g. `"0901234567"`, `"84901234567"`, `"+84901234567"` -> `"+84901234567"`, returns `null` if not a VN mobile number), `PhoneNormalizer.normalizeCustomerId(String raw) -> String` (returns `+84...` if VN phone, else `raw.trim()`), `PhoneNormalizer.phoneAliases(String canonicalPlus84) -> List<String>` (returns `["+84...", "0...", "84..."]`).
- `CustomerPrincipal(String accountId, String tenantId, String customerId, String phone, String role)` with `REQUEST_ATTR = "octapoint.customerPrincipal"`.
- `RewardRepository.findByIdAndTenantIdForUpdate(String id, String tenantId)` (`@Lock(PESSIMISTIC_WRITE)`), `CustomerVoucherRepository.findByCodeAndTenantIdForUpdate(String code, String tenantId)` (`@Lock(PESSIMISTIC_WRITE)`).
- `GovernanceService.isOnchainSettlementEnabled(Tenant tenant) -> boolean`.

- [ ] **Step 1: Write `PhoneNormalizerTest.java` verifying VN phone normalization (`090...`, `8490...`, `+8490...` -> `+8490...`), non-phone IDs (`CUST-001` untouched), and alias expansion.**
- [ ] **Step 2: Write `V16__customer_pwa_and_rewards.sql` adding `tenants.slug`/`brand_color`/`logo_url` (with deterministic non-null slug backfill), `customer.onchain_seq`/`onchain_baseline_points`, `ledger_entry.settlement_status`, and tables `customer_accounts`, `customer_otp_challenges`, `rewards`, `customer_vouchers`.**
- [ ] **Step 3: Implement `PhoneNormalizer`, `CustomerPrincipal`, JPA entities/repositories for `customerportal` and `reward`, update `Tenant`/`Customer`/`LedgerEntry`, add `ONCHAIN_SETTLEMENT` + `isOnchainSettlementEnabled` to `GovernanceService`, and configure `app.settlement.plan-gating-enabled` & `app.customer.*` in YAML files.**
- [ ] **Step 4: Install `qrcode` and `@types/qrcode` in `frontend/`, create shared `frontend/components/QrCodeSvg.tsx`, and add `@media print` `.qr-print-sheet` rules in `frontend/app/globals.css`.**
- [ ] **Step 5: Run `mvn.cmd --batch-mode test -Dtest=PhoneNormalizerTest` in `backend/` and `npm.cmd test` in `frontend/`; commit Task 0 baseline cleanly.**

---

### Task 1 (Wave 1 — Worker: `codex`): Phone Normalization, Alias Aggregation & Plan-Gated Settlement

**Files:**
- Modify: `backend/src/main/java/com/octapoint/core/ledger/LedgerService.java`
- Modify: `backend/src/main/java/com/octapoint/core/ledger/CreditLotService.java`
- Modify: `backend/src/main/java/com/octapoint/core/ledger/CreditLotRepository.java`
- Modify: `backend/src/main/java/com/octapoint/core/ledger/LedgerEntryRepository.java`
- Modify: `backend/src/main/java/com/octapoint/core/ledger/CustomerChainAccountService.java`
- Modify: `backend/src/main/java/com/octapoint/core/outbox/OutboxEventRepository.java`
- Modify: `backend/src/main/java/com/octapoint/core/reconcile/ReconciliationService.java`
- Modify: `backend/src/main/java/com/octapoint/core/tenant/TenantService.java`
- Modify: `backend/src/main/java/com/octapoint/core/governance/GovernanceService.java`
- Modify: `backend/src/main/java/com/octapoint/core/offline/OfflineSyncService.java`
- Test: `backend/src/test/java/com/octapoint/core/ledger/PlanGatedSettlementTest.java`
- Test: `backend/src/test/java/com/octapoint/core/ledger/PhoneNormalizationLedgerTest.java`

**Interfaces Consumed:** `PhoneNormalizer`, `GovernanceService.isOnchainSettlementEnabled`, `Customer.onchainSeq`/`onchainBaselinePoints`, `LedgerEntry.settlementStatus`.
**Interfaces Produced:**
- `LedgerService.issue` / `redeem` / `redeemBypassHold` / `getBalance` / `getHistory` normalize phone-shaped `customerId` via `PhoneNormalizer.normalizeCustomerId` and return `settlementStatus: "PENDING" | "OFFCHAIN_ONLY"` (`eventId: null` when off-chain).
- `LedgerService.getAggregatedBalance(String tenantId, String canonicalCustomerId)` & `redeemWithAliases(...)` (debits across legacy `0...`/`84...` alias `Customer` rows if needed, then canonical `+84...` row).
- `TenantService.updateSubscriptionPlan` & `GovernanceService.disableModule` throw `409 ONCHAIN_ACCOUNTS_EXIST` if tenant already has settled on-chain events or `suiAccountId != null`.

- [ ] **Step 1: Write failing tests in `PlanGatedSettlementTest.java` (`@SpringBootTest(properties = "app.settlement.plan-gating-enabled=true")`) covering: (a) `STARTER` issue/redeem skips `OutboxEvent` and returns `OFFCHAIN_ONLY`, (b) `STARTER -> GROWTH` upgrade + `REDEEM` creates `CreditAccount(initialBalance, seq=0)` and `ReconciliationService` reports `MATCHED`, (c) post-settlement downgrade/disable returns `409 ONCHAIN_ACCOUNTS_EXIST`.**
- [ ] **Step 2: Write failing tests in `PhoneNormalizationLedgerTest.java` verifying `issue` with `0901234567` normalizes to `+84901234567` and legacy `0901234567` rows aggregate cleanly.**
- [ ] **Step 3: Implement phone normalization & alias aggregation in `LedgerService` and `OfflineSyncService`; implement `onchainSeq` + `isOnchainSettlementEnabled` gating in `LedgerService`, `CreditLotService`, `CustomerChainAccountService`, `ReconciliationService`, `TenantService`, and `GovernanceService`.**
- [ ] **Step 4: Run `mvn.cmd --batch-mode test -Dtest=PlanGatedSettlementTest,PhoneNormalizationLedgerTest,ScopedReconciliationTest,OutboxLeaseAndBatchTest`. Expected: PASS.**

---

### Task 2 (Wave 1 — Worker: `claude`): Customer Auth (OTP & JWT Isolation) + Dynamic Member QR (`OPQR1`)

**Files:**
- Create: `backend/src/main/java/com/octapoint/core/customerportal/CustomerJwtService.java`
- Create: `backend/src/main/java/com/octapoint/core/customerportal/OtpDeliveryProvider.java`, `DevOtpDeliveryProvider.java`
- Create: `backend/src/main/java/com/octapoint/core/customerportal/QrNonceStore.java`, `RedisQrNonceStore.java`, `InMemoryQrNonceStore.java`
- Create: `backend/src/main/java/com/octapoint/core/customerportal/CustomerAuthService.java`, `CustomerAuthController.java`
- Create: `backend/src/main/java/com/octapoint/core/customerportal/DynamicMemberQrService.java`, `DynamicMemberQrController.java`
- Modify: `backend/src/main/java/com/octapoint/core/security/JwtAuthFilter.java`
- Modify: `backend/src/main/java/com/octapoint/core/security/JwtService.java` (reject `CUSTOMER` role explicitly if needed alongside `aud`)
- Test: `backend/src/test/java/com/octapoint/core/customerportal/CustomerAuthAndQrTest.java`

**Interfaces Consumed:** `CustomerAccount`, `CustomerOtpChallenge`, `CustomerPrincipal`, `PhoneNormalizer`, `TenantRepository.findBySlug`, `CustomerEnsureService`, `TokenRevocationStore`, `RateLimitFilter`.
**Interfaces Produced:**
- `POST /api/public/c/{slug}/auth/request-otp` -> `{ challengeId, expiresInSeconds, devOtp? }`
- `POST /api/public/c/{slug}/auth/verify-otp` -> `{ token, customer }`
- `POST /api/customer/auth/logout` -> `200` (revokes `jti`)
- `POST /api/customer/qr-token` -> `{ qrToken, expiresAt, ttlSeconds: 60 }`
- `POST /api/portal/customer-qr/verify` (Portal JWT `MERCHANT`/`STAFF`) & `POST /api/merchant/v1/customer-qr/verify` (HMAC API Key scope `READ`) -> `{ valid, customerId, phone, displayName, balance, tier }`

- [ ] **Step 1: Write failing tests in `CustomerAuthAndQrTest.java` covering OTP cooldown (`429`), 5-attempt lockout (`429`), `devOtp` flag gating, cross-audience JWT rejection (`CUSTOMER` token rejected on `/api/portal/dashboard` & `/api/admin/tenants`; `MERCHANT` token rejected on `/api/customer/qr-token`), logout revocation, and `OPQR1` single-use consumption + cross-tenant rejection (`403`).**
- [ ] **Step 2: Implement `CustomerJwtService`, `OtpDeliveryProvider` + `DevOtpDeliveryProvider`, `QrNonceStore` (Redis + InMemory), `CustomerAuthService`/`Controller`, `DynamicMemberQrService`/`Controller`, and update `JwtAuthFilter` `/api/customer/**` branch.**
- [ ] **Step 3: Run `mvn.cmd --batch-mode test -Dtest=CustomerAuthAndQrTest,SecurityHardeningTest,JwtServiceTest`. Expected: PASS.**

---

### Task 3 (Wave 1 — Worker: `antigravity`): Reward Catalog, Atomic Voucher Redemption, Public Storefront & Merchant HMAC POS Voucher Redeem

**Files:**
- Create: `backend/src/main/java/com/octapoint/core/reward/RewardService.java`
- Create: `backend/src/main/java/com/octapoint/core/reward/PortalRewardController.java`
- Create: `backend/src/main/java/com/octapoint/core/reward/MerchantVoucherController.java`
- Create: `backend/src/main/java/com/octapoint/core/customerportal/CustomerWalletService.java`
- Create: `backend/src/main/java/com/octapoint/core/customerportal/PublicCustomerController.java`
- Create: `backend/src/main/java/com/octapoint/core/customerportal/CustomerPortalController.java`
- Modify: `backend/src/main/resources/openapi.yaml`
- Test: `backend/src/test/java/com/octapoint/core/reward/RewardVoucherWorkflowTest.java`

**Interfaces Consumed:** `Reward`, `CustomerVoucher`, `CustomerPrincipal`, `PortalPrincipal`, `MerchantAuthContext`, `LedgerService.redeemBypassHold` / `getAggregatedBalance`, `TenantRepository`, `AuditService`.
**Interfaces Produced:**
- `GET /api/public/c/{slug}` (public branding + active rewards preview; `404` if unknown or not `APPROVED`)
- `GET /api/customer/wallet`, `GET /api/customer/transactions`, `GET /api/customer/rewards`, `POST /api/customer/rewards/{rewardId}/redeem` (requires `Idempotency-Key`), `GET /api/customer/vouchers`
- `GET/POST /api/portal/rewards`, `PUT /api/portal/rewards/{id}`, `POST /api/portal/vouchers/redeem`, `PUT /api/portal/branding`
- `POST /api/merchant/v1/vouchers/redeem` (HMAC scope `REDEEM`)

- [ ] **Step 1: Write failing tests in `RewardVoucherWorkflowTest.java` covering public storefront (`404` unapproved), reward CRUD, concurrent redemption for `stockRemaining=1` (exactly 1 success + 1 `409 REWARD_OUT_OF_STOCK`), insufficient points rollback (`stockRemaining` unchanged), voucher single-use redeem via both `/api/portal/vouchers/redeem` and HMAC `/api/merchant/v1/vouchers/redeem`, expired voucher rejection, cross-tenant voucher rejection, and branding slug validation.**
- [ ] **Step 2: Implement `RewardService`, `CustomerWalletService`, `PortalRewardController`, `MerchantVoucherController`, `PublicCustomerController`, `CustomerPortalController`, and update `openapi.yaml`.**
- [ ] **Step 3: Run `mvn.cmd --batch-mode test -Dtest=RewardVoucherWorkflowTest`. Expected: PASS.**

---

### Task 4 (Wave 2 — Worker: `antigravity`, `dependsOn: ["task-1", "task-2", "task-3"]`): Customer PWA (`/c/[tenantSlug]`) & Local SVG QR

**Files:**
- Create: `frontend/features/customer/contracts.mjs` (pure helpers: countdown formatter, tier progress calculation, phone input formatter, voucher status labels/badges)
- Create: `frontend/lib/customerApi.ts` (isolated customer token storage & fetch wrapper — separate from merchant/admin `useAuthStore`)
- Create: `frontend/app/c/[tenantSlug]/page.tsx`
- Create: `frontend/app/c/[tenantSlug]/layout.tsx`
- Create: `frontend/app/c/[tenantSlug]/manifest.webmanifest/route.ts`
- Test: `frontend/test/customerContracts.test.mjs`

**Interfaces Consumed:** `components/QrCodeSvg.tsx` (from Task 0), Public `/api/public/c/{slug}`, OTP auth endpoints, `/api/customer/*` endpoints (`wallet`, `qr-token`, `rewards`, `vouchers`, `transactions`, `logout`).
**Interfaces Produced:** Complete mobile-first Customer PWA at `/c/[tenantSlug]` with PWA manifest, OTP login (+ conditional `devOtp` badge), loyalty card & tier bar, 60s auto-refreshing Dynamic Member QR, Reward Catalog redemption, My Vouchers single-use modal/QR, and transaction history.

- [ ] **Step 1: Write `frontend/test/customerContracts.test.mjs` covering tier progress %, phone formatting, voucher status mapping, and QR countdown formatting; run `node --test test/customerContracts.test.mjs` to confirm fail.**
- [ ] **Step 2: Implement `features/customer/contracts.mjs`, `lib/customerApi.ts`, `/c/[tenantSlug]/manifest.webmanifest/route.ts`, and `/c/[tenantSlug]/layout.tsx` + `page.tsx` (reusing `QrCodeSvg`).**
- [ ] **Step 3: Run `npm.cmd test`, `npx.cmd tsc --noEmit -p tsconfig.json`, and `npm.cmd run lint` in `frontend/`. Expected: PASS.**

---

### Task 5 (Wave 2 — Worker: `claude`, `dependsOn: ["task-1", "task-2", "task-3"]`): Merchant Rewards & Counter QR UI (`/merchant/rewards`) + `/merchant/transactions` `OPQR1` Verify

**Files:**
- Create: `frontend/features/rewards/contracts.mjs` (pure helpers: slug validation, voucher code normalization, reward payload builder)
- Create: `frontend/app/merchant/rewards/page.tsx`
- Modify: `frontend/app/merchant/layout.tsx` (add `"Kho quà & QR Quầy"` link under `'store'` group)
- Modify: `frontend/app/merchant/transactions/page.tsx` (add `"Xác minh QR Thành viên (OPQR1)"` panel calling `POST /api/portal/customer-qr/verify`, auto-filling `customerId` and showing customer balance & tier)
- Test: `frontend/test/rewardsContracts.test.mjs`

**Interfaces Consumed:** `components/QrCodeSvg.tsx` (from Task 0), `/api/portal/rewards`, `/api/portal/vouchers/redeem`, `/api/portal/branding`, `/api/portal/customer-qr/verify`.

- [ ] **Step 1: Write `frontend/test/rewardsContracts.test.mjs` covering slug validation, reward form validation, and `OP-...` voucher code normalization; run to confirm fail.**
- [ ] **Step 2: Implement `features/rewards/contracts.mjs`, `/merchant/rewards/page.tsx` (reward CRUD, store slug/branding editor, quick voucher redemption bar, printable "In QR Quầy" modal), update `merchant/layout.tsx` nav, and add `OPQR1` verification panel to `merchant/transactions/page.tsx`.**
- [ ] **Step 3: Run `npm.cmd test`, `npx.cmd tsc --noEmit -p tsconfig.json`, and `npm.cmd run lint` in `frontend/`. Expected: PASS.**

---

### Task 6: Full-Repo Regression, Multi-Viewport Responsive Check & Live E2E Verification (Final Gate)

**Files:**
- Modify: `frontend/e2e/verify_responsive_layout.py` (add `/c/<slug>` and `/merchant/rewards` to responsive checks)

- [ ] **Step 1: Run `mvn.cmd --batch-mode verify` in `backend/`. Expected: 0 failures/errors across all unit + integration + Phase 1 tests.**
- [ ] **Step 2: Run `npm.cmd test`, `npx.cmd tsc --noEmit`, `npm.cmd run lint`, and `npm.cmd run build` in `frontend/`. Expected: exit 0.**
- [ ] **Step 3: Run live E2E Playwright flow (start updated backend/frontend, test `STARTER` off-chain vs `GROWTH` on-chain, Customer PWA OTP login -> Dynamic QR -> `OPQR1` verify in `/merchant/transactions` -> Issue points -> Redeem voucher -> Merchant confirm voucher `REDEEMED`, plus `verify_responsive_layout.py` across all 4 viewports).**
