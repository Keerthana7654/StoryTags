# Creator wizard

Start PostgreSQL and the API using [the repository commands](../../../AGENTS.md), then run `npm ci` and `npm run dev` in `web`. Vite proxies `/api/v1` to the API on loopback port 8080. For a phone test, use a trusted HTTPS origin with the web and API paths on the same host. Serve direct `/t/{id}` navigation through the web app.

## Create and share

1. Enter a title and search by code, English or native name. A custom language is also accepted. Optional camera and gallery inputs re-encode a JPEG with a maximum long edge of 1600 pixels. The example radio is never uploaded.
2. Choose a prompt, write a question, or speak freely. English prompts cover missing translations. Confirm consent to activate recording.
3. Keep the tab open and the screen unlocked. The recorder prefers WebM/Opus, then MP4/AAC, probes container alternatives and can let the browser negotiate. It requests 96 kbps. A ten-minute take at the requested rate would use about 7.2 MB before framing and container overhead. The recorder counts active time and checks captured bytes separately.
4. Review the take, edit details or add a note. Re-recording keeps the previous take until the new one succeeds. A hidden tab or muted track pauses capture. A disconnected microphone ends the take so the available chunks can be checked and saved. Chunks live in memory. Closing or reloading the page can lose an unpublished story.
5. Publish to create a draft and upload ciphertext. Wait for the server to confirm publication. The complete link, QR and six-sticker PDF grant listening access. Share them only with intended listeners.

## Browser and API boundary

The browser stores a random owner token in `storytags.owner.v1` and the local viewer fragment in `storytags.key.{id}`. Registration sends a digest of the raw token. Authenticated writes use the bearer token. Only the browser sees the viewer key. Clearing site data removes these local credentials.

Encrypted metadata contains title, story language, note, prompt, duration in milliseconds, actual recording MIME type and, when present, the photo MIME type. Retry in the same review session reuses the original ciphertext. Each encrypted frame includes 28 bytes of overhead. See the [contract](../../../docs/api/openapi.yaml) and [crypto format](../crypto/README.md).

## Verification

Run `npm run lint`, `npm run typecheck`, `npm test`, `npm run build` and `npm run test:e2e` in `web`. The creator Playwright tests use fake microphone input and generated image fixtures. The retry tests intercept API calls. They exercise real browser encryption, a lost response, the downloaded PDF and playback in a fresh context. With `STORYTAGS_LIVE_API=1`, Playwright also publishes a no-photo story through Spring Boot on loopback port 8080 and plays it in a fresh browser. Use a disposable database and storage directory for this run. CI starts both on an isolated runner.

Before release, test with real camera and gallery pickers, device sleep and phone calls, a full ten-minute recording, physical QR scans, and playback across Android Chrome, iPhone Safari and desktop. Emulated results cannot establish those outcomes.
