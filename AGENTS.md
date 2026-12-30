# AGENTS.md — StoryTags

Read this file fully before changing anything. If a rule here conflicts with a request, stop and ask.

## 1. What we are building
**StoryTags** is a free web app (PWA) that lets a family attach a recorded story to a physical object (a photo frame, a saree, a tool).
A creator records a story (guided by prompt cards), the app encrypts it **in the browser**, and produces a link + QR sticker.
Anyone who scans the QR opens a web page (no app install, no sign-up) and hears the story, with the photo and optional captions.

Users: elders telling stories, adult children who record them, relatives who scan tags.
**Time box: 12 days total.** Scope is deliberately small; see section 13 for what is cut.

**Languages: all of them.** A story can be recorded in any language, because it is audio plus Unicode text.
- The story-language picker lists every language (full ISO 639-1 list, with native names, searchable). Never restrict it to a short list.
- Titles, notes, custom prompts and any text the user types must accept any Unicode script, including right-to-left scripts.
- Prompt cards ship in a starter set of languages (English plus a few more) and **fall back to English** for others; users can always write their own prompt in any language.
- The interface is translated only where a locale file exists; otherwise it falls back to English. Locale files are plain JSON so anyone can contribute a new language without code changes.

## 2. Non-negotiable rules (security and privacy)
1. **Client-side encryption.** Audio, photos and story metadata are encrypted in the browser with AES-256-GCM (WebCrypto) before upload. The server only stores ciphertext.
2. **The key never leaves the browser.** It lives only in the URL fragment (`#k=...`) and in the owner's local storage. Never send it to the server, never log it, never put it in query strings, analytics or error reports.
3. **No third-party scripts, trackers or analytics** in the viewer or creator pages.
4. **No personal data in logs.** Do not log IP addresses, user agents, tag keys, owner tokens or blob contents.
5. **Scan counting is aggregate only** (tag id + day + count). No IP, no device data.
6. **Recording consent:** the creator UI must show a consent notice before recording another person.
7. **Owner can delete a tag at any time;** deletion removes the database rows and the stored blobs.
8. Every public endpoint is rate limited and has size limits.
9. Never commit secrets. Use environment variables and `.env.example`.
10. Do not add a paid service or a dependency that needs a credit card.

