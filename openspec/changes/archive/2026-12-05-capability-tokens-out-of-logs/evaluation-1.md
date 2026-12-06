## Evaluation Report — Cycle 1 (evaluation-1.md)

Reviewed commit: `6f28102497f6a0c71b4ed3ef37c253e1d9fae92e`. Diff base resolved live: `bbd25d47ccd0b864480308f9146f367f9982568a`.

### Phase 1: Spec Review — FAIL

The guard drifts from D4 and from its own spec delta in two places (CR1, CR2). Everything else holds:

- **AC1 holds.** `TopLevelErrorHandlers` logs `LogSafeUri.render(...)`: method, path and parameter names, with every value masked. The renderer is never-throwing and unit-tested on the malformed inputs D1 lists.
- **AC2 holds.**
  - All 9 `"token".optional` sites use `ShareTokenDirective`: header first, an empty header counts as absent, `?token=` is the fallback.
  - All 9 frontend senders use `shareTokenHeaders`. `grep 'params: {...token'` over `frontend/src` finds nothing.
  - The page URL still keeps `?token=`.
- **AC3 is only partly met.** The guard drives the real `ApiRoutes` tree and is red when the redaction is reverted. However, its non-vacuity check is weaker than D4 requires (CR1), and it carries a logger-scoped exemption that contradicts the spec delta it is meant to prove (CR2).
- **Constraints.**
  - C2 holds: none of the HEL-499 files are touched.
  - C3 holds: only canaries and server-minted e2e tokens are used.
  - C4 holds: the edited existing tests are `dashboardService.shared`, `publicDashboardService.{grantee,layout,outputMeta}`, `insightService.test` and `outputHistoryService.test`. All are wire-contract rewrites, and `dashboardService.shared` was added to the list per skeptic note 1.
  - C1 was not followed in order: the hook refused the red-first commit, so the red evidence was committed together with the implementation. I accept this, because I reproduced the red independently (see Phase 2, item 1). The reproduction is content evidence; it does not rely on commit ordering.
- **Task 4.7 is ticked, but no residuals note exists** in the change dir or the run evidence. The residuals appear only as proposal Non-goals and design Risks. Folded into CR2.
- **D5a misdescribes the viewer-level tests** (CR3). It says the six `PublicDashboardViewerPage.*.test.tsx` files and `ProvenanceTrigger.comparedWith.test.tsx` assert `params: { token }`. They do not: each one `jest.mock`s the service module and asserts only the token argument passed to the mocked function. No viewer-level test asserts the old wire shape, vacuously or otherwise. The wire is proven by `shareTokenHeader.test.ts` (each sender, reading the seam fixture) and by the e2e spec. The executor was right not to edit those files, but the planning artifact is now inaccurate.
- **Spec deltas** pass `openspec validate --strict`. The CLAUDE.md form-schema and public-insight lines are updated.

### Phase 2: Code Review — FAIL (the gates pass; the guard has the defects in CR1 and CR2)

I ran all gates myself, in `WORKTREE_PATH`:

| Gate | Result |
| --- | --- |
| `npm run lint` | pass (exit 0) |
| `npm run format:check` | pass |
| `npm --prefix frontend run build` | pass |
| `npm test` (3 workers) | root 1288/1288; frontend 11386/11386 across 1098 suites; exit 0 |
| `npm run check:scala-quality` | clean (soft warnings only, none from this diff) |

Backend: I ran `testOnly` shards rather than the whole `testFull` suite, to stay inside the 600 s limit per shard. 756 tests across 62 suites, all green:

- **New specs:** `LogSafeUriSpec`, `CapabilityTokenNoLogSinkSpec`, `ShareTokenHeaderRoutesSpec` (13 tests).
- **Every spec in `com.helio.api.routes.dashboards.*`, plus** `CompletionTokenNoLogSinkSpec`, `ApiRoutesCorsErrorHandlingSpec` (the 500 body and CORS are unchanged), `GoogleOAuthRoutes{,Callback,Refusal}Spec` (302 tests in 36 suites).
- **Specs that touch public paths and share tokens:**
  - `PublicPathRlsSmokeSpec`, `RlsPolicyGuardSpec`, `ShareTokenRlsSpec`
  - `NodePayloadWiringSpec`, `ApiRoutesPanelContentAndRetiredSpec`, `ApiRoutesAclAndMeSpec`
  - everything in `com.helio.api.http.*`
  - `OutputFilteredMetricRoutesSpec`, `OutputHistoryQueryCountSpec`, `AskRoutesSpec`, `ConnectorCompletion*`

  441 tests in 23 suites.

