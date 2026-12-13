## Standing Constraints

- [C1] Never read, cat, grep, source or print any .env file (including scripts/concertino/.concertino.env); no env-dumping commands; start servers only via start-servers.sh (or the documented e2e-backend.sh lane-start exception).
- [C2] Quoted heredocs only (<<'EOF'); file edits via separate Write/Edit calls (tasks.md checkboxes included); no python/perl/sed in-place edits.
- [C3] No pkill/pgrep/killall; stop processes by exact PID; servers via stop-servers.sh; test residue deleted by exact id.
- [C4] jest 3 workers, Playwright 2 workers total, sbt runs start with `nice -n 19 sbt -J-Xmx3g`.
- [C5] Bash timeout 600000; sbt in shards that finish under it.
- [C12] Red first with mutations, red run committed as .txt before implementation.
- [C13] Scratch only in /home/matt/Development/helio/.concertino/scratch/HEL-2096/ (TMPDIR exception for hooks per brief).
- [C14] Lane DB helio_hel2096 (jdbc:postgresql://localhost:5432/helio_hel2096?user=$USER), exported in the same command as start-servers.sh, Playwright, e2e cleanup and DB-touching jest/hook runs.
- [C15] Fix-in-PR: any file created or grown past ~400 lines is split in this PR; lint/scan findings fixed here.

## 1. Red first

- [x] 1.1 `cd frontend && nice -n 19 npm ci`; createdb already done (`helio_hel2096`).
- [x] 1.2 Backend red: route spec cases for `include=shared` (viewer/editor see the shared schedule with `accessRole`; default mode unchanged with no `accessRole`; stranger sees nothing; `include=all` → 400).
- [x] 1.3 Backend red: `PipelineScheduleSharedListRlsRoutesSpec` on the `PipelineSharedListRlsRoutesSpec` / `TwoUserRlsApiFixture` pattern (NOBYPASSRLS `helio_app_test`, `rolsuper`/`rolbypassrls` asserted false): owner, viewer, editor, revoked grantee, stranger; owner `sources` never in the grantee's response. Plus the BYPASSRLS twin `PipelineScheduleSharedListBypassRlsSpec` (`PipelineSharedListBypassRlsSpec` pattern) with stranger + revoked cases. Route spec asserts merged sort order of interleaved owned/shared items (names whose order is collation-independent, or one comparator for both modes). RLS spec also pins a public-only grant (`grantee_id IS NULL`) as NOT surfacing the schedule (design-gate round 2 note).
- [x] 1.4 Backend red: statement-count spec (`TwoUserRlsApiFixture` + `CountingDataSource`) for 1 vs 50 shared scheduled pipelines; also record the default-mode count on main, and an owner with no grants in shared mode (the side list always sends `include=shared`, so every user pays the step-1 statement; state it in the table).
- [x] 1.5 Client red: `ResourceContextList` test — a shared pipeline with a schedule shows "next …"; service test asserts `include=shared` is sent.
- [x] 1.6 Commit the red output as `.txt` in the change dir before any implementation. (The typecheck hook refused a red-only commit: the client test does not compile until the type gains `accessRole`. `red-run-1.txt` is committed with the implementation instead.)

## 2. Backend

- [x] 2.1 Extract `PipelineRepository.visibleRoles(user, tag)` from `listVisibleSummaries` step 1 (behaviour-preserving; existing specs stay green).
- [x] 2.2 `PipelineScheduleRepository.listEnabledForPipelinesInternal(ids)` — one system-context statement, enabled only, ids restricted.
- [x] 2.3 `PipelineScheduleService.listEnabled(user, includeShared)` — merge + sort per design D3; sources unchanged.
- [x] 2.4 Route: parse `include` (only `shared`, else 400); protocol `accessRole: Option[String]`.
- [x] 2.5 Schema `schemas/pipelines/pipeline-schedule-list-response.schema.json`: optional `accessRole` enum; seam spec writes `shared-test-fixtures/pipeline-schedules/shared-schedule-list-response.json` from the real route.
- [x] 2.6 Record mutations (a)–(d) from design D6, each red on the harness that catches it, evidence as .txt.

## 3. Frontend

- [x] 3.1 `fetchPipelineScheduleList` sends `include=shared`; type gains `accessRole?`; normalization covers it.
- [x] 3.2 Client seam contract test reads the fixture through the service normalization.
- [x] 3.3 `ResourceContextList` jest: shared row shows meta; shared row exposes no schedule write and no PUT/DELETE schedule request is issued.

## 4. e2e and UI

- [x] 4.1 New e2e spec (per-test users): owner schedules + shares; grantee sees "next …" on the shared side-list row; detail page shows the read-only chip; no PUT/DELETE `/schedule` request; revoke then FULL reload (60 s slice cache) → row and meta gone. Desktop width, light and dark. At 390 px: assert the context list is absent (not mounted at ≤768 px) and the phone grantee sees the schedule as the read-only chip on the detail page, light and dark.
- [x] 4.3 Update the schema `description` and the `pipelineScheduleListService.ts` doc comment for `include=shared`.
- [x] 4.2 Visual check of the shared row with meta + "Shared" marker in both themes against the running app; screenshots into scratch.

## 5. Gates

- [x] 5.1 lint, typecheck, format, frontend jest (3 workers), affected sbt specs in shards, e2e spec(s), statement-count table recorded in the change dir.
- [x] 5.2 No file created or grown past ~400 lines; stop every server/process started, by exact PID.
