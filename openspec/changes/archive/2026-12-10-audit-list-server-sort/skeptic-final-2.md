## Skeptic Report — final gate (round 2, skeptic-final-2.md)

Reviewed HEAD `ba0db950280990d1e3b51ab47b785b6ca6e59084` against the live-resolved base `76649ba9f596f1ae7cbd8ecb9b65c6c6af0dcb2c`
(`resolve-review-base.sh`, exit 0). I ran `git fetch origin` and `origin/main` is still `76649ba9f`.
Spawn guard: `assert-cwd.sh` printed `READY ambient=/home/matt/Development/helio branch=feature/audit-list-server-sort/HEL-2047`.
The worktree was clean before and after review.

### What I verified (with evidence)

**Round-1 CR1 fix (commit ba0db9502).** `git diff 13f01ae3a..ba0db9502 --name-only` lists only
`AuditEventRoutes.scala`, `AuditEventSortRoutesSpec.scala`, `AuditSortFixtures.scala`, the schema, and change-dir docs.
No frontend file changed since round 1.
- `AuditEventRoutes.scala` `listRoute`: an `else if (limitRaw < 0)` branch now returns `400 ErrorResponse("limit must not be negative")`,
  before any DB call and right after the existing offset check.
- I probed the live lane backend (port 10386, lane DB `helio_hel2047`, signed in as a fresh throwaway user) with curl:
  - `limit=-1`: `limit must not be negative [400]`, twice.
  - `limit=-50&sort=action&direction=asc`: `[400]`.
  - `limit=-1&sort=bogus`: `Invalid sort 'bogus' ... [400]`. Sort validation runs first, and either way the result is a 400.
  - `limit=0` and `limit=0&sort=actor&direction=desc`: `items=0 total=131 limit=0 [200]`.
  - `limit=100000&sort=source&direction=asc`: `limit=500 [200]`, so the value is clamped.
  - `limit=abc` and `limit=99999999999`: Pekko's malformed-parameter `400`.
  - `offset=-1`: `400`.
  - `sort=metadata`, `sort=action&sort=action` and `direction=ASC` each return a 400 naming the parameter.
- `schemas/audit/audit-events-list-query.schema.json`: `limit` now has `"minimum": 0`. Its description says that a negative value
  is a 400, a value above the maximum is clamped, and 0 returns an empty page with the true total. That matches the probes above.
- Red-first: `evidence/red-negative-limit.txt` records the PSQLException 500 and the failing test before the fix. I did not
  re-run the red step, because that would mean editing code. The route-level test reaches the exact branch: at base, the same
  input reached Postgres and failed, and round 1 reproduced that live three times.
- Token fixture: `tokens((i / 4) % tokens.size)` on even `i`. For source groups `i % 4 == 0` (i = 0, 4, 8, ...) and
  `i % 4 == 2` (i = 2, 6, 10, ...), `i / 4` alternates 0, 1, 0, ..., so both token ids appear within each source. Actor
  ordering compares `actor_token_id` before `created_at`, so a token-direction mutation now changes the expected order. The
  executor reports that the mutation fails the oracle test, and the reasoning agrees. I did not re-run the mutation myself
  (read-only role).

**Gates, re-run fresh**
- `nice -n 19 sbt -J-Xmx3g "testOnly *Audit*"` (lane DB): `Total number of tests run: 102 ... succeeded 102, failed 0 ... All tests passed.`
  The run included `should reject a negative limit with a 400, alone and with a valid sort and direction`,
  `should answer limit=0 with an empty page and the true total`, `should order every pair exactly as the independent oracle says`,
  and the Seam, Rls and Repository specs.
- `npm run check:schemas`: in sync. `check:openspec`: clean. `check:scala-quality`: "clean" (the soft warnings are pre-existing).
  `prettier --check` on the schema and backend: clean. `check:migration-versions`: OK, and this change adds no migration.
- `cd frontend && nice -n 19 npm ci`, then jest with 3 workers on `src/features/audit`, `src/features/settings` and
  `signOutReset`: `24 suites, 232 tests passed`. The full frontend suite, lint and typecheck passed on 13f01ae3a in round 1,
  and no frontend file has changed since.
