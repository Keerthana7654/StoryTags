# StoryTags API development

This build binds to loopback for development. Keep it private until production object storage is in place. It uses PostgreSQL and a local ciphertext directory. There is no cloud upload or automatic fallback from a remote store.

1. Copy `.env.example` to `.env` in the repository root. Set both passwords and run `docker compose up -d postgres`.
2. From `api` with JDK 21, run `./mvnw spring-boot:run` or `.\mvnw.cmd spring-boot:run` on Windows. Flyway initializes the schema.
3. Run `./mvnw test` with Docker to exercise PostgreSQL. For the focused tests without Docker see [AGENTS.md](../AGENTS.md).

The default single-host development directory is `api/.storytags-blobs/` when started from `api`. Use an application-private directory outside any web root. An absolute `STORYTAGS_BLOB_DIR` environment variable overrides it. Only use `STORYTAGS_STORAGE=memory` with disposable test databases. Restarting a memory store loses the objects.

## Upload and fetch

Follow the [API contract](../docs/api/openapi.yaml). Register the SHA-256 digest of the 32 raw token bytes. Send the independent token as an unpadded base64url bearer on owner operations. Keep the viewing key in the browser. No tokens or media belong in URLs or logs.

PUT and GET use `/api/v1/tags/{id}/blobs/{kind}` and `application/octet-stream`. Use the exact lowercase UUIDv4 returned when creating the draft. The encrypted body includes the IV and authentication tag. Minimum size is 29 bytes. The inclusive maxima are 10,485,760 bytes for audio, 3,145,728 for photo and 65,536 for meta. No media sniffing or decryption occurs.

The local adapter streams to a private staging file before renaming it to the final object. Interrupted or oversized uploads remove staging data. A per-tag database lock serializes writes and deletion. A stored length and SHA-256 digest protect immutable retry semantics. A successful final PUT reports `StoryTags-State: PUBLISHED`. GET checks the manifest size before sending data, then checks the digest before releasing the final chunk. Discard incomplete responses. Authenticate the entire ciphertext in the browser before using it.

DELETE commits withdrawal before storage cleanup. A 202 means cleanup remains pending. Repeat DELETE or await the scheduled sweep. Cleanup checks every possible key, including undeclared and orphaned slots, before deleting rows and releasing capacity. The worker runs on startup and hourly. It withdraws drafts at or past their 24-hour deadline, retries failed deletions and checks for late writes on the first sweep at least 15 minutes after removal. Uploads stop at the deadline even between sweeps. Published stories have no deadline.

## Rate limits and reports

The contract lists rolling 60-second limits per client and route. Tag operations also have a per-client, per-tag limit. A 429 response includes the number of seconds to wait in Retry-After. Each route has room for 4,096 active clients and 4,096 client/tag pairs. When full, a new bucket must wait for an idle slot. Buckets contain only a process-keyed address digest, optional tag ID and timestamps. Idle entries are swept every minute. Restarting the process resets limits. Instances do not share buckets.

The server uses the connection peer and ignores forwarded headers. Behind a reverse proxy, clients will share the proxy's bucket. Enforce individual limits at a trusted edge before such a deployment. Disable request and address logging at the edge too.

POST /api/v1/report takes a JSON object with tagId and category. POST /api/v1/tags/{id}/report takes only category. Both accept abuse, privacy, rights or other, share 12 reports per client and 3 per client/tag per minute, and return 204 for an accepted report. The transaction sets tags.needs_review and increments only the category total. The flag is private. Reports never hide or expire a published story.
