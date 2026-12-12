# Phase 1 Design: Customer PWA, Dynamic Member QR, Reward/Voucher Catalog & Plan-Gated Sui Settlement

**Date:** 2026-12-11  
**Project:** OctaPoint (`d:\Y3\java\project\LAP_TRINH_JAVA`)  
**Status:** Approved (2026-12-11)  
**Target Execution Method:** `/multi-agent-orchestrator` (after `writing-plans`)

---

## 1. Intent & Why

OctaPoint currently provides strong Admin, Merchant, SDK, MCP, and Sui settlement infrastructure, but lacks the **end-customer loop** required to sell as a real B2B SaaS to Vietnamese retail, F&B, and e-commerce SMEs. Shoppers at the counter cannot check their points, display a member QR, or redeem points for brand-specific vouchers without downloading an app; meanwhile, `STARTER` merchants should not incur Sui gas costs before upgrading.

Phase 1 closes the end-to-end B2B2C loop with zero app-store friction:
1. Shoppers scan a counter QR to open a mobile-first **Customer PWA (`/c/[tenantSlug]`)** in their browser.
2. Shoppers sign in with phone OTP, display a **60-second Dynamic Member QR** (anti-screenshot), view balance & Silver/Gold tier progress, and exchange points for **single-use brand Vouchers**.
3. Merchants manage their **Reward/Voucher Catalog** and print counter QR posters in **`/merchant/rewards`**, and redeem customer voucher codes at the counter.
4. **Invisible Web2.5** hides wallets/gas completely: `STARTER` runs fast off-chain PostgreSQL ledger only, while `GROWTH` / `ENTERPRISE` (or Admin-enabled `ONCHAIN_SETTLEMENT`) automatically settles on Sui with immutable audit evidence.

---

## 2. Goals, Non-Goals & Anti-Goals

### Goals
- **G1 — Tenant Public Identity & Slug:** Every tenant gets a URL-safe unique `slug` plus optional `brandColor` and `logoUrl` for branded customer pages.
- **G2 — Frictionless Customer PWA (`/c/[tenantSlug]`):** Mobile-first responsive experience (375px+) with PWA `manifest.webmanifest`, phone OTP login, balance & Silver/Gold progress bar, 60-second Dynamic Member QR with countdown, Reward Catalog redemption, "My Vouchers" wallet with single-use QR/code, and transaction history.
- **G3 — Anti-Screenshot Dynamic Member QR:** Signed HMAC-SHA256 token (60s TTL, backed by Redis nonce) verifiable by Merchant APIs to resolve `(tenantId, customerId)` safely without exposing raw spoofable IDs.
- **G4 — Atomic Reward & Voucher Catalog:** Merchants CRUD rewards (title, description, pointsCost, stockLimit, validDays, active flag). Customer redemption atomically checks stock + deducts points via `LedgerService.redeemBypassHold(...)` (preserving FEFO credit lots, idempotency, and Sui settlement parity) + issues a single-use `CustomerVoucher` (`ISSUED` -> `REDEEMED` / `EXPIRED`).
- **G5 — Plan-Gated Invisible Web2.5 (`ONCHAIN_SETTLEMENT`):** Add `ONCHAIN_SETTLEMENT` to `GovernanceService`. `STARTER` tenants default to off-chain PostgreSQL (`OFFCHAIN_ONLY`, zero Sui gas); `GROWTH` / `ENTERPRISE` tenants default to on-chain Sui settlement (`PENDING` outbox -> Signer -> Sui). Admins can still explicitly override per tenant in `/admin/modules`.

### Non-Goals (Deferred to Phase 2 / Phase 3)
- Dedicated Web-POS camera scanner page (`/merchant/pos`) and `CASHIER` RBAC role (Phase 2).
- Vietnamese domestic billing gateways (PayOS / VietQR / SePay) (Phase 2).
- Native Zalo Mini App packaging and Zalo ZNS push notifications (Phase 3).
- Multi-branch / franchise attribution and POS connectors (KiotViet / Sapo / Haravan) (Phase 3).
- Cross-merchant coalition point transfers or visible Web3 NFTs.