- e2e `e2e/hel2047-audit-server-sort.spec.ts` (DEV_PORT 7479, lane DB, `--workers=2`):
  - First run: 3 passed and 1 failed. The light-1280 test timed out waiting for `#email` on `/login`. I had just run
    `npm ci` under the running Vite server, which most likely caused a dependency re-optimization or reload.
  - Re-run: `4 passed (26.8s)`. The failure did not reproduce, and the 3 passing tests in the first run did the same
    login. I count it as a measurement flake, not a defect.
  - Both runs deleted their 4 throwaway users.

**AC1 (allow-list, 400 never ignored):** the route code is unchanged since round 1, and the live probes above still return 400.
Met.

**AC2 (stable paging, id tiebreak, schema, seam):** I re-ran the independent Python oracle (`probe_paging.py`) against a
fresh user. The user had 131 own events: 2 distinct token ids, null resource ids, 3-way `created_at` ties and the unmapped
action `zz.unmapped`. The DB held 718 rows belonging to other users. For all 10 sort/direction pairs:
`paged==whole=True nodup&count=True oracle=True ownOnly=True`, and the result was `ALL_OK`. The schema is now accurate for
`limit`. The seam specs pass. Met.

**AC3 (UI re-fetches page 1 sorted by the server; note removed):** I checked this in the running app at
`http://localhost:7479/settings`, capturing requests with Playwright's network log:
- Load: `sort=createdAt&direction=desc`, `When: descending`, "1–50 of 132 events". "Sorted within this page" is absent.
- Click Action: `offset=0&limit=50&sort=action&direction=asc`.
- Click Actor: `sort=actor&direction=asc`. Click Actor again: `sort=actor&direction=desc`.
- Next: `offset=50 ... sort=actor&direction=desc`, "51–100".
- From page 2, at 390 px in light theme, click Source: `offset=0&limit=50&sort=source&direction=asc`, "Page 1 of 3",
  first rows `mcp`. This is the first page, sorted by the server.
- In dark theme, click Source again: `sort=source&direction=desc`, first rows `ui`, newest first within the group.
- Document `scrollWidth` is 390 at 390 px, so there is no sideways page overflow. Console errors: 0.
Met.

**Design judgment (DESIGN.md).** Screenshots (persisted):
- `/home/matt/Development/helio/.concertino/runs/HEL-2047/evidence/.concertino/scratch/HEL-2047/skeptic-r2-dark-1280-action-asc.png`
- `/home/matt/Development/helio/.concertino/runs/HEL-2047/evidence/.concertino/scratch/HEL-2047/skeptic-r2-light-1280-actor-desc-page2.png`
- `/home/matt/Development/helio/.concertino/runs/HEL-2047/evidence/.concertino/scratch/HEL-2047/skeptic-r2-light-390-source-asc.png`
- `/home/matt/Development/helio/.concertino/runs/HEL-2047/evidence/.concertino/scratch/HEL-2047/skeptic-r2-dark-390-source-desc.png`

The table still uses the shared `SortableTable`. The active header shows the accent colour and a direction chevron, and
the inactive headers show the neutral sort icon. Light and dark match, with tokens in use. The pagination row is unchanged.
The description reads "newest first by default". At 390 px the table scrolls inside its bounded box. I see no
off-pattern UI.
(`skeptic-r2-light-1280-actor-desc-p2.png`, an extra capture taken before the theme switch had applied, is dark and is not cited.)
No evidence here relies on mtime ordering.

### Verdict: CONFIRM

### Non-blocking notes
- Carried from round 1: column widths change from page to page and sort to sort, because the table uses auto layout. At 390 px
  a long `user (uuid)` resource wraps and its tail shows at the edge of the horizontal scroll (see the dark-390 screenshot).
  This predates HEL-2030 and HEL-2047. A fixed column layout is a candidate for a later polish ticket.
- `AuditEventSortRlsSpec`'s backstop runs hand-written ORDER BYs, not the generated label CASE. This is sound because RLS
  filters rows regardless of ORDER BY. Unchanged from round 1.
- Residue: my throwaway user `735dfc3f-b787-42e1-b935-0851eaa963d8` was deleted by exact id via `buildUserDeleteSql`. Its 131
  audit rows remain because `audit_events` is append-only. They go when `helio_hel2047` is dropped.
