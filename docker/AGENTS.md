# Docker Agent Guide

- Validate Compose edits with `docker compose config` and build the affected services before changing runtime behavior.
- Keep PostgreSQL, Redis, Signer, and Core readiness dependencies explicit. Do not treat container start order as health readiness.
- Keep secrets in ignored local environment files; `.env.example` contains placeholders only. Never copy a real `.env` into source control or print its values.
- Do not run `docker compose down -v`, delete volumes, or alter a legacy database to bypass a migration failure. Use a dedicated test database and preserve existing data.
- Pin or deliberately review base images and Sui CLI/framework versions when changing reproducibility or deployment behavior.