### Anti-Goals (Must Never Happen)
- **No Web3 leakage to shoppers/cashiers:** Customer PWA must never mention wallet addresses, SUI gas, private keys, or blockchain jargon.
- **No cross-scope JWT bleed:** A `CUSTOMER` JWT must NEVER authenticate against `/api/portal/*` or `/api/admin/*`, and a `MERCHANT`/`STAFF`/`ADMIN` JWT must NEVER authenticate as a customer on `/api/customer/*`.
- **No double-bookkeeping or race conditions:** Voucher point deduction must never bypass `LedgerService`, and concurrent redemptions must never oversell `stockRemaining` or double-redeem a single-use voucher.
- **No regressions to existing CI suites:** Existing backend (`mvn verify`), frontend (`tsc`, `eslint`, `npm test`, `next build`), SDKs, MCP, and Signer tests must stay 100% green.

---

## 3. Constraints

- **Backend:** Java 25, Spring Boot, PostgreSQL 15, Redis 7, additive Flyway migration `V16__customer_pwa_and_rewards.sql` (never alter V1–V15).
- **Frontend:** Next.js 16 App Router, TypeScript, Tailwind v4 (`@layer` rules in `globals.css`), zero horizontal overflow at `375x812`, `768x1024`, `1024x768`, `1440x900`.
- **Security:** All new routes must pass `RequestPathSanitizer`, strict tenant scoping, rate limiting, and Jackson JSON error serialization.
- **OTP in Dev/Test:** No paid SMS gateway is configured yet. Define an `OtpDeliveryProvider` interface with a default `DevOtpDeliveryProvider` (logs OTP; exposes `devOtp` in API response ONLY when `app.customer.otp.expose-in-response=true`, defaulting to `false` in production and `true` in local/test dev profiles).

---

## 4. Approaches Considered

| Approach | Summary | Trade-offs | Decision |
| :--- | :--- | :--- | :---: |
| **A. Monorepo Integration (Core + Next.js App Router)** | Add `customerportal` and `reward` packages inside `backend/`, Flyway `V16`, `ONCHAIN_SETTLEMENT` inside `GovernanceService`, and routes `/c/[tenantSlug]` + `/merchant/rewards` inside `frontend/`. Reuse `LedgerService`, Redis, and CI directly. | Fast, zero duplicate infra/CI, guaranteed ledger consistency, clean route-level layout isolation in App Router. Only trade-off is sharing one Next.js repo across Merchant/Admin/Customer. | **Selected** |
| **B. Separate `customer-pwa/` App & BFF** | Spin up a standalone Next.js repository/service and separate BFF on a dedicated port/domain. | Strict deployment isolation at huge scale, but doubles Docker/CI/build/contract maintenance overhead prematurely for MVP. | Rejected |

---

## 5. Architecture & Detailed Design

### 5.1 Database Schema (`V16__customer_pwa_and_rewards.sql`)

1. **Extend `tenants`:**
   - `slug VARCHAR(80) UNIQUE` (auto-backfill existing rows using lowercase sanitized `name` + short suffix from `id` if collision; enforce `NOT NULL` after backfill).
   - `brand_color VARCHAR(16) NOT NULL DEFAULT '#0F172A'`
   - `logo_url VARCHAR(500)`
2. **Table `customer_accounts`:**
   - `id VARCHAR(64) PRIMARY KEY` (`cacc_<uuid20>`)
   - `tenant_id VARCHAR(64) NOT NULL REFERENCES tenants(id)`
   - `customer_id VARCHAR(192) NOT NULL` (links to `customer.external_customer_id`, normalized phone e.g. `+84901234567`)
   - `phone VARCHAR(32) NOT NULL` (canonical `+84...`)
   - `display_name VARCHAR(120)`
   - `status VARCHAR(32) NOT NULL DEFAULT 'ACTIVE'` (`ACTIVE` | `LOCKED`)
   - `token_version BIGINT NOT NULL DEFAULT 0`
   - `created_at TIMESTAMPTZ NOT NULL DEFAULT NOW()`
   - `last_login_at TIMESTAMPTZ`
   - `UNIQUE (tenant_id, phone)`
3. **Table `customer_otp_challenges`:**
   - `id VARCHAR(64) PRIMARY KEY` (`otp_<uuid20>`)
   - `tenant_id VARCHAR(64) NOT NULL REFERENCES tenants(id)`
   - `phone VARCHAR(32) NOT NULL`
   - `code_hash VARCHAR(128) NOT NULL` (SHA-256 of `challengeId + ":" + code + ":" + secret`)
   - `attempts INT NOT NULL DEFAULT 0` (max 5 attempts)
   - `expires_at TIMESTAMPTZ NOT NULL` (5 minutes TTL)
   - `consumed_at TIMESTAMPTZ`
   - `created_at TIMESTAMPTZ NOT NULL DEFAULT NOW()`
