# Java SDK Agent Guide

- Build and test with `mvn --batch-mode test` from `sdk-java/` using Java 25.
- Keep the SDK independent of Spring and backend internals; changes to public request/response types must remain compatible with the documented API.
- Preserve HMAC canonicalization and test vectors when changing `HmacSigner` or request signing.
- Never hardcode merchant API secrets or print them in errors/logs. Examples must use placeholders and an explicitly configured test environment.
- Keep focused tests beside the client behavior they cover.
