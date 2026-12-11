## Skeptic Report — final gate (round 1, skeptic-final-1.md)

Reviewed HEAD `13f01ae3a3ae534560559b16356f9fe7088e0853` against the live-resolved base `76649ba9f596f1ae7cbd8ecb9b65c6c6af0dcb2c`
(`resolve-review-base.sh`, exit 0). I ran `git fetch origin` and `origin/main` is still `76649ba9f`: it has not moved.
Spawn guard: `assert-cwd.sh` printed `READY ambient=/home/matt/Development/helio branch=feature/audit-list-server-sort/HEL-2047`.

### What I verified (with evidence)

**Gates, re-run fresh by me (frontend `npm ci` first, 3 jest workers, `nice -n 19 sbt -J-Xmx3g`)**
- `npm run lint`: clean, 0 warnings. `npm run typecheck`: clean. `npm run format:check`: "All matched files use Prettier code style!"
- `npm run check:schemas`: in sync. `npm run check:openspec`: clean. `npm run check:scala-quality`: "clean" (soft warnings are pre-existing, none in the diff).
- Full frontend jest suite: `Test Suites: 1153 passed, 1153 total; Tests: 11784 passed`.
- sbt `testOnly *AuditEventSortRoutesSpec *AuditEventSortRlsSpec *AuditEventSortSeamSpec *AuditEventRoutesSpec *AuditEventRepositorySpec`:
  `Total number of tests run: 44 ... Tests: succeeded 44, failed 0 ... All tests passed.` All five suites ran (not cached).
- e2e on the lane dev servers (lane DB `helio_hel2047`): `DEV_PORT=7479 BACKEND_PORT=10386 npx playwright test e2e/hel2047-audit-server-sort.spec.ts --workers=2`
  gave `4 passed (32.0s)` (light/dark x 1280/390), and its 4 throwaway users were deleted.
- No changed non-doc file is over 400 lines. The largest are `AuditHistorySection.test.tsx` (246) and `auditEventsSlice.test.ts` (228).
- `AuditEventTable.tsx` shows as `Bin` in `git diff` because the BASE blob has a stray NUL byte (`od -c` finds `}\0${event.actorT...`).
  The branch version has no NUL, so this change fixes it. It is not a defect.

**AC1: allow-list, 400 for any other value.** `AuditEventSort.fromQuery` is the only parser. The route reads `parameterMultiMap`
and validates before any DB call (`AuditEventRoutes.scala` `routes`, then `listRoute`). ORDER BY uses only Slick column references
and the constant `COLLATE "C"` fragment (`AuditEventOrdering.scala`), so there is no injection surface. I probed live with curl
(evidence file below). Each of these returned 400 with a message naming the parameter and the allowed values: `sort=metadata`,
`sort=`, `sort=Action`, `sort=action&sort=action`, `direction=ASC`, `direction=`, `direction=asc&direction=asc`,
`sort=action&direction=up`, `sort=created_at`, `sort=action%20` and `sort=action;DROP`. A valid pair and a request with no
parameters both returned 200. Route tests cover the same classes (`AuditEventSortRoutesSpec` `badSorts`/`badDirections`).

**AC2: stable paging under every sort, id tiebreak, schema and seam.**
- Every ordering ends in `created_at DESC, id DESC`, with `NULLS LAST` on the nullable columns. Since `id` is the primary key,
  every ordering is a total order.
- Independent live probe (`probe_paging.py`, my own Python oracle using byte order, NULLS LAST and the shared label fixture).
  The user had 132 events with two distinct token ids, null resource ids, 3-way `created_at` ties and an unmapped action code.
  The same DB held 372 rows belonging to other users. For all 10 sort/direction pairs: `limit=13` pages concatenated ==
  one `limit=200` request, with no duplicates, count == `total`, order == oracle, and every row `actorUserId == caller`. Result: `ALL_OK`.
- Tenancy: the explicit `actor_user_id = caller` predicate and `withUserContext` are unchanged; the sort only replaces
  `sortBy`. `AuditEventSortRlsSpec` (non-BYPASSRLS harness) passes for every pair.
- Seam: `AuditEventSortSeamSpec` checks Scala allow-list == `sort-options.json` == schema enums, and Scala labels == `labels.json`.
  `auditSort.contract.test.ts` checks the client keys, directions, default, `ACTION_LABELS` and `actorLabel()` against the same files. Both pass.

**AC3: the UI re-fetches page 1 sorted by the server, and the note is removed.** Checked in the running app
(`http://localhost:7479/settings`) with requests captured by a PerformanceObserver:
- First load: `When: descending`, "1–50 of 133 events", and "Sorted within this page" does not appear.
- Click Action: `offset=0&limit=50&sort=action&direction=asc`. Page 1 now leads with older November "Created dashboard"
  rows, which come from beyond the first page of the default sort.
- Next, Next: `offset=50` and `offset=100` requests, both still `sort=action&direction=asc`. The last rows are `zz.unmapped`
  (byte order puts the unmapped code after the capitalised labels, as D2 states).
- Click Actor from page 3: `offset=0 ... sort=actor&direction=asc`, "Page 1 of 3", first rows "System". Click Actor again:
  `direction=desc`, first rows "You (mcp)".
- At 390 px in dark mode, click Source: `sort=source&direction=asc`, first rows `mcp`.
- D7 (i): going Home and back to Settings re-requests `sort=source&direction=asc` and the header shows Source ascending.
  The request appears twice because React StrictMode runs effects twice in dev; the latest-request guard handles that.