4. **Table `rewards`:**
   - `id VARCHAR(64) PRIMARY KEY` (`rew_<uuid20>`)
   - `tenant_id VARCHAR(64) NOT NULL REFERENCES tenants(id)`
   - `title VARCHAR(160) NOT NULL`
   - `description VARCHAR(1000)`
   - `points_cost BIGINT NOT NULL CHECK (points_cost > 0)`
   - `stock_total INT` (`NULL` = unlimited)
   - `stock_remaining INT` (`NULL` = unlimited, `>= 0` when bounded)
   - `valid_days INT NOT NULL DEFAULT 30 CHECK (valid_days > 0 AND valid_days <= 3650)`
   - `active BOOLEAN NOT NULL DEFAULT TRUE`
   - `image_url VARCHAR(500)`
   - `created_at TIMESTAMPTZ NOT NULL DEFAULT NOW()`
   - `updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW()`
5. **Extend `customer` and `ledger_entry` (for Plan-Gated Off-Chain <-> On-Chain Transition):**
   - `customer.onchain_seq BIGINT NOT NULL DEFAULT -1` (independent of `customer.chain_seq`; only advances when `ONCHAIN_SETTLEMENT` is active).
   - `customer.onchain_baseline_points BIGINT NOT NULL DEFAULT 0` (pre-activation net balance captured/reconciled when a `STARTER` customer first activates on-chain settlement).
   - `ledger_entry.settlement_status VARCHAR(32) NOT NULL DEFAULT 'PENDING_OUTBOX'` (`OFFCHAIN_ONLY` | `PENDING_OUTBOX`).
6. **Table `customer_vouchers`:**
   - `id VARCHAR(64) PRIMARY KEY` (`vch_<uuid20>`)
   - `tenant_id VARCHAR(64) NOT NULL REFERENCES tenants(id)`
   - `customer_id VARCHAR(192) NOT NULL`
   - `reward_id VARCHAR(64) NOT NULL REFERENCES rewards(id)`
   - `code VARCHAR(32) NOT NULL UNIQUE` (single-use code e.g. `OP-XXXX-XXXX`, also encoded in QR)
   - `reward_title VARCHAR(160) NOT NULL` (snapshot at redemption time)
   - `points_spent BIGINT NOT NULL`
   - `ledger_tx_id VARCHAR(64) NOT NULL` (references `ledger_entry.id` from `LedgerService.redeemBypassHold`)
   - `status VARCHAR(32) NOT NULL DEFAULT 'ISSUED'` (`ISSUED` | `REDEEMED` | `EXPIRED`)
   - `expires_at TIMESTAMPTZ NOT NULL`
   - `redeemed_at TIMESTAMPTZ`
   - `redeemed_by VARCHAR(120)`
   - `created_at TIMESTAMPTZ NOT NULL DEFAULT NOW()`
   - Indexes on `(tenant_id, customer_id, created_at DESC)`, `(tenant_id, status)`.

### 5.2 Customer Authentication & Security Isolation

- **Separate JWT Audience & Principal:**
  - `CustomerJwtService` signs HS256 JWTs with `iss = octapoint-core`, `aud = octapoint-customer`, `role = "CUSTOMER"`, `sub = customerAccount.id`, `tenantId = tenant.id`, `customerId = customerAccount.customerId`, `phone`, `ver = tokenVersion`, `jti`, `iat`, `nbf`, `exp` (7-day TTL configurable via `app.customer.jwt-ttl-seconds`).
  - `JwtAuthFilter` adds a distinct branch for `/api/customer/**` (excluding `/api/customer/auth/**` and `/api/public/c/**`):
    - Requires a token verified by `CustomerJwtService` (rejects portal/admin tokens with `401 AUTH_INVALID_TOKEN` because `aud` mismatches).
    - Sets `CustomerPrincipal.REQUEST_ATTR`.
    - Existing `/api/portal/**` and `/api/admin/**` reject customer tokens because `JwtService` strictly requires `aud = octapoint-portal` and `role in {ADMIN, MERCHANT, STAFF}`.
