# TypeScript SDK Agent Guide

## Commands

- Run `npm ci`, `npm test`, and `npm run build` from `sdk-ts/`.
- `npm run demo` and `npm run benchmark` make API calls. Use a dedicated test tenant and test customer; do not point them at production or a funded production account.

## Compatibility and safety

- Preserve the HMAC canonical string and signing test vectors. Keep replay nonces distinct from idempotency keys.
- Keep retry behavior idempotent. Settlement acceptance must require the requested transactions to reach `SETTLED` with non-empty digests; timeout, `FAILED`, or missing transactions must exit unsuccessfully.
- Preserve ordered offline-queue delivery and test sequence/retry behavior when changing `offlineQueue.ts`.
- Never commit or log API secrets, bearer tokens, or signer credentials. Examples must read credentials from local environment variables.
