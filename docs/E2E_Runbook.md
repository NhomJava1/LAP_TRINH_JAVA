# Live E2E acceptance

For the current repeatable local demo, use root `.env` and `test/demo.ps1`; see [Demo Guide](Demo_Guide.md). Keep test databases separate from business databases. The dated database below is a historical verification environment.

Use a dedicated PostgreSQL database; preserve legacy databases and volumes. The verified database for the December 2 run is `octapoint_e2e_20261202`, with Flyway V1–V7 applied successfully.

## Configuration

Set secrets in an ignored local env file. Required values: POSTGRES_PASSWORD, API_KEY_MASTER_KEY (32 bytes), API_KEY_ADMIN_TOKEN, JWT_SECRET, DEFAULT_ADMIN_EMAIL, DEFAULT_ADMIN_PASSWORD, SIGNER_SERVICE_TOKEN, SUI_PRIVATE_KEY, SUI_PACKAGE_ID and SUI_ADMIN_CAP_ID. Backend and Signer must share the same service token. Use the matching RPC/network and v2 package. Never print or commit credentials.

The CLI publishing address must match the Signer address, or the new AdminCap must be explicitly transferred to the Signer address before use. Confirm ownership and package type; function presence alone does not establish authorization or successful settlement.

## Deployment and acceptance

1. Run `sui move test` in `contracts/octapoint_move`. Run publish dry-run before publishing to the verified testnet network. Retain publication digest, package ID and AdminCap ID.
2. Update local configuration with publication results. From `signer`, run `npm run preflight` with the intended env file loaded. This checks required functions and AdminCap type; verify ownership separately.
3. Set POSTGRES_DB to the dedicated migrated database. Run `docker compose up -d --build postgres redis signer core`. Verify `/actuator/health`; database, Redis and Signer readiness gate Core startup.
4. From `sdk-ts`, run `npm run demo` with ADMIN_EMAIL and ADMIN_PASSWORD matching the configured bootstrap account. The demo must exit nonzero for failed settlement, absent transactions, missing digests or timeout. It checks idempotency, replay rejection, invalid signatures, insufficient balance and final off-chain balance 70.
5. Independently query the new customer's CreditAccount: balance must be 70 and sequence 2. Both issue and redeem must be SETTLED with real transaction digests. Retry must not apply a second credit.
6. Build frontend with NEXT_PUBLIC_API_URL pointing to that Core instance. In a browser, verify registration, pending approval, admin approval, merchant login, and role restrictions. As the owner, use `/merchant/transactions` to ISSUE then REDEEM for a fresh customer; verify both entries become SETTLED with real digests in `/merchant/history`, and independently query the on-chain balance and sequence. As Staff, verify the write action is denied. A page returning HTTP 200 is insufficient.

## Legacy database

Do not run Flyway repair or delete volumes to bypass schema mismatch. A V3.1 compatibility migration now restores the missing `customer` and `idempotency_record` tables before V4 only when the legacy balances, ledger, and outbox are empty. If business rows exist, migration stops before creating the tables because the old tenant-level balance schema cannot be safely mapped to per-customer balances. Back up and reconcile those records before upgrading. The fixture checks pass on H2; validate this migration on a PostgreSQL copy before using it with a legacy database.