- **Phone Normalization:** Accept VN mobile numbers (`0xxxxxxxxx`, `84xxxxxxxxx`, `+84xxxxxxxxx`, 9–11 digits) and normalize to canonical `+84...`.
- **OTP Rate Limits & Brute-Force Protection:**
  - Max 1 OTP request per `(tenantId, phone)` per 30 seconds.
  - Max 5 verification attempts per challenge; on 5th failed attempt, mark challenge invalid (`429 OTP_MAX_ATTEMPTS`).
  - On first successful OTP verify for `(tenantId, phone)`: auto-create `CustomerAccount` AND ensure `Customer` row exists via `CustomerEnsureService` with `externalCustomerId = normalizedPhone` (so any prior points issued by phone number automatically appear in the wallet).

### 5.3 Dynamic Member QR (Anti-Screenshot)

- **Endpoint:** `POST /api/customer/qr-token` (Customer JWT required).
- **Token Structure:** Compact signed string `OPQR1.<base64url(payloadJson)>.<base64url(hmacSha256)>` where `payloadJson = { "t": tenantId, "c": customerId, "n": nonce16, "exp": epochSec }` (`TTL = 60s`).
- **Nonce Storage:** Store `nonce16` in Redis (with fallback `InMemory` store in tests, mirroring `TokenRevocationStore`) with 60s TTL; calling `POST /api/portal/customer-qr/verify` with `consume=true` atomically consumes the nonce so a screenshot cannot be replayed.
- **Merchant Verification Endpoint:** `POST /api/portal/customer-qr/verify` (Merchant/Staff JWT required, tenant-scoped): accepts `{ qrToken, consume?: boolean }`, validates tenant matches `principal.tenantId()`, returns `{ valid: true, customerId, phone, displayName, balance, tier }`.

### 5.4 Reward Catalog & Atomic Voucher Redemption

- **Merchant Endpoints (`/api/portal/rewards`, `MERCHANT` owner for writes, `MERCHANT`/`STAFF` for reads/redeem-voucher):**
  - `GET /api/portal/rewards` — list tenant rewards + redemption counts.
  - `POST /api/portal/rewards` — create reward (`title`, `description`, `pointsCost > 0`, `stockTotal`, `validDays`, `active`, `imageUrl`).
  - `PUT /api/portal/rewards/{id}` — update reward metadata / toggle `active` / adjust stock.
  - `POST /api/portal/vouchers/redeem` — merchant/staff enters or scans single-use voucher `code` -> locks row (`FOR UPDATE`), verifies `tenantId`, `status == ISSUED`, `expiresAt > now`, marks `REDEEMED` with `redeemedAt` & `redeemedBy`, returns voucher details + audit log.
  - `PUT /api/portal/branding` — merchant owner updates `slug` (validated `^[a-z0-9][a-z0-9-]{2,60}$`, unique), `brandColor`, `logoUrl`.
- **Customer Endpoints (`/api/customer/*`, Customer JWT required):**
  - `GET /api/public/c/{slug}` — public tenant branding (`tenantId`, `slug`, `name`, `brandColor`, `logoUrl`, active `rewards` preview; `404` if unknown or not `APPROVED`).
  - `POST /api/public/c/{slug}/auth/request-otp` — `{ phone }` -> sends OTP via `OtpDeliveryProvider`, returns `{ challengeId, expiresInSeconds, devOtp? }`.
  - `POST /api/public/c/{slug}/auth/verify-otp` — `{ challengeId, code, displayName? }` -> returns `{ token, customer: { id, customerId, phone, displayName, tenantId, tenantSlug } }`.
  - `POST /api/customer/auth/logout` — revokes current customer JWT `jti` via `TokenRevocationStore`.
  - `GET /api/customer/wallet` — returns `{ balance, lifetimeEarnedPoints, tier, nextTier, pointsToNextTier, ruleSummary, tenant }`.
  - `GET /api/customer/transactions` — paginated ledger entries for `(tenantId, customerId)`.
  - `GET /api/customer/rewards` — active rewards with remaining stock and `affordable: boolean`.
  - `POST /api/customer/rewards/{rewardId}/redeem` (requires `Idempotency-Key` header):
    1. Lock `rewards` row (`findByIdAndTenantIdForUpdate`). Verify `active == true` and (`stockRemaining == null || stockRemaining > 0`).
    2. Decrement `stockRemaining` if non-null.
    3. Call `LedgerService.redeemBypassHold(tenantId, customerId, "VOUCHER-" + voucherCode, reward.pointsCost, "vch-redeem:" + idempotencyKey, "CUSTOMER:" + customerAccount.phone)` inside the same transaction (rolling back stock if `LedgerService` throws `INSUFFICIENT_BALANCE`).
    4. Persist `CustomerVoucher` (`ISSUED`, `code`, `expiresAt = now + validDays`), return voucher object + updated balance.
  - `GET /api/customer/vouchers` — list customer's vouchers (`ISSUED`, `REDEEMED`, `EXPIRED`; lazily mark/display expired when `expiresAt <= now`).