**Answers to the executor's flagged items.** Probes ran in a throwaway detached worktree under `.concertino/scratch/HEL-1861/`, which has been removed. No delivery code was modified.

1. **red-run.txt is genuine.** I put main's `backend/src/main` under the new specs and ran them. The result matches red-run.txt line for line:
   - `ShareTokenHeaderRoutesSpec` failed 3 tests: `404 was not equal to 200` at :65 and :71, and `[rows] ... "Dashboard not found"` at :97.
   - `CapabilityTokenNoLogSinkSpec` failed with `a log event contains the capability cap-share-…: Some("Unhandled exception evaluating GET http://example.com/api/dashboards/…/panels?token=cap-share-…")`.

   The file is an annotated excerpt rather than raw output, but the substance is real. I did not reproduce the jest or e2e reds. They follow directly from main sending `params: { token }`, and the jest suite reads the seam fixture rather than importing the new helper, so it fails on its assertion, not on a missing import.
2. **The Slick exemption is acceptable in principle but scoped wrongly.** It is FAIL until it is scoped honestly (CR2). I probed which events carry the `state` canary. There are exactly two, both `DEBUG`, from `slick.jdbc.JdbcBackend.statement` and `slick.jdbc.JdbcBackend.statementAndParameter`: `Executing prepared statement: DELETE FROM oauth_states WHERE state = ('canary-oauth-state-…') …`.
   - **Why it is acceptable:** this is Slick's bind-parameter tracing of a single-use CSRF nonce. Root is `${LOG_LEVEL:-INFO}`, so it is not emitted at the default level. The OAuth `code` (the real credential) never appears in any event and needs no exemption.
   - **Why it is not acceptable as written:**
     - The exemption filters by logger name only, at any level. An INFO, WARN or ERROR event from `slick.*` carrying the state would pass unnoticed, so the stated justification ("off at production INFO") is not what the test enforces.
     - The spec delta (`capability-token-log-redaction`, "Unhandled exception on the OAuth callback": "no log event contains `<c>` or `<s>`"; and "no log event the application writes SHALL contain that token's value") still makes an unconditional claim the guard does not prove.
     - Setting `LOG_LEVEL=DEBUG` in prod for triage would emit the live state, including at `/google/start`'s INSERT, which the guard does not drive. This has to be written down as a residual.
3. **Viewer-level tests: none proves the old wire shape vacuously** (see Phase 1).
4. **M1-M3 exercise the branches they claim to.**
   - **M1:** reverting the redaction is exactly main's `TopLevelErrorHandlers`. My red-at-main run reproduces its failure on the share canary in the handler line.
   - **M3:** I reran it myself (query read before header). Only "let the header beat the query in both directions" went red, `404 was not equal to 200` at :71, which is the precedence branch.
   - **M2:** a provenance sender reverted to `params` fails only the provenance header case. By inspection, the test reads `config.headers[HEADER_NAME]` on each sender separately, so that is the right branch.
5. **AC3 "real logging path": yes, with a gap.** The guard uses the real composed tree and a root appender with every logger forced to `ALL`. My probe printed the handler lines it captured. **7 of the 8 "forced" requests reach `TopLevelErrorHandlers`:**
   - panels (query and header)
   - rows (query and header)
   - history (query)
   - insight (header)
   - the OAuth callback (`code=<redacted>&state=<redacted>`)

   **The eighth does not:** `GET /api/connectors/completion/lookup?token=…&x=%00` hits a POST-only route and is rejected (405) without any exception. Yet the assertion is only `handlerLines.size should be >= 3`. Up to four forced paths could stop reaching the handler, including the only OAuth one, and the guard would stay green. D4 requires "at least one captured event per forced exception" (CR1).

   **CORS preflight test: real and failable.** I mutated `corsSettings` to `.withAllowedHeaders(HttpHeaderRange("Content-Type","X-Helio-Requested-With"))` and the preflight test went red: `403 Forbidden was not equal to 200 OK` at :107.

Other code-review checks:

- **[mechanical] rules:** no inline FQNs, and every file is under budget (`PublicDashboardRoutes.scala` 265 lines; the new files are 14-197 lines).
- **DRY:** one directive, one helper, and one seam fixture read by Scala, jest and e2e.
- **Type safety:** fine.
- **Error handling:** the renderer's `catch { case _: Throwable => … }` is deliberate (it runs inside the handler; see D1). It is acceptable.
- **No dead code, and nothing over-engineered.**

### Phase 3: UI Review — PASS

