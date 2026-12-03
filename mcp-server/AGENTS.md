# MCP Server Agent Guide

- Run `npm ci`, `npm test`, and `npm run build` from `mcp-server/`; use `npm run typecheck` for a fast type-only check.
- Keep the MCP server as an adapter over the TypeScript SDK. Do not duplicate HMAC signing or settlement logic here.
- Read-only tools must remain read-only. Write tools must keep their explicit human-confirmation flow and must not silently submit a credit or redemption.
- Validate tool inputs and return bounded, useful errors without exposing tokens, API secrets, private keys, or raw credentials.
- Update protocol tests and `docs/SDK_and_MCP_Guide.md` when a tool name, schema, or confirmation behavior changes.
