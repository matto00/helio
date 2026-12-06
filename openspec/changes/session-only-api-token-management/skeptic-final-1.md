## Skeptic Report — final gate (round 1, skeptic-final-1.md)

Reviewed HEAD: cb697b2fc3ec8d86c02b9c3e7b045133ef94cd49. Base resolved live with `resolve-review-base.sh`: 17e458bdb04f9cb1b3ab0cf402c59e23c2f60bf6, the same as origin/main. Spawn-cwd guard: `READY ambient=/home/matt/Development/helio branch=bug/api-token-session-only-expiry/HEL-1858`.

### What I verified (with evidence)

**Owner rulings.** I read them from `.concertino/runs/HEL-1858/events.jsonl` (`escalation.answered`): 90-day default; 365-day maximum with a 400 above it; existing tokens capped; consent page unchanged; `mcp` scope deferred; probe moved to `/api/auth/me`, with `GET /api/tokens` staying PAT-readable. The diff implements each ruling as stated.

**AC1: create and revoke need a session, and a PAT gets 403.**
- `ApiTokenService.create` and `ApiTokenService.revoke` return `Forbidden` when `user.tokenId.isDefined`.
- `AuthDirectives.resolveApiToken` sets `tokenId = Some(..)` on every PAT path. The cookie path sets `tokenId = None`, and the cookie takes priority.
- The 403 check runs before validation.
- My own live probe against the lane backend: PAT POST returned 403 with "Creating or revoking API tokens requires signing in". PAT DELETE returned 403, with or without the CSRF header. PAT `GET /api/tokens` returned 200.
- Evidence ref: `/home/matt/Development/helio/.concertino/runs/HEL-1858/evidence/.concertino/scratch/HEL-1858/skeptic_probe.out`.

**AC2: default and maximum expiry.**
- Live, with a session: absent gives 90 days, `expiresInDays: null` gives 90 days, 30 gives 30 days, and 366 is a 400 ("expiresInDays must be at most 365").
- The schemas carry `maximum: 365`, and `expiresAt` is now required in the response.
- V153 caps existing rows (see the V153 section below).

**AC3: helio-mcp probes a read-only endpoint that lists no tokens.**
- `checkPat` builds `/api/auth/me`. It is the only probe, called from `httpApp.ts:163` and `oauth/routes.ts:108`.
- I rebuilt `dist` myself: `dist/oauth/patCheck.js` contains `/api/auth/me` twice and `/api/tokens` zero times. So the built connector runs the new probe.
- Live `GET /api/auth/me` with a PAT returns 200, with body keys `createdAt,email,id,preferences,tier` (no tokens).

**AC4 (optional `mcp` scope).** Deferred by owner ruling and listed as a follow-up in the proposal and design.

**Seam: helio-mcp against the real routes.**
- I ran `BACKEND_URL=http://localhost:10197 APP_URL=http://localhost:7290 npx tsx e2e/oauthConnector.ts` myself after `npm run build`, and it ended with `ALL CHECKS PASSED`. It covered DCR, authorize, consent-equivalent mint with a session, token exchange, listTools, create tools, isolation between users, a tampered token, revoke through Settings' endpoint, and the liveness window ending in 401 `invalid_token`.
- The refresh-family route is still PAT-only. Live: PAT POST `/api/mcp-refresh-families` returned 201, and a session POST returned 403.
- `McpRefreshFamilyRoutesSpec` passed (see the backend gate below).
- The verify harness no longer mints or revokes. `isolatedAuth.ts`, `e2e/oauthConnector.ts`, `connector-authoring.ts`, `connectMcpBrowser.ts`, `landing-captures/run.mjs` and the repo e2e specs all mint with a session cookie.
- A repo grep for `/api/tokens` callers turned up no remaining PAT-authenticated POST or DELETE.

**Backend gate (fresh).** `nice -n 19 sbt -J-Xmx3g "testOnly ApiTokenSessionOnlySpec ApiTokenAuthSpec McpRefreshFamilyRoutesSpec CredentialSurfaceEnumerationSpec"` gave `Tests: succeeded 56, failed 0`.
- The red commit 27be95e25 holds only the spec and artifacts. Its evidence shows 7 of 15 tests failing against unmodified code, with discriminating messages.
- The mutations M1, M2 and M3 each turn the named tests red.

**Frontend gate (fresh).** After `npm ci`, `jest --testPathPatterns='ApiTokensSection|apiTokenService'` gave 3 suites and 20 tests passed. The evaluator's full-suite counts, which I did not re-run, are pasted in evaluation-2.md.

**V153 and RLS in prod.**
- The `api_tokens` policy (V42) reads `current_setting('app.current_user_id')` without `missing_ok`, under ENABLE plus FORCE.
- V153 wraps a single UPDATE in `NO FORCE ... FORCE`. V117 uses the same bracket and has already been applied in prod by Flyway's `helio` role, which owns the table because Flyway created it.
- I found no trigger on `api_tokens`. Flyway's per-migration transaction restores FORCE on failure.
- Lane DB: V153 `success=t`, and `relforcerowsecurity=t` afterwards. The one null-expiry row in the lane DB is the evaluator's deliberately seeded "Never expires" fixture, created after V153 ran.
- The executor's and evaluator's throwaway-schema probes show the unbracketed UPDATE raising an error, and the bracketed one capping exactly the null and +1000-day rows. I judge this safe for prod.

