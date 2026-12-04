# CI Agent Guide

- Keep CI toolchains aligned with the repository: Java 25 and Node.js 22.
- For changes in a module, run the same build/test command used by its workflow before changing the workflow.
- Keep backend `verify`, SDK/MCP/Signer tests and builds, frontend lint/build, and Docker Compose build as separate diagnostic steps.
- Do not add production credentials to workflow files or logs. Live Sui acceptance must use an explicitly configured test environment and must not run on ordinary pull requests.
