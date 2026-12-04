# OctaPoint Project Completion Implementation Plan

> **For agentic workers:** Use debugging, TDD and verification skills. Independent domains may run in parallel; root reviews integration.

**Goal:** Complete, clean and verify the existing MVP.
**Architecture:** Preserve module boundaries and public contracts; incrementally fix demonstrated defects.
**Tech Stack:** Java 25 / Spring Boot, PostgreSQL, Redis, Next.js / TypeScript, Sui Move.
**Spec:** `docs/superpowers/specs/2026-12-02-project-completion-design.md`

## Global Constraints
Preserve dirty files, secrets and data; no commits, branch changes, live chain writes or applied migration edits. Root owns shared plan, CI, Compose and delivery report.

## Review Focus
Empty tenant and >100 entries; tenant isolation; first-failure FIFO; concurrent flush/enqueue without loss or duplicates; fail-closed Redis outage; no conflation of build and live evidence.

### Task 1: Dashboard statistics
Files: ledger service/repositories and focused regression. Preserve `getTenantDashboardStats(String)` response keys/types.
- [ ] Write/run failing tests for >100 mixed entries, empty tenant and tenant isolation.
- [ ] Use database aggregation instead of recent-history sums/customer hydration.
- [ ] Run focused regression and backend verify; report evidence.

### Task 2: SDK offline delivery
Files: sdk-ts offlineQueue and queue tests. Preserve public queue/FlushResult interfaces.
- [ ] Write/run failing tests for failure/retry, concurrent flush and enqueue during flush.
- [ ] Stop on failure, coalesce in-flight calls and retain operations/keys.
- [ ] Run SDK tests/build and report compatibility implications.

### Task 3: Backend and services
Files: security/services and focused regressions where evidence identifies defects.
- [ ] Run backend, Signer, Java SDK and MCP baselines; inspect boundaries.
- [ ] Reproduce/fix Redis rate-limit gap and concrete validation/configuration defects with tests.
- [ ] Run affected checks, preserving auth/settlement contracts.

### Task 4: Portal and dependencies
Files: frontend code/config/dependencies where verification identifies defects.
- [ ] Read installed Next docs; run lint/build and inspect dependency tree/navigation.
- [ ] Fix demonstrated issues and safely update affected lockfiles.
- [ ] Verify frontend lint/build and affected behavior.

### Task 5: Verification and delivery
Files: CI, root verification script, operational docs, dated completion report.
- [ ] Add consistent root verification entry point and appropriate CI gates.
- [ ] Validate Compose without leaking values; build images and run isolated DB/Redis/Move checks where available.
- [ ] Review diffs, execute final matrix, document exact limitations and update phases.