## 3. Tech stack (do not change without asking)
- **Web:** React + Vite + TypeScript, vite-plugin-pwa (service worker), Vitest + Testing Library, Playwright, pdf-lib, qrcode. (Sticker text is drawn on a canvas with the device's own fonts and embedded as an image, so every script renders without bundling fonts.)
- **API:** Java 21, Spring Boot 3, Spring Security (stateless owner-token filter), Spring Data JPA, Flyway, PostgreSQL, S3-compatible storage via AWS SDK v2 (MinIO locally, a free S3-compatible service in production).
- **Tests:** JUnit 5 + Testcontainers (API), Vitest (web), Playwright with fake media devices (E2E).
- **Tooling:** Docker Compose for local Postgres and MinIO, GitHub Actions for CI.
- Dev machine: Windows 11, Intel i5 (13th gen), 16 GB RAM, integrated graphics. Avoid heavy local models or GPU needs.

## 4. Repository layout
```
/web          React PWA (creator + viewer)
/api          Spring Boot service
/docs         requirements, threat model, ADRs, API contract, test plan
/evidence     Codex Evidence Pack (see section 10)
/.github      CI workflows
docker-compose.yml
AGENTS.md
```

## 5. Commands (keep this section accurate; update it when scripts change)
```
# infrastructure (repo root, Docker running)
# First copy .env.example to .env and fill both passwords. The API reads ../.env.
docker compose config --quiet        # validate configuration
docker compose up -d                 # Postgres + MinIO

# web (run inside /web, Node 22.13+)
npm ci                               # install the locked dependencies
npm run dev
npm run lint
npm run typecheck
npm test                             # Vitest
npm run build                        # production bundle and service worker
npx playwright install chromium      # once before browser tests
npm run test:e2e                     # Playwright Chromium at 320, 375, 768 and 1280px
# CI also sets STORYTAGS_LIVE_API=1 with a disposable API on port 8080 for real publication tests.

# api (run inside /api, JDK 21, use .\mvnw.cmd on Windows)
./mvnw spring-boot:run
./mvnw test-compile                  # javac lint and typecheck, including tests
./mvnw test                          # includes PostgreSQL Testcontainers, Docker required
./mvnw test "-Dtest=FrameStreamTest,LocalBlobStoreTest,BlobHttpTest,StoryTagsApplicationTest,RateLimitsTest,RateLimitHttpTest"  # no Docker
```
Before saying a task is done, run lint, typecheck and the relevant tests, and report the results.

## 6. Coding standards
- TypeScript strict mode. No `any` without a comment explaining why.
- Keep crypto in one module (`web/src/crypto/`). No other file may call `crypto.subtle` directly.
- Keep functions small and pure where possible. Prefer clear names over comments.
- API: REST under `/api/v1`, JSON for metadata, `application/octet-stream` for ciphertext. Validate every input. Return consistent error bodies (RFC 7807 problem details).
- Database changes only through Flyway migrations. Never edit an applied migration.
- UI: large touch targets (at least 48px), high contrast (WCAG AA), visible focus, keyboard support, respect `prefers-reduced-motion`, text must scale to 200%.
- UI strings live in `web/src/i18n/<bcp47>.json` (start with `en.json`). Missing keys and missing locales fall back to English. Machine-written or unreviewed translations must carry `"needsReview": true`.
- The language list is generated from `Intl.DisplayNames` plus a static ISO 639-1 table (native names included). No external fonts, CDNs or translation services (privacy rule 3). Support `dir="rtl"` for right-to-left scripts and test with one RTL language.

## 6A. Mobile-first, one responsive web app (phone AND desktop)
The same web app must work well on phones and on desktop. Most users are on phones, so **design for a phone screen first, then scale up**.
- **Targets:** Android Chrome, iOS Safari (primary); desktop Chrome, Edge, Firefox, Safari (supported). Minimum width 320px; test at 375px (phone), 768px (tablet) and 1280px (desktop).
- **Creator flow works fully on a phone:** pick prompt, record, take or choose a photo, encrypt, publish, share link, view QR. Printing the sticker sheet is a desktop-friendly extra, but a phone must at least download the PDF.
- **Viewer works fully on a phone and on desktop:** one large Play button (users must tap to start audio), readable text, works offline after the first visit.
- **Layout:** responsive CSS (flex/grid, relative units, no fixed pixel widths for containers), no horizontal scrolling, touch targets at least 48px, no hover-only interactions, safe-area insets respected on phones with notches.
- **Recording on phones:**
  - Microphone access requires a secure context (HTTPS). `localhost` works on the same machine only; testing from a phone needs an HTTPS preview or tunnel.
  - Choose the recording format at runtime with `MediaRecorder.isTypeSupported`; store the MIME type in the encrypted metadata.
  - The viewer must check `canPlayType`; if the device cannot play the stored format, convert in the browser or show a clear message. A story recorded on Android must play on iPhone and the reverse; this is a required test.
  - Recording can be interrupted (screen lock, tab switch, incoming call): request a screen wake lock where supported, keep recorded chunks in memory, warn the user not to lock the screen, and let them resume or save what was captured.
  - Cap recordings at 10 minutes and files at the size limits in the API contract.
- **Photos:** allow choosing from the gallery or taking a picture (`<input type="file" accept="image/*" capture>` behaviour must be tested on a real phone); resize on the client.
- **Do not use** desktop-only APIs without a fallback, and do not assume a mouse.

## 7. Testing requirements
- Every crypto function has tests: round trip, wrong key fails, tampered ciphertext fails, wrong associated data fails, IV is never reused.
- Every API endpoint has an integration test covering success, validation failure, auth failure and rate limit.
- E2E test: create a tag, record (fake audio), publish, open the link in a fresh browser context, play the story. Run it in both a phone-sized viewport (emulated touch) and a desktop viewport.
- Manual real-device test (required before release): record on an Android phone and play on an iPhone, and record on an iPhone and play on Android; also on desktop. Record results in `docs/device-matrix.md`.
- Add a regression test for every bug fixed.
- Do not weaken or delete a test to make the build pass. If a test is wrong, explain why in the commit message.

## 8. Definition of done (for every task)
- Code compiles, lint and typecheck pass, tests pass.
- New behaviour has tests, and the UI was checked at 375px and 1280px widths.
- No secrets, no debug logging of sensitive data.
- Docs and this file updated if commands, structure or rules changed.
- A one-line entry added to `/evidence/TASK_LOG.md` (see section 10).
- Commit message follows Conventional Commits (`feat:`, `fix:`, `test:`, `docs:`, `chore:`, `refactor:`).

## 9. How Codex should work in this repo
- **Plan first for anything larger than a small change.** Write the plan, list the files you will touch, then wait for approval when asked.
- Work in small, reviewable steps; one task per branch (`feat/<topic>`); never commit to `main` directly.
- Prefer the smallest change that satisfies the task. Do not refactor unrelated code.
- Ask before adding a dependency; explain why and what the alternative is.
- If an API, library behaviour or browser feature is uncertain, say so and check the official documentation instead of guessing.
- Never invent test results. Paste real command output summaries.
- When you finish, summarise: what changed, files touched, tests run and results, risks, follow-ups.

## 10. Evidence Pack (contest requirement; verify the official format)
Keep `/evidence` up to date as you work:
```
/evidence/INDEX.md         overview and links
/evidence/TASK_LOG.md      one row per Codex task (stage, model, reasoning effort, why, result)
/evidence/MODEL_POLICY.md  which model/effort for which kind of task, and why
/evidence/01-understand/ ... /08-automate/   artefacts for each lifecycle stage
```
Lifecycle stages used (rename to the official labels once confirmed): Understand, Plan, Design, Build, Test, Review, Deploy, Automate.

## 11. Model and reasoning-effort policy
- **High or highest effort:** architecture, threat modelling, crypto design, security review, hard debugging.
- **Medium effort:** normal feature work, API endpoints, UI components, test writing.
- **Low or minimal effort:** renames, formatting, copy changes, simple config, docs typos.
- Always record the model and effort used in `TASK_LOG.md` with a one-line reason.

## 12. Review guidelines (used by `/review` and pull request reviews)
Flag as high priority:
- any place a key, token or plaintext could be logged, transmitted or stored on the server;
- any use of `crypto.subtle` outside `web/src/crypto/`, reused or predictable IVs, missing authentication on ciphertext;
- endpoints missing auth, rate limiting or size limits; unbounded reads; path traversal in storage keys;
- missing deletion of blobs when a tag is deleted or expires;
- third-party network calls from the viewer page;
- accessibility regressions (contrast, focus, touch targets, missing labels);
- tests that were removed, skipped or weakened.
Flag as medium: missing tests, unclear naming, duplicated logic, undocumented behaviour changes.

## 13. Out of scope for the MVP
Accounts with passwords, cross-device sync, payments, social features, video, server-side transcription, any analytics, PIN-protected tags, captions or transcription, hourly-job tuning, and fully translated UIs for every language (a fallback to English is acceptable).

### Cut order if time runs short (cut from the top)
1. Photo upload resize options and polish.
2. Report endpoint and rate-limit tuning (keep basic size limits).
3. Offline caching of already-visited tags (keep a basic service worker).
4. Extra prompt-card groups and extra UI locales.
Never cut: client-side encryption, deletion, the viewer, tests for crypto, the Evidence Pack.
