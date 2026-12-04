# OctaPoint project completion

The user requested upgrade, cleanup, optimization and completion of the whole existing project, delegating prioritization. Complete the existing MVP using incremental fixes and reproducible checks. A rewrite would discard working flows; indiscriminate upgrades add risk without fixing demonstrated defects.

Expected outcomes: correct dashboard totals with database aggregation; FIFO offline delivery through retries/concurrent calls; Redis-backed protection with fail-closed behavior; passing portal/SDK/MCP/Signer checks; accurate CI and operational docs; fresh verification report distinguishing unit/build, runtime and live-chain evidence.

Constraints: Java 25, Node.js 22 CI; preserve API shapes, tenant isolation, HMAC vectors, idempotency, sequence, digests, dirty files and secrets. No applied migration edits, data deletion, live chain writes, commits or pushes. Use disposable resources for runtime checks. Build success alone is not production readiness or fresh chain acceptance.

Acceptance: backend verify, Java SDK tests, TypeScript SDK/MCP/Signer tests/builds, frontend lint/build, Move build/test where tooling allows; focused regressions for substantive fixes and precise reporting of external blockers.