**Red evidence sharing the fix commit (scroll guard).** Acceptable: the hook refuses a red-only commit. The guard is structural, and its red state is self-evident because `git show e317e6f15:...ApiTokensSection.css` has no `table-scroll` rule. It is moot anyway, since CR1 below changes that area.

**C2 `sed -i` slip.** `git diff --word-diff=porcelain e317e6f15 cb697b2fc -- helio-mcp` shows only `tokensOverride` changed to `livenessOverride` and `tokenChecks` changed to `livenessChecks`. No other change exists, and no leftover identifiers remain. The process deviation was disclosed and did no damage.

**Docs.**
- The CLAUDE.md endpoint line matches the code: POST and DELETE need a session and the check runs before validation; GET is PAT-readable; 90/365 with a 400 and no clamping; V153 as described; the probe is `/api/auth/me`; the family routes are PAT-only.
- The cookie-jar recipes in `docs/agent-native.md`, `helio-mcp/README.md` and `scripts/agent/README.md` use the CSRF header the backend requires.

**File sizes.** No source file is over 400 lines. The largest is `ApiTokenAuthSpec.scala` at 359, which did not grow. `docs/agent-native.md` went from 418 to 420 lines and `helio-mcp/README.md` from 583 to 584, but CONTRIBUTING.md:366 says Markdown is not a source file.

**UI.** I checked the running app on :7290 at 375x800 and 1440x900, in both themes. There were no console errors.
- At 1440 it is fine: the scroller is 638/638 with no overflow, the Expires column reads well, and the Expired / Never expires / dated states render.
- At 375 (see CR1): the scroller is 293 px wide and holds a 449 px table, `.app-content` is 375 = 375, and the page no longer scrolls sideways.

### Verdict: REFUTE

### Change Requests

1. **At phone width the tokens table hides Expires and Revoke with no sign that it scrolls.** Files: `frontend/src/features/settings/ui/ApiTokensSection.tsx` (the new `api-tokens-section__table-scroll` wrapper) and `ApiTokensSection.css:131-139`.
   - **What I saw.** At 375 px, in both themes, the in-card scroller clips the 449 px table at exactly the LAST USED column boundary. The card looks like a finished three-column table with a clean right edge. Revoke, the only action on this surface and the one a user needs after a token leak, is completely invisible, along with its inline confirm and the new Expires column.
   - **Screenshots:**
     - `/home/matt/Development/helio/.concertino/runs/HEL-1858/evidence/.concertino/scratch/HEL-1858/skeptic-dark-375.png`
     - `/home/matt/Development/helio/.concertino/runs/HEL-1858/evidence/.concertino/scratch/HEL-1858/skeptic-light-375.png`
     - desktop control: `/home/matt/Development/helio/.concertino/runs/HEL-1858/evidence/.concertino/scratch/HEL-1858/skeptic-dark-1440.png`
   - **Why DESIGN.md requires a fix.**
     - DESIGN.md §shared components lists **useScrollEdges** ("scroll-shadow edge state for overflowing lists/grids") and says "Use these; do not hand-roll equivalents".
     - The hook's own doc says it exists because "a wide table on a phone viewport otherwise gives zero indication that scrolling reveals more columns (F-164)". That is exactly what this hand-rolled bare `overflow-x: auto` wrapper ships.
     - DESIGN.md's SortableTable section, and `ConnectorsPage.css:119-140`, treat an off-screen destructive action with an inline confirm (Connectors' Delete) as a reachability defect and fix it with the sticky Actions-column recipe.
   - **Pre-existing or new.** On main the table, without Expires, already overflowed: I measured 364 px in a 293 px column by hiding the Expires cells in the live page. But Revoke then sat at x 334..393, visible and overhanging the card. This change turns a visible overhang into a fully hidden control.
   - **Fix (implementer's choice):**
     - (a) Attach `useScrollEdges` to the scroller and add `--left`/`--right` scroll-shadow classes, mirroring `.connectors-page__scroll`. Also follow DESIGN.md's sticky Actions recipe for the Revoke column, using `--app-bg` for the backdrop and the edge cue on the sticky column, gated on the same classes.
     - (b) Reflow the table so it fits the phone card and nothing is clipped, for example by dropping or merging a column at narrow widths.
   - **Acceptance:** at 375 px in both themes, Revoke is visible (or a scroll-edge cue is), and `.app-content` scrollWidth still equals clientWidth. Re-capture both themes. Update `ApiTokensSection.scroll.test.tsx` to guard whichever structure is chosen.

### Non-blocking notes
- `helio-mcp/src/testing/httpHarness.ts` stubs `/api/auth/me` as `json(200, [])`, an array, but the real route returns a user object. `checkPat` ignores the body, so this is harmless. An object stub would match the real route.
- Settings gives no way to choose a lifetime: every token from the UI is 90 days. This is within the ruling, but a user who wants 365 has to use the API.
- Lane DB housekeeping: my throwaway user `hel1858-skeptic-1796555068031@example.test` and its 4 tokens remain in `helio_hel1858` only.
- Evidence ordering: nothing here depends on mtimes. Every claim rests on content (diffs, live statuses, bounding-rect measurements, screenshots).