- Console errors: 0.
- D7 (ii) and (iii) and the race and sign-out guard are covered by unit tests I read and ran (`auditEventsSlice.test.ts`
  "applies only the response of the most recent request", "pending(A) -> clearAuth -> fulfilled(A)",
  `AuditHistorySection.test.tsx` (i)/(ii)/(iii)).

**Design judgment (DESIGN.md binding).** Screenshots (persisted):
- `/home/matt/Development/helio/.concertino/runs/HEL-2047/evidence/.concertino/scratch/HEL-2047/skeptic-light-1280-action-asc.png`
- `/home/matt/Development/helio/.concertino/runs/HEL-2047/evidence/.concertino/scratch/HEL-2047/skeptic-dark-1280-actor-desc.png`
- `/home/matt/Development/helio/.concertino/runs/HEL-2047/evidence/.concertino/scratch/HEL-2047/skeptic-dark-390-actor-desc.png`
- `/home/matt/Development/helio/.concertino/runs/HEL-2047/evidence/.concertino/scratch/HEL-2047/skeptic-light-390-source-asc.png`

The table still uses the shared `SortableTable`, now controlled, with no one-off UI. The removed note's CSS class is deleted too.
The header arrow and `aria-sort` match the rows in both themes at both widths. At 390 px the table scrolls inside its bounded
box and the document does not overflow sideways. The DESIGN.md edit is limited to the HEL-1022 sorting paragraph and its stale
"never overflows" example, as D2a/C16 require. The Settings description now reads "newest first by default".

**Contract accuracy (schema).** `schemas/audit/audit-events-list-query.schema.json` is new in this change. After evaluation-1
asked for it, it was rewritten to "describe what the route actually does". Its description says: "`limit` is clamped to the
server maximum (never an error)", and its `limit` property says "Clamped to the server maximum; not validated below." I probed
the live route three times, with and without a sort:
`limit=-1` gives `{"message":"Internal server error"} [500]`, the same again, and `limit=-50&sort=action&direction=asc` gives `[500]`.
`limit=0` gives 200. The cause is that `listRoute` passes `math.min(limitRaw, Page.MaxLimit)` straight to `.take()`, so Postgres
receives a negative LIMIT. The 500 already exists on main: base `AuditEventRoutes.scala:78` has the same line. But the contract
document this change adds states something false about the route that this change rewrote, and the schema is one of AC2's
deliverables ("the schema ... cover[s] the new parameters").

**Measurements (D5) read as claims.** `measurements.md` concludes no migration is needed. The deepest page of a 50,000-event owner
takes 45–80 ms, and the evaluator re-measured it independently. Both the decision and the measurement are stated openly. I did not
re-measure. No `V*` migration was added, so there is no Flyway collision risk.

Live-probe evidence: `/home/matt/Development/helio/.concertino/runs/HEL-2047/evidence/.concertino/scratch/HEL-2047/skeptic-final-live-probes.txt`
and the probe script `/home/matt/Development/helio/.concertino/runs/HEL-2047/evidence/.concertino/scratch/HEL-2047/probe_paging.py`.
None of my evidence relies on mtime ordering.

### Verdict: REFUTE

The sort feature itself is correct, well tested and good to ship. The one blocking item is the new contract file, which misstates
the route on a value that crashes it.

### Change Requests

1. **`GET /api/audit-events` returns 500 for a negative `limit`, while the new schema says `limit` is "never an error".**
   - Location: `backend/src/main/scala/com/helio/api/routes/audit/AuditEventRoutes.scala`, `listRoute`. The `if (offsetRaw < 0)` branch handles a bad offset, but nothing handles a bad limit.
   - Fix the route to match the `offset` handling: reject `limitRaw < 0` with `400 ErrorResponse("limit must not be negative")` before any DB call.
   - Add a route test that `limit=-1` is a 400, and that it stays a 400 with a valid `sort`/`direction`. This test must fail without the fix.
   - Update `schemas/audit/audit-events-list-query.schema.json` to match: set `limit` to `"minimum": 0`, and change the description so it no longer says "never an error". Say that a negative limit is a 400 and a value above the maximum is clamped.
   - Repo policy is "fix it now" / fix in the causing PR. This route is the one this change rewrote, and the schema is the artefact this change authored.

### Non-blocking notes

- `AuditSortFixtures.tieRows` sets `tokenId = tokens(i % tokens.size)` only when `i % 2 == 0`, so it always picks `tokens(0)`.
  The backend fixture therefore never has two distinct token ids, and the backend tests cannot catch a mutation of the
  `actor_token_id` direction. My live probe used two token ids and matched the oracle, so the behaviour is right. Using
  `tokens((i / 2) % tokens.size)` would make the test able to catch that mutation.
- `AuditEventSortRlsSpec`'s backstop check runs three hand-written ORDER BYs, not the generated label `CASE`. RLS filters rows
  regardless of ORDER BY, so this is sound, but it does not literally re-run the generated SQL.
- Column widths change on every sort, because the table uses auto layout and each sorted page has different cell text
  (compare the two 1280 screenshots). This already happened with paging under HEL-2030, and server sort makes it more frequent.
  A candidate for a fixed column layout in a later polish ticket, not a blocker here.
- Residue in the lane-private DB `helio_hel2047`: my throwaway user `454451ea-d189-403a-906b-49b025017331` was deleted by exact
  id via `buildUserDeleteSql`. Its 133 audit rows remain because `audit_events` is append-only (the HEL-471 trigger refuses DELETE).
  They go when the lane DB is dropped.
