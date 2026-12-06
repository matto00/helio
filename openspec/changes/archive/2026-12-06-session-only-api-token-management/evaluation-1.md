## Evaluation Report — Cycle 1 (evaluation-1.md)

Reviewed HEAD: e317e6f158fc846dc13537dea779eb8672f15c26 (base 17e458bdb04f9cb1b3ab0cf402c59e23c2f60bf6, resolved live; origin/main has not moved past it).

### Phase 1: Spec Review — PASS
Issues: none blocking.

- AC1 (session-only create/revoke, PAT gets 403): met. `ApiTokenService.create`/`revoke` refuse when `user.tokenId.isDefined`, before validation and before any repository call. I checked this on the running lane backend (:10197) with a real minted PAT. PAT `POST /api/tokens` returned 403 with "Creating or revoking API tokens requires signing in", and the token count did not change. PAT `DELETE` of another token returned 403, and of itself 403. Session `DELETE` returned 204. Evidence: `/home/matt/Development/helio/.concertino/runs/HEL-1858/evidence/.eval1-shots/live-probe.txt`.
- AC2 (default and maximum expiry): met. On the live backend, absent `expiresInDays` gave 90 days, 365 gave 201 with 365 days, 366 gave 400 "expiresInDays must be at most 365", and 0 gave 400. The response schema now makes `expiresAt` required.
- AC3 (liveness probe off token listing): met. `patCheck.ts` probes `/api/auth/me`. After a fresh `npm run build`, `dist/oauth/patCheck.js` contains `/api/auth/me` twice and `/api/tokens` zero times. Live PAT `GET /api/auth/me` returns 200 (body keys createdAt, email, id, preferences, tier, with no token data). A revoked PAT gets 401.
- GET `/api/tokens` and `/api/mcp-refresh-families` still accept a PAT. Live PAT `GET /api/tokens` returned 200, and the spec covers the PAT refresh family returning 201.
- The optional AC4 (`mcp` scope) is deferred to a follow-up by owner ruling. That is not a silent reinterpretation.
- All tasks are checked and match the diff. I found no scope creep.
- The `mcp-verify-harness` MODIFIED delta's requirement header matches the base spec's "Harness cleans up everything it creates, by exact id". The new text (no mint or revoke, plus the isolated runner's bootstrap revoke) matches `verify.ts`/`verifyFixtures.ts`, and `isolatedAuth.ts` already mints and revokes with a session.
- Every other `POST`/`DELETE /api/tokens` caller in the repo authenticates with a session cookie: e2e, helio-mcp e2e, `isolatedAuth.ts`, landing-captures and the backend specs. I grepped them all, so no caller is broken.
- Constraints C1–C12 are honoured. No HEL-1857 or HEL-1987 files were touched. No source file was created over 400 lines or grown past 400 (the largest new file is ApiTokenSessionOnlySpec.scala at 229 lines).
- The CLAUDE.md `/api/tokens` entry is accurate against the code and my live probe. The doc recipes use the correct CSRF header name (`X-Helio-Requested-With`, AuthDirectives.scala:213).

### Phase 2: Code Review — PASS
Gates, each run fresh by me in WORKTREE_PATH:
- `npm run lint` exited 0. `npm run format:check` exited 0. `npm run typecheck` exited 0.
- `npm test` with 3 workers on the lane DB exited 0: root 127 suites / 1297 tests, frontend 1100 suites / 11391 tests.
- `npm --prefix frontend run build` exited 0. The helio-mcp `npm run build` exited 0.
- Backend testOnly shards with `nice -n 19 sbt -J-Xmx3g` on lane DB helio_hel1858:
  - ApiTokenSessionOnlySpec, ApiTokenAuthSpec, CredentialSurfaceEnumerationSpec, McpRefreshFamilyRoutesSpec, HookRoutesSpec: 67 passed, 0 failed.
  - AuditMutationInstrumentationRefreshSpec, AuditMutationInstrumentationBatchAndActorSpec, MalformedBodyNoEchoSpec, SourceFetchBudgetSpec, `*RequestValidation*`, `*ApiToken*`: 119 passed, 0 failed.
  - I did not run the full `sbt testFull`, because the brief requires small shards under the Bash timeout. The shards cover every spec that touches `/api/tokens`.
- `check:scala-quality`, `check:no-credential-leak`, `check:schemas`, `check:openspec`, `check:spec-structure`, `check:helio-mcp-types` and `check:tokens` all exited 0.
- V153 migration:
  - V153 is the next free number: origin/main's highest migration is V152__login_attempts.
  - The lane DB's flyway history shows V153 applied successfully, and `api_tokens` still has relforcerowsecurity = t.
  - I ran my own RLS probe in a throwaway schema as a NOSUPERUSER NOBYPASSRLS owner role, using the exact V153 file through `\i`. The unbracketed UPDATE fails with `unrecognized configuration parameter "app.current_user_id"` and caps no rows. The V153 body runs UPDATE 2: the null-expiry and +1000-day rows are capped at 365 days, the +30-day and already-expired rows are untouched, and FORCE is restored. This matches the executor's evidence.
- The `RequestValidation` import of `services.auth.ApiTokenService` follows existing precedent (AuthDirectives and RateLimitDirective import the same object). Constants are named, not magic values.
- Tests are meaningful. Red was committed first (27be95e25, 7 failures recorded). The mutation evidence shows each of the guard, the maximum and the default is caught.

Issues: none blocking.

### Phase 3: UI Review — FAIL
Checked in the running app on :7290 as a throwaway user. The browser was confirmed on port 7290 with no open dialog. No console errors appeared after login. The one 401 on `/api/auth/me` came before login on `/login` and was expected.

- Happy path works: creating a token in Settings shows its 90-day expiry in the new column. I seeded a legacy null-expiry row and an expired row in the lane DB. They render "Never expires" and "Expired". The "Expires" columnheader is accessible.
- At 1440, 1100 and 768 the table fits its card, in both light and dark. Persisted screenshots:
  - `/home/matt/Development/helio/.concertino/runs/HEL-1858/evidence/.eval1-shots/tokens-dark-1440.png`
  - `/home/matt/Development/helio/.concertino/runs/HEL-1858/evidence/.eval1-shots/tokens-light-1440.png`
- **At phone width (375x800) the new column pushes the row's Revoke button entirely out of the viewport.** I measured it with `.app-content` scrollLeft = 0:
  - With the diff, the table is 449 px wide inside a 325 px card, and the first Revoke button sits at x = 418..478 in a 375 px viewport. It is fully off-screen, and the Expires column is clipped to "Expire" / "Expire"/"Never expire"/"3/6/20".
  - With only the Expires column hidden (the pre-change column set), the table is 364 px and Revoke sits at x = 334..393, mostly visible.
  - The table already overflowed slightly before this change (39 px). This diff makes it 124 px and hides the destructive action, so a phone user must scroll the whole page sideways to find Revoke.
  - Evidence:
    - `/home/matt/Development/helio/.concertino/runs/HEL-1858/evidence/.eval1-shots/tokens-light-375-scroll0.png`
    - `/home/matt/Development/helio/.concertino/runs/HEL-1858/evidence/.eval1-shots/tokens-light-375.png`
  - The evidence rests on bounding-rect measurements in this report, not on file timing.

### Overall: FAIL

### Change Requests
1. `frontend/src/features/settings/ui/ApiTokensSection.tsx:147,163` with `frontend/src/features/settings/ui/ApiTokensSection.css:131-162`: at phone width (375 px) the added Expires column pushes the Revoke action fully outside the viewport. The table is 449 px in a 325 px card and Revoke sits at x = 418..478. Make the table fit or scroll inside its own card at the narrow breakpoint, so that Revoke is reachable without scrolling the whole page sideways. Any of these approaches works, using DESIGN.md tokens and existing breakpoints only:
   - Put the table in a wrapper with `overflow-x: auto` inside the card, as the other list tables do if they have that pattern.
   - Under the phone media query, stack Last used / Expires beneath the name.
   - Use a shorter date format for the Expires and date cells at narrow widths.

   Prove it at 375 px in both themes with a measurement: the Revoke button's right edge is at or under the card's right edge (or the card's own scroller holds the overflow while `.app-content` scrollWidth equals the viewport width). Add a jest or e2e guard if the fix is CSS-structural.

### Non-blocking Suggestions
- `ApiTokenSessionOnlySpec.scala:216,220` uses `Thread.sleep(300)` to wait for fire-and-forget audit writes. If the session-side `token.create` audit lands after the first sleep, the final count would differ and the test would flake. It would fail, not pass falsely. Consider an `eventually` poll on the expected count instead.
- `helio-mcp/src/testing/httpHarness.ts`: the fields `tokensOverride`/`tokenChecks` now describe the `/api/auth/me` probe. Renaming them (e.g. `livenessOverride`/`livenessChecks`) would keep the harness self-describing.
- `frontend/src/features/settings/types/apiToken.ts:22-23`: the re-flowed doc comment has one line over the surrounding width. Cosmetic only.
- A request carrying both a session cookie and a PAT bearer creates a token (201), because the session takes precedence. That is fine, since the caller already holds a session. It is noted so the follow-up that makes `GET /api/tokens` session-only does not assume bearer precedence.