### 5.5 Plan-Gated Invisible Web2.5 Settlement (`ONCHAIN_SETTLEMENT`)

- Register `ONCHAIN_SETTLEMENT` in `GovernanceService.CATALOG` (`defaultDeployed: false` — effective status determined dynamically by plan unless explicitly overridden).
- **Monotonic Guard (Design Call):** Once a tenant has any settled on-chain `OutboxEvent` or `Customer.suiAccountId != null`, disabling `ONCHAIN_SETTLEMENT` (or downgrading from `GROWTH`/`ENTERPRISE` to `STARTER`) is rejected with `409 ONCHAIN_ACCOUNTS_EXIST` so PostgreSQL and immutable Sui `CreditAccount` states can never diverge.
- Add `GovernanceService.isOnchainSettlementEnabled(Tenant tenant)`:
  1. Look up `tenant_modules` for `(tenant.id, "ONCHAIN_SETTLEMENT")`. If row exists, return `"DEPLOYED".equals(row.getStatus())`.
  2. If no explicit override row exists:
     - When `app.settlement.plan-gating-enabled` is `false`: return `true`.
     - When `app.settlement.plan-gating-enabled` is `true` (default): return `true` for `"GROWTH"` and `"ENTERPRISE"`, and `false` for `"STARTER"`.
