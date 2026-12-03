<!-- BEGIN:nextjs-agent-rules -->

## This is NOT the Next.js you know

This version has breaking changes — APIs, conventions, and file structure may all differ from your training data. Read the relevant guide in `node_modules/next/dist/docs/` (resolved from this file's directory; in monorepos the `next` package may not be visible from the repo root) before writing any code. Heed deprecation notices.

This block is written and re-added by `next dev` — verify at `node_modules/next/dist/server/lib/generate-agent-files.js`. Removing it from a diff only re-creates the uncommitted change; committing it with your work keeps the tree clean.

<!-- END:nextjs-agent-rules -->

## OctaPoint Portal

- Run `npm ci`, `npm run lint`, and `npm run build` from `frontend/` after UI changes.
- Use `lib/api.ts` and `apiFetch` for Core requests so bearer-token handling and API errors stay consistent. `NEXT_PUBLIC_API_URL` selects the Core endpoint; the default is `http://localhost:8080`.
- Treat frontend role checks as presentation only. Backend controllers must enforce tenant ownership, approval state, and Staff read-only access.
- Never place Sui private keys, Signer tokens, API master keys, or merchant API secrets in browser storage or public `NEXT_PUBLIC_*` variables.
- Keep merchant transaction writes idempotent and display asynchronous settlement states; a successful frontend build does not prove API connectivity or Sui settlement.
