# OctaPoint full proposal completion design

## Intent

Bring the existing OctaPoint implementation substantially closer to the full
enterprise loyalty and Credit-as-a-Service proposal. The goal is to make every
proposal requirement traceable to working code, focused automated tests, and an
acceptance check, while preserving the stack already deployed in this repo.

## Goals

- Close functional gaps in merchant and admin workflows, credit rules, expiry,
  campaigns, audit, billing, offline operation, SDK, MCP, blockchain settlement,
  monitoring, and documentation.
- Keep PostgreSQL authoritative for business ledger state, Redis for shared
  ephemeral protection/cache, Spring Boot as Core, Next.js portals, TypeScript
  SDK/MCP/Signer, and Sui Move for the chain layer.
- Keep all writes tenant-scoped, idempotent, auditable, and correctly represented
  as pending until settlement is verified.
- Add acceptance evidence and operational controls; never label a build or mock
  provider run as a live provider or production SLA verification.

## Non-goals and constraints

- Do not rewrite the deployed stack to Hono, gRPC, Socket.IO, ClickHouse, or a
  different application framework merely to match the proposal's examples.
- Do not claim real Enoki, Google OAuth, Stripe, Walrus/Seal, mTLS, HA, or Sui
  settlement acceptance without valid configuration and a corresponding run.
- Do not expose provider secrets to browser clients, SDK examples, logs, or
  reports. Keep external services behind server-side adapters and configuration.
- Do not publish/upgrade Move packages, transfer capabilities, charge a payment,
  or submit live chain transactions as part of local verification without an
  explicit deployment/payment request and the required credentials.
- Preserve the caller's pre-existing uncommitted work; keep this effort's edits
  scoped to proposal completion.

## Approaches

1. Incrementally extend the existing stack behind explicit interfaces and
   versioned migrations. This preserves working workflows, limits migration
   risk, and makes each requirement independently testable. **Selected.**
2. Rewrite Core and the clients to mirror every technology named in the proposal.
   This conflicts with the instruction to retain the deployed stack and adds
   migration risk without itself closing missing business behavior.
3. Add configuration, documentation, and demonstrations without completing the
   runtime workflows. This would be faster but would not meet the request.

## Design

Use the existing Core/Signer/Move boundaries and add compatible, versioned
schema changes. Work in vertical slices with test-first changes and an explicit
trace from proposal requirement to implementation and acceptance evidence.
Correctness-sensitive ledger behavior is the first slice: expiry must remove
spendable points exactly once, redemption must consume valid point lots in a
deterministic order, and concurrent requests must preserve the ledger/balance
invariant. Campaigns then add bounded, scheduled, targetable multipliers and
budget enforcement. Existing balance and API contracts should remain
backwards-compatible where possible; add versioned or additive response fields
when a requirement needs new information.

After ledger correctness, close settlement throughput and authorization in the
outbox/Signer/Move path; then add real server-side provider adapters for
identity/gas sponsorship, evidence storage, and billing; then durable offline
and SDK/MCP campaign workflows; finally complete portal operations, monitoring,
load/failover/security checks, and documentation. A provider adapter must have
explicit disabled/configuration states, contract tests, safe failure behavior,
and a runbook for live acceptance.

Keep the system deployable after each slice. Use feature flags only where they
support safe rollout or optional external providers; never silently substitute
simulated billing or mock settlement in a production configuration. Keep audit
and reconciliation scoped to tenant, customer/account, contract package, and
deployment so historical Signer state cannot produce false matches.

## Acceptance

Completion means each requirement in the original proposal has one of:

- working implementation and passing focused acceptance tests;
- a verified external integration with reproducible evidence; or
- a clearly identified external prerequisite (credential, provider account,
  approved network deployment) with implemented adapter, validation, and a
  ready-to-run acceptance procedure.

The final report must separate code-complete, locally verified, live-provider
verified, and blocked-on-external-access requirements. It must not label the
project "100% complete" while any proposal requirement remains unimplemented or
unverified.
