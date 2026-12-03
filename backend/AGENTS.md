# Backend Agent Guide

## Build and tests

- Use Java 25 and run `mvn --batch-mode verify` from `backend/`.
- The test profile uses H2, an in-memory nonce store, and `MockChainClient`; it does not prove PostgreSQL migrations, Redis failure behavior, or live Sui settlement.
- Keep controller/API tests focused and preserve the HMAC signing vectors in the test suite.

## Boundaries and security

- Keep the dependency flow controller → service → repository. Route all chain operations through `ChainClient` and the Signer integration; controllers must not call Sui directly.
- Derive tenant scope from `PortalPrincipal` or `MerchantAuthContext`. Never trust a caller-supplied `tenantId` for authorization.
- Portal writes require owner authorization and approved tenant status. Staff stays read-only. Merchant API writes require the documented HMAC scope.
- Keep idempotency keys separate from replay nonces. Redis-backed replay checks must fail closed when Redis is unavailable.

## API and database

- `src/main/resources/openapi.yaml` is the API contract. Update it with every controller route and keep `OpenApiSyncTest` passing.
- Add forward-only Flyway migrations under `src/main/resources/db/migration`; never edit an applied migration to change its behavior.
- Test schema recovery on a disposable PostgreSQL copy before using it with a legacy database. Do not run Flyway repair, reset volumes, or infer customer balances from tenant-level legacy records.
- Settlement is asynchronous through the outbox. Preserve per-customer sequence ordering, retry semantics, and transaction digests.