- **Sequence & Upgrade Handling (Design Call — zero `octapoint.move` changes required):**
  - `customer.chain_seq` continues tracking PostgreSQL ledger order, while a separate `customer.onchain_seq` (starting at `-1`) increments **only** when `ONCHAIN_SETTLEMENT` is enabled.
  - When `isOnchainSettlementEnabled(tenant)` is `false` (`STARTER`): `LedgerService` (`issueInternal`, `redeemInternal`) and `CreditLotService.expireDueLots` set `ledger_entry.settlement_status = 'OFFCHAIN_ONLY'`, skip `OutboxEvent` creation, and return `settlementStatus = "OFFCHAIN_ONLY"` (`eventId = null`).
  - When a `STARTER` tenant later upgrades to `GROWTH` (or Admin enables `ONCHAIN_SETTLEMENT`) and a customer with prior off-chain balance executes their first on-chain transaction:
    1. `onchain_seq` advances from `-1` to `0` (`OutboxEvent.chainSeq = 0`).
    2. `CustomerChainAccountService.ensureAccount(tenantId, customerId)` computes `initialBalance = customer.balance - netDelta(nonSettledOnchainOutboxEvents)` (which equals the customer's exact pre-activation off-chain balance), captures `customer.onchain_baseline_points = initialBalance` on first creation, and calls the existing `ChainClient.createAccount(tenantId, customerId, initialBalance, 0)` (backed by `octapoint.move::create_credit_account_with_state`).
    3. `OutboxSettlementWorker` settles `onchain_seq = 0` cleanly with zero `E_SEQ_MISMATCH` or `E_INSUFFICIENT_BALANCE`.
  - **Reconciliation Parity:** `ReconciliationService.runReconciliation()` uses `onchain_baseline_points + net(SETTLED outboxEvents)` and `max(onchainOutbox.chainSeq) + 1` for each customer, so both pure-`GROWTH` and upgraded `STARTER -> GROWTH` tenants reconcile to `MATCHED` (`delta = 0`).
- Existing tests asserting on-chain settlement on default `STARTER` tenants either set plan to `GROWTH` / deploy `ONCHAIN_SETTLEMENT` or use the test property, and new tests specifically assert `STARTER` produces 0 `OutboxEvent`s, `STARTER -> GROWTH` upgrades settle cleanly at `onchain_seq = 0` and reconcile to `MATCHED`, and post-settlement downgrade is rejected with `409`.

### 5.6 Frontend UI Design (Text Sketches)

#### A. Customer PWA — `/c/[tenantSlug]` (Mobile-First `375px+`, standalone layout)
```text
┌────────────────────────────────────┐
│ [Logo] HighLands Demo   [Đăng xuất]│  <- Branded header (brandColor)
├────────────────────────────────────┤
│  ╔══════════════════════════════╗  │
│  ║  Hạng SILVER · 1,250 điểm    ║  │  <- Loyalty card + progress bar
│  ║  [████████░░░░] +750 → GOLD  ║  │
│  ╚══════════════════════════════╝  │
│                                    │
│  [ QR Thành viên ] [ Đổi quà ]     │  <- Tab switcher
│  [ Quà của tôi (2)] [ Lịch sử ]    │
│                                    │
│  ┌──────────────────────────────┐  │
│  │       [  QR SVG / CODE  ]    │  │  <- Dynamic QR + 60s countdown
│  │  Hết hạn sau: 47s · [Làm mới]│  │     auto-refreshes at 0s
│  │  Đưa thu ngân quét tại quầy  │  │
│  └──────────────────────────────┘  │
└────────────────────────────────────┘
```
- **Login Screen (`/c/[tenantSlug]` when unauthenticated):** Brand logo + name, phone number input (`09xx...`), "Nhận mã OTP" button -> 6-digit OTP input (+ dev helper badge ONLY when API returns `devOtp` in dev mode) -> "Xác nhận".
- **PWA Manifest:** Dynamic `/c/[tenantSlug]/manifest.webmanifest` so mobile browsers show "Add to Home Screen".
- **QR Rendering:** Render crisp scannable SVG QR codes client-side using a lightweight local QR encoder library (never external image URLs that leak tokens to third-party servers).

#### B. Merchant Rewards & Counter QR — `/merchant/rewards` (in Merchant Portal nav)
```text
┌──────────────────────────────────────────────────────────┐
│ Kho Quà & QR Quầy          [+ Tạo quà mới] [In QR Quầy] │
├──────────────────────────────────────────────────────────┤
│ [Quét / Nhập mã Voucher: OP-____-____ ] [Xác nhận dùng] │  <- Quick voucher redemption bar
├──────────────────────────────────────────────────────────┤
│ Slug cửa hàng: /c/highlands-demo  [Copy link] [Sửa slug] │
├──────────────────────────────────────────────────────────┤
│ Card/Table danh sách quà:                                │
│ • Trà sữa size L   | 500 điểm | Còn 48/50 | Đang bật [Sửa]│
│ • Giảm 50,000đ     | 1000 điểm| Không giới hạn | [Tắt]  │
└──────────────────────────────────────────────────────────┘
```
- Clicking **"In QR Quầy"** opens a print-friendly modal (`@media print`) showing the tenant's `/c/[tenantSlug]` QR code and 3-step instructions for shoppers to place at the counter.

---

## 6. What's Left to the Builder

- Exact local QR SVG rendering package choice (`qrcode` vs `uqr` — must be offline/client-side, never external QR URLs).
- Exact Tailwind styling polish within OctaPoint's existing design tokens (`globals.css`), ensuring `verify_responsive_layout.py` passes on all new routes too.
- Unit & integration test class layout following existing backend (`@SpringBootTest` + MockMvc) and frontend (`node --test test/*.test.mjs`) conventions.
- Updating `backend/src/main/resources/openapi.yaml` to document the new public/customer/reward endpoints.

### Resolved Decisions (Approved by User 2026-12-11)
1. **Phone-Number `customerId` Normalization (`0901234567` vs `+84901234567`):** Approved Option 1 (Recommended) — Normalize VN phone-shaped `customerId`s (`0xxx` / `84xxx` / `+84xxx` -> canonical `+84xxx`) in `LedgerService` (`issue`, `redeem`, `getBalance`, `getHistory`, `OfflineSyncService`) AND aggregate legacy `0xxx`/`84xxx` customer balances/lots/history in Customer PWA wallet views so previously issued phone-number points remain visible and spendable.
2. **Dynamic Member QR (`OPQR1`) Consumption in Phase 1:** Approved Option 1 (Recommended) — Wire an **"Xác minh QR Thành viên (`OPQR1`)"** control directly into `/merchant/transactions` (auto-fills `customerId` and displays live customer balance & tier) **AND** expose HMAC-authenticated POS endpoints `POST /api/merchant/v1/customer-qr/verify` (scope `READ`) and `POST /api/merchant/v1/vouchers/redeem` (scope `REDEEM`) for external POS/SDK callers.
