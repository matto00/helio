## Standing Constraints

- [C1] Never read, cat, grep, source or print any .env file or scripts/concertino/.concertino.env; no env-dumping commands; never read /proc/*/environ.
- [C2] Quoted heredocs only (<<'EOF'); separate Write/Edit calls for every file edit (tasks.md checkboxes included); no python/sed in-place edits.
- [C3] No pkill/pgrep/killall; exact PIDs only; stop servers with stop-servers.sh.
- [C4] jest 3 workers, Playwright 2 workers total, sbt runs start with exactly `nice -n 19 sbt -J-Xmx3g`, no shell redirect.
- [C5] Bash timeout 600000; sbt test shards small enough to finish under it.
- [C6] Lane-private DB helio_hel1858 (jdbc:postgresql://localhost:5432/helio_hel1858?user=$USER) exported in the SAME command as start-servers.sh, Playwright, e2e cleanup and DB-touching jest/hook runs.
- [C7] Red first with mutations: record and COMMIT the red run (.txt) before implementation code.
- [C8] Scratch only in /home/matt/Development/helio/.concertino/scratch/HEL-1858/; TMPDIR for git hooks only: /tmp/claude-1000/-home-matt-Development-helio/178232e2-92a2-44f9-8fb7-656468a7b746/scratchpad/HEL-1858.
- [C9] Never print a PAT, refresh token or session cookie value in logs, evidence or reports; tests mint their own.
- [C10] Do not touch OAuthStateRepository, OAuth routes, OAuthCallbackPage.tsx, LoginThrottle.scala, CorsExposeApiBase.scala or source-read-limit files (HEL-1857/HEL-1987); park and report if needed.
- [C11] No prod, release, concertino sync or MCP deploy. A permission refusal parks; never retry it another way.
- [C12] Any file this change creates or grows past ~400 lines is split in this change.

### Backend

- [x] 1.1 Add `DefaultExpiryDays = 90` and `MaxExpiryDays = 365` to the `ApiTokenService` companion (design D2).
- [x] 1.2 `ApiTokenService.create`/`revoke`: return `ServiceError.Forbidden` when `user.tokenId.isDefined`, before any validation or repository call (D1).
- [x] 1.3 `RequestValidation.validateCreateApiTokenRequest`: reject `expiresInDays > MaxExpiryDays` with a message naming the maximum (D2).
- [x] 1.4 `ApiTokenService.create`: absent `expiresInDays` → `DefaultExpiryDays`; update `ApiTokenProtocol`/`ApiTokenRoutes` doc comments.
- [x] 1.5 Migration `V<next>__cap_api_token_expiry.sql` with `NO FORCE`/`UPDATE`/`FORCE` RLS bracket (D3); take the next free V from origin/main.
- [x] 1.6 Update `schemas/auth/` API token request schema (default 90, maximum 365).

### helio-mcp

- [x] 2.1 `oauth/patCheck.ts`: probe `GET /api/auth/me`; update its header comment (D4).
- [x] 2.2 `src/testing/httpHarness.ts` and `scripts/measureHttpMemory.ts`: liveness stubs answer `/api/auth/me` (D4).
- [x] 2.3 `verify.ts`/`verifyFixtures.ts`: remove `mintRunToken` and the token teardown; run the MCP server under `HELIO_PAT` directly; ledger teardown unchanged (D5).
- [x] 2.4 Docs: helio-mcp README, `httpErrors.ts`/`config.ts` hint text, `docs/agent-native.md`, `scripts/agent/README.md` and `scripts/agent/_lib.sh` comments say tokens are created with a session (Settings); rewrite the broken mint examples (`docs/agent-native.md:46-51,65`, `scripts/agent/README.md:20-25`), `helio-mcp/README.md:34,577`, `src/config.ts:7,95`, `httpApp.test.ts:240`, and `verify.ts`'s header comment (design-gate round 2 notes).
- [x] 2.5 `schemas/auth/` create-response schema: `expiresAt` non-null for create (list stays nullable for legacy rows).

### Frontend

- [x] 3.1 `ApiTokensSection.tsx`: show each token's expiry date, or "Never expires" for `null` (D6).
- [x] 3.2 `types/apiToken.ts`: correct the "Settings never sends expiresInDays / non-expiring" comment.

### Docs

- [x] 4.1 CLAUDE.md key endpoints: add `/api/tokens` (session-only create/revoke, 90/365 expiry, GET PAT-readable) and the probe change.

### Tests

- [x] 5.1 Red: backend route spec through the full routes (D7a) committed failing against unmodified code, as .txt.
- [x] 5.2 Backend validation/service unit tests: default 90, 365 accepted, 366 → 400 with no row, PAT create/revoke → 403 with no audit event; flip `ApiTokenAuthSpec.scala:57-68` to assert the 90-day date.
- [x] 5.3 Migration RLS probe on the lane DB as a non-BYPASSRLS owner role: red without `NO FORCE` (rows not capped: 0 rows or a policy error, record which), green with it (D3); save as evidence.
- [x] 5.3a Update `CredentialSurfaceEnumerationSpec.scala:108`'s `patCheck.ts` justification to `GET /api/auth/me`; run that spec.
- [x] 5.4 helio-mcp unit tests: `patCheck` calls `/api/auth/me` and never `/api/tokens`; status mapping unchanged.
- [x] 5.5 Frontend jest for `ApiTokensSection`: expiry date, "Expired" and "Never expires" rendering.
- [x] 5.6 Seam: `npm run build` in helio-mcp, record that `dist/oauth/patCheck.js` has `/api/auth/me` and no `/api/tokens`, then run `e2e/oauthConnector.ts` against the lane backend (D7b); save output.
- [x] 5.6a Harness: red = unmodified `verify` harness against the modified backend fails `mint token failed: HTTP 403`; green = `npm run verify:isolated` exits 0 with teardown and bootstrap revoke confirmed (D5); save both.
- [x] 5.7 Mutation checks: remove the `tokenId` guard, the max check, and the default each, and show the matching test fails.
- [x] 5.8 Full gates: backend shards for auth/api token specs, helio-mcp `npm test`, frontend lint/typecheck/jest, pre-commit hook.
