# Documentation Agent Guide

- Keep architecture, user-facing behavior, API contract, and operational steps consistent with the code. Update the user manual and E2E runbook when portal flows or release checks change.
- Mark whether a statement is implemented, unit-tested, browser-tested, or verified against a live Sui network. Do not present build success as live-chain acceptance.
- Preserve historical audit/E2E reports as dated records; add a new dated result instead of rewriting an earlier run to match later code.
- Use placeholders for credentials and account IDs. Never include private keys, service tokens, real `.env` values, or secrets in examples or screenshots.
