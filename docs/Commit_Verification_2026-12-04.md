# Pre-push verification — 2026-12-04

Scope: commit completed backend fixes, demo tooling and documentation on `dev-hoangminh`. Current uncommitted `frontend/` changes and the 2026-12-04 frontend UI/auth plans/specs are intentionally excluded while frontend editing continues. Existing frontend commits already in branch history are retained.

## Fresh checks

- Backend `mvn --batch-mode verify`: 38 tests, zero failures/errors/skips. PostgreSQL migration and Redis integration tests ran against two disposable containers with dedicated test ports. Both containers were removed afterward; existing application containers/data were preserved.
- Java SDK `mvn --batch-mode test`: 3/3 passed.
- TypeScript SDK: 14/14 passed; build passed.
- MCP: 8/8 passed; build passed.
- Signer: 6/6 passed; build passed.
- Sui Move build and tests in the existing CLI image: 6/6 passed, no publish or live transactions.
- Demo JavaScript syntax, Python browser-script syntax and PowerShell parser checks passed.
- Base + demo Docker Compose configuration validated against `.env.example`.
- Staged diff whitespace checks passed. Staged paths exclude frontend source and real environment files; credential-pattern scanning found no private-key/token patterns.

Frontend tests/build were not rerun in this publication step because the user is actively editing it. The proposal audit's earlier frontend verification refers to its own earlier run and working-tree state. No new live Sui transaction, package publish, browser acceptance or load test was performed in this publication step.

## Release sequence

Open PR `dev-hoangminh` -> `develop`, then PR `develop` -> `main`. Creating these PRs does not merge either branch. The second PR initially represents the existing remote develop branch and receives the first PR's changes only after that PR is merged. Hosted CI must be assessed on the resulting PR commits.

Read-only review found no critical/important issues. Minor limitation: the optional browser demo script uses a simpler .env parser than the Node demo configuration; use plain KEY=value entries without inline comments for that script.

