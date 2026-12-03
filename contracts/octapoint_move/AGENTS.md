# Sui Move Contract Agent Guide

- Run `sui move build` and `sui move test` from this directory. Keep tests beside the package in `tests/`.
- Preserve per-customer sequence checks, balance invariants, and AdminCap authorization for account creation and settlement.
- Update Signer function-readiness tests when public module functions or parameter types change.
- Building and testing do not publish or upgrade a package. Do not publish, transfer AdminCap, or submit a live transaction without an explicit request and a verified network/configuration.
- Treat `Published.toml`, `Move.lock`, package IDs, and deployed ABI as release artifacts; coordinate changes with the Signer and E2E runbook.
