# OctaPoint Full Proposal Completion Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Implement and verify the functional requirements in the original OctaPoint proposal on the currently deployed stack, without treating the current MVP boundary as the target.

**Architecture:** Extend the Spring Boot Core, PostgreSQL ledger/outbox, Redis protections, TypeScript Signer/SDK/MCP, Sui Move package, and Next.js portals through compatible, versioned changes. Keep provider integrations server-side and behind explicit interfaces/configuration; never report simulated or locally mocked behavior as live acceptance.

**Tech Stack:** Java 25, Spring Boot 3.5, PostgreSQL/Flyway, Redis, TypeScript/Node.js, Next.js, MCP SDK, Sui Move and `@mysten/sui` already in the repository.

**Spec:** `docs/superpowers/specs/2026-12-04-full-proposal-completion-design.md`

## Global Constraints

- PostgreSQL remains the authoritative source for business balances and ledger entries; Sui settlement remains asynchronous and is settled only after verification.
- Preserve the current Java/Spring, Next.js, TypeScript SDK/MCP/Signer, and Sui Move stack.
- Keep all reads and writes tenant-scoped and retain the existing HMAC, nonce, scope, idempotency, and capability security boundaries.
- Use new forward-only Flyway migrations; never rewrite applied migrations.
- External provider secrets remain server-side and are never emitted in API responses, browser bundles, logs, or docs.
- Disabled external integrations fail with an explicit, safe status; production configuration must not silently report simulated billing or settlement as real.
- Preserve existing uncommitted user changes; do not publish/upgrade Move packages or submit financial/live-chain writes during local verification.

## Review Focus

- Concurrent redeem and expiry for one customer must never overspend or double-expire lots; cover with database-backed tests in Tasks 1 and 2.
- A retry after an unknown chain/provider outcome must reuse its idempotency identity and must not duplicate credit, redemption, billing, or evidence; cover in Tasks 1, 3, and 4.
- A tenant must not read or mutate another tenant's campaign, audit evidence, billing state, or offline submission; cover in Tasks 2, 4, and 5.
- Provider outage, invalid signature, replay, rate limit, and missing provider credentials must fail closed and retain actionable but redacted error state; cover in Tasks 3, 4, and 6.
- Offline conflicts, replayed queues, and expired balances must not appear as confirmed spendable or settled credit; cover in Tasks 1, 5, and 7.

---

### Task 1: Make credit expiry and redemption allocation correct

**Files:**
- Create: `backend/src/main/resources/db/migration/V8__credit_lots_and_expiry.sql`
- Create: `backend/src/main/java/com/octapoint/core/ledger/CreditLot.java`
- Create: `backend/src/main/java/com/octapoint/core/ledger/CreditLotRepository.java`
- Create: `backend/src/main/java/com/octapoint/core/ledger/CreditLotService.java`
- Modify: `backend/src/main/java/com/octapoint/core/ledger/LedgerService.java`
- Modify: `backend/src/main/resources/openapi.yaml`
- Test: `backend/src/test/java/com/octapoint/core/ledger/CreditLotServiceTest.java`
- Test: `backend/src/test/java/com/octapoint/core/portal/PortalCreditFlowTest.java`

**Interfaces:**
- `CreditLotService.allocateRedemption(tenantId, customerId, redemptionEntryId, points, now)` consumes unexpired lots in earliest-expiry/oldest-issued order and records immutable consumption rows in the caller's transaction.
- `CreditLotService.expireDueForCustomer(tenantId, customerId, now)` records one `EXPIRE` ledger entry and settlement outbox event per expiry batch, only once.
- Existing balances and ledger APIs remain compatible; add spendable-balance and expiry-history fields where applicable.

- [ ] Write tests for FIFO lot consumption, expired-lot exclusion, legacy balance migration, concurrent redeem/expiry safety, exactly-once expiry, idempotent retries, and ledger/outbox consistency.
- [ ] Run the focused backend tests and verify they fail for missing lots/expiry behavior.
- [ ] Implement the additive migration, transaction-scoped allocation/expiry services, and ledger integration.
- [ ] Run focused tests, `OpenApiSyncTest`, and `mvn --batch-mode verify` from `backend/`.
- [ ] Record migration compatibility and any environment-dependent PostgreSQL skips.

### Task 2: Add executable tenant rules, bounded campaigns, and actionable fraud controls