I ran the servers with `start-servers.sh` on 7293/10200 against `helio_hel1861` (`DB_USER=$USER`), and used `scripts/e2e-backend.sh lane-start` with no API key for the insight spec. All servers were stopped afterwards (`STOPPED ports=7293,10200`; both ports refuse connections).

- **e2e:**
  - `hel1861-share-token-header.spec.ts` passed. Every `/api/` call carries the header, no `/api/` URL contains `token=`, and the page URL keeps `?token=`.
  - `hel1587-public-viewer-layout.spec.ts` passed, light and dark.
  - `hel1744-insight-panel-author-and-public-viewer.spec.ts` passed in 4/4 projects: light and dark, desktop and phone. This covers the public insight sender and the phone breakpoint.
- **Playwright MCP** (page on :7293, no dialog open): the viewer at an unknown dashboard with `?token=<test value>` sends `GET /api/dashboards/…/panels` with no query. In-page `fetch` shows the header and the query produce identical results (`401 {"message":"Unauthorized"}` in both cases). The redirect to `/login` matches pre-existing behaviour for an anonymous caller on an unknown dashboard. The only console error is the expected `401` resource-load line for `/api/auth/me`.
- **No visual or layout change in this diff**, so there is nothing for the breakpoint, design-token or accessibility checks to fail on. Breakpoints are exercised by the desktop and phone e2e projects above.

### Overall: FAIL

### Change Requests

1. **`CapabilityTokenNoLogSinkSpec.scala:176-177` (non-vacuity, D4).** Replace `handlerLines.size should be >= 3` with a check per forced request. For each request in `forced` that is meant to throw, assert that a captured line starts with `Unhandled exception evaluating GET <that request's path>`. In particular, assert the `/api/auth/google/callback?code=<redacted>&state=<redacted>` line explicitly, so the only OAuth forced path cannot silently stop reaching the handler.

   Also move `get(s"/api/connectors/completion/lookup?token=$completion&x=%00")` (:162-163) out of the "Forced exceptions" list. It is a 405 rejection on a POST-only route and never reaches the handler. Keep it as a labelled rejection case, still scanned for the canary, or drop it.

2. **`CapabilityTokenNoLogSinkSpec.scala:179-187` (Slick exemption, scoped honestly).** Narrow the exemption to `slick.*` events whose level is below `INFO`. Add `&& !e.getLevel.isGreaterOrEqual(Level.INFO)` to the filter, so a `slick.*` INFO, WARN or ERROR event carrying the state still fails, and say in the comment that this is what is enforced.

   Then make the spec and the docs say the same thing:
   - **Spec delta.** In `specs/capability-token-log-redaction/spec.md`, the OAuth-callback scenario and the "No log event carries a capability token" requirement must state the one carve-out. Slick's DEBUG/TRACE bind-parameter tracing (`slick.jdbc.JdbcBackend.statement*`) prints the single-use OAuth `state`. It is not emitted at the default `LOG_LEVEL` (INFO), and setting `LOG_LEVEL=DEBUG` would emit it.
   - **Residuals note.** Actually write the task 4.7 residuals note: add a short "PR residuals" section to `files-modified.md` or a new `pr-residuals.md` in the change dir. List:
     - the page-URL `?token=` in host logs and browser history
     - Cloud Run request logs for query-fallback callers
     - server-level request-line logging outside the guard
     - the Slick DEBUG `state` carve-out

   Storing a hash of `state` in `OAuthStateRepository` (without touching `AuthService.scala`) would remove the carve-out entirely. That is acceptable but not required.

3. **`design.md` D5a (planning artifact accuracy).** Correct the list. The six `PublicDashboardViewerPage.*.test.tsx` files and `ProvenanceTrigger.comparedWith.test.tsx` mock the service module and do not assert `params: { token }`, so they were rightly left unedited. The contract-change rewrites actually made were:
   - `dashboardService.shared.test.ts`
   - `publicDashboardService.{grantee,layout,outputMeta}.test.ts`
   - `insightService.test.ts`
   - `outputHistoryService.test.ts`

   Update task 4.4a's "~10" to match.

### Non-blocking Suggestions

- `CapabilityTokenNoLogSinkSpec.scala:153-154` sends the header success and unknown-token requests without asserting their status. Asserting `200` and `404` would prove that the header success path ran. The forced header requests already show the header is read, and `ShareTokenHeaderRoutesSpec` covers it.
- `red-run.txt` is an annotated excerpt (canaries shortened, "(passes on main …)" notes added). Next time, keep raw runner lines, or label clearly which lines are annotations.
