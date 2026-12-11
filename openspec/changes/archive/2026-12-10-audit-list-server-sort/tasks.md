## Standing Constraints

- [C1] Never read, cat, grep, source or print any .env file (including scripts/concertino/.concertino.env); never run env-dumping commands or read /proc/*/environ. Start servers only via start-servers.sh (e2e keyless exception per brief).
- [C2] Quoted heredocs only (<<'EOF'); file edits via separate Write/Edit calls, tasks.md checkboxes included; no python/perl/sed in-place edits.
- [C3] No pkill/pgrep/killall; exact PIDs only; stop servers with stop-servers.sh; delete test residue by exact id.
- [C4] jest 3 workers, Playwright 2 workers total, sbt runs start `nice -n 19 sbt -J-Xmx3g`; `cd frontend && nice -n 19 npm ci` before any jest/e2e run.
- [C5] Bash timeout 600000; sbt in shards small enough to finish under it; never a background run past the timeout.
- [C12] Red first with mutations; commit red output as .txt before implementation code.
- [C13] Scratch in /home/matt/Development/helio/.concertino/scratch/HEL-2047/ only (TMPDIR exception for git hooks per brief); no repo-tree copies.
- [C14] Lane-private DB helio_hel2047 (JDBC form with ?user=$USER or DB_USER); DATABASE_URL exported in the SAME command as start-servers.sh, Playwright, e2e cleanup and DB-touching jest/hooks.
- [C15] Any file this PR creates or grows past ~400 lines is split in this PR; lint/scan findings fixed in this PR.
- [C16] Avoid HEL-2035 (folders, list pages, side lists) and HEL-2029 (dashboard backgrounds, appearance) files.
- [C17] Tests asserting an exact text order rely on the `COLLATE "C"` sort keys (or collation-stable values); tie fixtures with fixed `created_at` are inserted directly on the privileged pool (append cannot set a timestamp).

## 1. Red tests first

- [x] 1.1 Seam fixtures `shared-test-fixtures/audit-sort/sort-options.json` (sorts, directions, default) and
      `shared-test-fixtures/audit-sort/labels.json` (action labels and actor labels, copied from today's
      `actionLabels.ts`/`actorLabel.ts`).
- [x] 1.2 Route spec (new file if `AuditEventRoutesSpec` would pass ~400 lines): each fixture sort/direction is 200;
      `sort=metadata`, `sort=`, `sort=Action`, repeated `sort`, `direction=descending`, `direction=`, repeated
      `direction` are each 400 naming the parameter and allowed values; `sort=action&direction=asc` page 1 returns the
      events whose action LABELS come first across all pages (not just the newest page; e.g. "Created dashboard"
      before "Signed in" although `auth.login` < `dashboard.create` as codes); `sort=actor&direction=asc` puts
      `system` rows first while `sort=source&direction=asc` puts `pat` before `system` (D2).
- [x] 1.3 Paging-stability spec (D3): for all 10 sort/direction pairs over >=25 events with ties and nulls (inserted
      directly on the privileged pool with fixed `created_at`, C17), limit=3 paging concatenated == one limit=100
      request, no duplicates, size == total; record that removing the id/created_at tiebreak makes it red (mutation).
- [x] 1.4 RLS spec on the non-BYPASSRLS harness (new file, D4): every pair returns only the caller's rows and the
      default-sort total; mutation removing the explicit predicate still fails closed.
- [x] 1.5 Backend seam tests: allow-list == sort-options fixture == schema enums; `AuditEventLabels` == labels fixture.
- [x] 1.6 Frontend red: service sends `sort`/`direction`; slice keeps sort and ignores stale responses; table renders
      server order with no note and calls `onSort`; section re-fetches page 1 on header click and keeps sort on Next;
      client constants == sort-options fixture; `ACTION_LABELS` and `actorLabel()` == labels fixture; plus one test
      each for D7 (i) mount reuses the slice's sort, (ii) Retry after a failed sort from page 3 re-sends page 1 under
      that sort, (iii) the header shows the requested sort while the old rows stay on screen marked busy.
- [x] 1.7 Commit the red runs as .txt evidence before implementation.

## 2. Backend

- [x] 2.1 `AuditEventSort` ADT + `fromQuery` parser (own file) and `AuditEventLabels` (server copy of the label maps).
- [x] 2.2 Route: `parameterMultiMap`-based strict parsing of `sort`/`direction`, 400 before any DB call.
- [x] 2.3 `findPaged` takes the sort; ORDER BY per D1 with NULLS LAST and the `created_at DESC, id DESC` tiebreak.
- [x] 2.4 Schema `schemas/audit/audit-events-list-query.schema.json` (title `AuditEventsListQuery`) plus a SKIP entry
      in `scripts/check-schema-drift/case-classes.mjs` naming the seam test as its replacement check (D6);
      `npm run check:schemas` passes.
- [x] 2.5 EXPLAIN measurement per D5 into `measurements.md`; migration only if measured to need one (re-check highest V
      on origin/main before adding).

## 3. Frontend

- [x] 3.1 Service, slice (sort state, strict latest-request guard per D7), types; update
      `frontend/src/shared/session/signOutReset.slices.test.ts` to seed `auditEvents` with a `pending` action (never
      loosen the guard or its "seed landed" assertion); slice test `pending(A)` -> `clearAuth` -> `fulfilled(A)` stays
      initial; export `ACTION_LABELS`.
- [x] 3.2 `AuditEventTable` controlled, no client sort, note and `morePages` removed; module comment states D2.
- [x] 3.3 `AuditHistorySection` wires sort to page-1 re-fetch; paging and retry keep sort.
- [x] 3.4 Amend DESIGN.md's "List/overview default ordering and column sorting (HEL-1022)" section only (D2a): allow
      server-side sort for a server-paged table, name `AuditEventTable` as the first instance, fix its stale
      "never overflows" example.

## 4. Verification

- [x] 4.1 Green: the red specs above, full audit backend specs, full frontend audit tests, lint, typecheck, format.
- [x] 4.2 e2e spec (keep it fast): for a fresh user, generate >50 audit events through real API actions (e.g. 51
      dashboard creates via the API; audit rows cannot be inserted from the client), clean up the user by exact id
      (buildUserDeleteSql) with DATABASE_URL for the lane DB exported; sort by Action re-fetches page 1 sorted by the
      server (assert the request params and the rows), Next keeps sort, no "Sorted within this page"; red-first against
      main's behaviour.
- [x] 4.3 Running-app check on the lane's dev port in light and dark at 1280 and 390 px; screenshots in scratch.
- [x] 4.4 Update openspec spec deltas if behaviour differs; `openspec validate audit-list-server-sort --type change`.