**Files:**
- Create: versioned Flyway migrations and `campaign/` domain/service/repository/controller classes under `backend/src/main/java/com/octapoint/core/`.
- Modify: `backend/src/main/java/com/octapoint/core/tenant/TenantRule.java`, `tenant/TenantService.java`, `ledger/LedgerService.java`, `anomaly/AnomalyService.java`, merchant/admin controllers, `openapi.yaml`, and merchant/admin rule/campaign pages.
- Test: campaign/rule unit and API tests under `backend/src/test/java/com/octapoint/core/`.

- **Interfaces:**
- Campaign lifecycle is `DRAFT -> SCHEDULED -> ACTIVE -> COMPLETED|CANCELLED`; only approved tenant owners/admins may mutate it.
- Campaign evaluation takes tenant, customer, purchase amount, and a fixed evaluation time; it checks window, audience/segment, limits, remaining budget, and rule version atomically before issuing bonus points.
- Anomaly policy may mark a transaction `HELD` before ledger/outbox mutation; authorized reviewers may release or reject with an audit record.

- [ ] Test campaign schedule boundaries, target matching, per-customer and total budgets, concurrent budget claims, tier stacking rules, expiry interaction, and unauthorized cross-tenant access.
- [ ] Test anomaly hold/review/release/reject behavior and ensure held writes do not settle.
- [ ] Implement versioned persistent rules/campaigns and management/activation endpoints.
- [ ] Add portal workflows and structured audit events.
- [ ] Run focused backend tests, frontend lint/build, and API contract checks.

### Task 3: Complete settlement batching, capability authorization, monitoring, and reconciliation

**Files:**
- Modify: `backend/src/main/java/com/octapoint/core/outbox/OutboxSettlementWorker.java`, `outbox/OutboxEventRepository.java`, `chain/SignerChainClient.java`, `reconcile/ReconciliationService.java`, `metrics/OctaPointMetrics.java`.
- Modify: `signer/src/server.ts`, `signer/src/sui.ts`, `signer/src/readiness.ts` and their tests.
- Modify: `contracts/octapoint_move/sources/octapoint.move`, `contracts/octapoint_move/tests/octapoint_tests.move`, and dependent ABI readiness tests.
- Create: additive migration(s), batch API request/response types, and settlement/reconciliation tests.

**Interfaces:**
- Workers claim expiring, retryable leases in PostgreSQL instead of relying on one synchronized JVM; ordering is retained per customer while unrelated tenants/customers can settle concurrently.
- A batch settlement accepts only verified, ordered, compatible operations and produces per-entry results/digests; use a PTB only when the current contract operations and network limits permit it.
- Reconciliation keys every chain account by tenant/customer/package/network/deployment and reports a mismatch until all scoped balances and sequences agree.

- [ ] Write tests for lease expiry/reclaim, multi-worker non-duplication, per-customer sequence ordering, retryable/terminal errors, batch partial failure, and account-scoped reconciliation.
- [ ] Add Move tests for tenant capability authorization, issue/redeem/expiry invariants, and unauthorized mutation; verify tests fail before code changes.
- [ ] Implement worker claim/lease and Signer batch/capability contract behavior with additive schema/ABI changes.
- [ ] Add throughput, latency, chain execution and sponsor status metrics without claiming unmeasured SLA.
- [ ] Run backend/Signer tests and Move build/tests; record any unavailable Sui toolchain/network prerequisite.

### Task 4: Implement configurable identity, gas sponsorship, audit evidence, and billing adapters

**Files:**
- Create: backend provider interfaces/adapters/configuration and versioned persistence for identity links, sponsorship requests, evidence manifests, subscriptions, invoices, and payment events.
- Modify: backend security/auth, anchor/audit, billing, admin endpoints, `application*.yaml`, environment examples, `docker-compose.yml`, and OpenAPI.
- Test: provider contract tests, webhook signature/replay tests, entitlement lifecycle tests, redaction tests, and failure-mode tests.

**Interfaces:**
- Google/OIDC login validates issuer, audience, nonce/state, and tenant/user mapping; optional zkLogin proof/session issuance is bound to a verified identity and configured network.
- Sponsorship requests are authorized, idempotent, policy-limited, observable, and report provider status; missing Enoki/provider configuration is an explicit unavailable state.
- Walrus stores encrypted, versioned evidence manifests that can be retrieved, decrypted only with authorized Seal policy, and verified against the Sui anchor; local tests use a contract-compatible fake.
- Stripe subscription, invoice, payment, and signed webhook states are persisted idempotently; production responses never say `SIMULATED` when a live provider is configured.

