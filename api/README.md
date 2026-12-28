# StoryTags API development

This build binds to loopback for development. Keep it private until the rate policy and production object storage are in place. It uses PostgreSQL and a local ciphertext directory. There is no cloud upload or automatic fallback from a remote store.

1. Copy `.env.example` to `.env` in the repository root. Set both passwords and run `docker compose up -d postgres`.
2. From `api` with JDK 21, run `./mvnw spring-boot:run` or `.\mvnw.cmd spring-boot:run` on Windows. Flyway initializes the schema.
3. Run `./mvnw test` with Docker to exercise PostgreSQL. For the focused tests without Docker see [AGENTS.md](../AGENTS.md).

The default single-host development directory is `api/.storytags-blobs/` when started from `api`. Use an application-private directory outside any web root. An absolute `STORYTAGS_BLOB_DIR` environment variable overrides it. Only use `STORYTAGS_STORAGE=memory` with disposable test databases. Restarting a memory store loses the objects.

## Upload and fetch

Follow the [API contract](../docs/api/openapi.yaml). Register the SHA-256 digest of the 32 raw token bytes. Send the independent token as an unpadded base64url bearer on owner operations. Keep the viewing key in the browser. No tokens or media belong in URLs or logs.

PUT and GET use `/api/v1/tags/{id}/blobs/{kind}` and `application/octet-stream`. Use the exact lowercase UUIDv4 returned when creating the draft. The encrypted body includes the IV and authentication tag. Minimum size is 29 bytes. The inclusive maxima are 10,485,760 bytes for audio, 3,145,728 for photo and 65,536 for meta. No media sniffing or decryption occurs.

The local adapter streams to a private staging file before renaming it to the final object. Interrupted or oversized uploads remove staging data. A per-tag database lock serializes writes and deletion. A stored length and SHA-256 digest protect immutable retry semantics. A successful final PUT reports `StoryTags-State: PUBLISHED`. GET checks the manifest size before sending data, then checks the digest before releasing the final chunk. Discard incomplete responses. Authenticate the entire ciphertext in the browser before using it.

DELETE commits withdrawal before storage cleanup. A 202 means cleanup remains pending. Repeat DELETE or await the scheduled sweep. Cleanup checks every possible key, including undeclared and orphaned slots, before deleting rows and releasing capacity. The worker runs on startup and every 15 minutes, with a delayed follow-up sweep for late writes.
