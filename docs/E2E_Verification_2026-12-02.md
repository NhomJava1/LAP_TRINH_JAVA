# Live E2E verification — 2026-12-02

> Historical record. Current setup uses only root `.env` and `demo.ps1`; the separate environment file referenced in this dated run has been retired. See [Demo Guide](Demo_Guide.md).

Verified on Sui testnet and dedicated PostgreSQL `octapoint_e2e_20261202`. Legacy database preserved. Use ignored `.env.e2e`: `docker compose --env-file .env.e2e up -d postgres redis signer core`. Frontend: `npm --prefix frontend run start` after build; API defaults to localhost:8080.

## Results

- Backend: 14 tests passed. Java SDK: 3. TypeScript SDK: 7 and build passed. Signer: 4 and build passed. MCP: 2 and build passed. Move: 6. Frontend lint and production build passed.
- PostgreSQL Flyway V1–V7 passed; Redis and Signer healthy.
- Live smoke passed registration, admin approval, API key/rules, ISSUE 100, idempotency, nonce replay and tampered-signature rejection, REDEEM 30, insufficient-balance rejection, and final balance 70.
- Browser smoke passed admin login/tenant list and merchant login/history showing two SETTLED transactions. Screenshots in `.planning/2026-12-02-e2e/`.
- First smoke correctly failed for missing Signer gas. After funding, original event retried via admin API without reissuing credits. All four events across two tenants reached SETTLED.

## Chain evidence

Package: `0x11137e630e14cbcabb61bc97ec1002786b30dc6d82a748044c231403c6124eea`.
Publication digest: `FL9YmJb2Xf3hXgac59BmkfVEJiquqPXtuNTNg2XVFiTy`.
Preflight verified required functions, AdminCap type and Signer ownership.

Both CreditAccounts were independently read from Sui: balance 70, next sequence 2:

- `0x9d50d2255b83d438b0f8a84ba3837f51aa9d1d979e038ba9e7b856f33ed3efe6`
- `0x7cad4e5388930230c03084087e5171bd43ad608d9ad2f9883636dc4c6ed9686d`

Settlement digests:

- `B65s5b8znXctM46B2nzNZ6rfEhUYwmAHoBtdr4S8YJef`
- `4jw1PaoiejJ9pnGpgEGwC3NQu3v9ajnfxcnMrzxwiWr6`
- `F1aKWQABgdQECRGgiEsS7RdfnW2t7qithBd4TVypW7ZR`
- `CPBLuBYjVmtDaBgPFuGgu1UaocvxMRNiTG5z9AMnr4s9`

Backend chain_seq is last applied index 1; Move seq is next expected index 2.

## Limits

Tested local/testnet flow is established; production readiness is not claimed. Legacy recovery, browser registration/approval clicks, broader role isolation, live webhooks, reconciliation/anchor, Redis outage, load and backup/restore remain separate checks. Original `.env` still uses old configuration: use `.env.e2e`. No commit or push performed.