- [ ] Write adapter contract and failure tests before implementing provider calls; test invalid/expired identity tokens, sponsorship exhaustion, tampered evidence, webhook replay, duplicate Stripe events, and payment failure.
- [ ] Implement configuration validation and safe disabled behavior.
- [ ] Implement provider adapters using official current SDK/API guidance, keeping all credentials server-side.
- [ ] Add admin/merchant UI state and operational runbooks.
- [ ] Run provider contract tests with deterministic fakes; run live sandbox acceptance only when credentials and endpoint access exist, and report separately.

### Task 5: Complete durable offline flows and SDK/MCP integration

**Files:**
- Modify: `sdk-ts/src/offlineQueue.ts`, `sdk-ts/src/client.ts`, SDK exports and tests.
- Modify: `mcp-server/src/server.ts`, its tests, and MCP guide.
- Modify: backend batch/offline APIs and migrations only where needed by the existing Core boundary.

**Interfaces:**
- Add an asynchronous durable storage adapter with integrity-protected snapshots, stable operation IDs, FIFO ordering, retry-safe idempotency, and explicit pending/conflict/accepted/rejected states; do not treat queued redemption as successful redemption.
- Offline balance snapshots carry tenant/customer/version/time/expiry and configurable spending limits; stale or missing snapshots cannot authorize spending.
- SDK adds a reusable webhook verification/listener abstraction with bounded retries and safe shutdown.
- MCP exposes documented prompts/tools for campaign planning and execution; every mutation has a prepare/confirm boundary and least-privilege tenant context.

- [ ] Test restart recovery, queue tamper detection, deterministic ordering, crash during flush, unknown submission outcome, conflict reconciliation, snapshot staleness/spend limits, webhook signature/replay, and MCP human confirmation.
- [ ] Implement compatible SDK APIs and adapters while preserving existing FIFO and HMAC vectors.
- [ ] Add campaign MCP prompts and tests that prevent unconfirmed changes.
- [ ] Run TS SDK and MCP tests/builds plus backend integration tests.

### Task 6: Finish portal, admin, subscription, and infrastructure operator workflows

**Files:**
- Modify: `frontend/app/merchant/**`, `frontend/app/admin/**`, shared API/state components and `frontend/lib/**`.
- Modify: backend admin/analytics/billing/health/metrics APIs and OpenAPI.
- Test: focused frontend behavior tests and browser acceptance flows; backend authorization and aggregation tests.

**Interfaces:**
- Merchant portal supports onboarding/approval state, rules/campaigns, credentials, transaction/expiry history, webhook status, audit evidence verification, offline status, subscription and paid invoices.
- Admin portal supports tenant/RBAC/approval, anomaly review, settlement and provider queues, TPS/latency/error and treasury visibility, reconciliation, plans/invoices, and audit logs.
- UI checks remain presentation only; every privileged operation is enforced by Core authorization.

- [ ] Add focused tests for role states, lifecycle forms, error/pending states, and cross-tenant isolation.
- [ ] Implement API-backed portal workflows and accessible confirmation/error feedback.
- [ ] Run frontend lint/build and browser acceptance against a local configured environment.

### Task 7: Prove security, performance, resilience, deployment, and full-scope documentation

**Files:**
- Modify: `test/`, `.github/workflows/ci.yml`, Compose/deployment config, operations/install guides, SRS/URD/architecture/API/Move specs/test plan/user manual.
- Create: requirement traceability and dated full-scope acceptance evidence.

**Interfaces:**
- Every original proposal requirement is mapped to source paths, automated test(s), and acceptance evidence/state.
- CI covers all module tests/builds, PostgreSQL migrations, Redis fail-closed behavior, Move tests, contract synchronization, and secret scanning.
- Performance reports state workload/environment and separate off-chain response time from chain finality; HA/security checks include failover/restore and mTLS configuration evidence.

- [ ] Add failure-injection tests for Redis unavailable, PostgreSQL restart/recovery, provider timeout, outbox worker restart, and payment/chain unknown outcomes.
- [ ] Run load/soak and restore/failover checks in an available representative environment; do not infer production 99.9% from local builds.
- [ ] Run each module's prescribed verification commands and resolve failures.
- [ ] Update all user-facing and operator documentation from implemented behavior and publish a requirement-by-requirement status.

## Execution Notes

- Work task-by-task in dependency order; each task remains independently reviewable.
- Before every production-code change, add a focused failing test and observe the intended failure.
- Preserve existing user edits and record only this effort's new files/changes.
- A task depending on unavailable provider credentials/tooling may complete adapter, contract tests, and setup instructions, but remains externally unverified until its acceptance command succeeds with real sandbox credentials.
