# Sui Signer Agent Guide

## Commands

- Run `npm ci`, `npm test`, and `npm run build` from `signer/`.
- Run `npm run preflight` only with the intended local environment configured. It checks configured Move functions and AdminCap type/ownership; it is not a live settlement acceptance test.

## Security boundary

- The Signer is the only service that holds the Sui private key. Never return private-key material, log secrets, or expose signing operations as unauthenticated public routes.
- Keep internal Core-to-Signer calls protected by the shared service token and validate amounts, sequence values, and object IDs before building transactions.
- Keep RPC, package, module, contract version, and AdminCap on the same intended network. A healthy process or successful preflight alone does not prove settlement; verify real digests and on-chain account state in an E2E run.
- Keep required contract-function checks and readiness tests in sync with `contracts/octapoint_move`.
