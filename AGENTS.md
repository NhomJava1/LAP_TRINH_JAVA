# Repository Guidelines

## Project Structure & Module Organization

OctaPoint is a multi-tenant credit platform. `backend/` contains the Java 25 Spring Boot core and Flyway migrations. `frontend/` is the Next.js merchant/admin portal. `sdk-ts/` and `sdk-java/` provide merchant clients; `mcp-server/` exposes MCP tools. `signer/` submits Sui transactions, and `contracts/octapoint_move/` contains the Move package and tests. Architecture, API, setup, and test documentation lives in `docs/`.

## Build, Test, and Development Commands

Run each command from its module directory:

```sh
# backend/
mvn --batch-mode verify
# sdk-java/
mvn --batch-mode test
# sdk-ts/, mcp-server/, signer/
npm ci && npm test && npm run build
# frontend/
npm ci && npm run lint && npm run build
```

From the repository root, start local services with `docker compose up -d --build postgres redis signer core`; configure required values from `.env.example` first. Run Move checks with `sui move build` and `sui move test` in `contracts/octapoint_move/`.

## Coding Style & Naming Conventions

Use four spaces for Java and two spaces for TypeScript/TSX. Follow existing package boundaries and Spring dependency direction. Java types and methods use `PascalCase`/`camelCase`; TypeScript functions and variables use `camelCase`, React components use `PascalCase`, and tests use descriptive `.test.ts` or `*Test.java` names. Run the module's formatter/linter when available; `frontend` uses ESLint.

## Testing Guidelines

Add focused tests beside the code they cover. Backend tests use JUnit 5, Spring Boot test support, and ArchUnit. TypeScript tests use Node's test runner through `tsx`; MCP and Signer tests cover protocol and transaction-builder behavior. Preserve HMAC test vectors when changing authentication or SDK signing.

## Commit & Pull Request Guidelines

Use `SCRUM-<number>: <imperative summary>` for commits and PR titles, for example `SCRUM-47: harden settlement retry`. Work on `feature/SCRUM-<number>-<short-description>` branches and target `develop`; `main` and `develop` are protected. PRs should describe behavior and validation, link the Jira ticket, include screenshots for portal changes, and confirm that no secrets, private keys, or real `.env` files are committed.

## Security & Configuration Tips

PostgreSQL is the business source of truth; Redis provides HMAC nonce and rate-limit protection. Keep tenant scope server-side, separate idempotency keys from replay nonces, and fail closed when Redis is unavailable. Treat Sui settlement as asynchronous and configure real Signer credentials only outside committed files.
