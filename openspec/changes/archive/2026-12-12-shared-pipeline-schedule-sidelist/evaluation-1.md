## Evaluation Report — Cycle 1 (evaluation-1.md)

Reviewed commit: cd6ae22b20424f1c4e5919ec26d4dd10fd23493e. Diff base resolved live: 038ca557df1bab7aaf1e8687f13529ebff10c2d9.

### Phase 1: Spec Review — PASS
Issues: none.

- AC1 (a grantee's side list shows the shared schedule, read-only): `GET /api/pipeline-schedules?include=shared` merges owned items with the enabled schedules of pipelines the caller holds a named editor or viewer grant on. The client sends `include=shared`, and `ResourceContextList` keys meta by `pipelineId`, so a shared row gets "next ..." from the same loop. Seen in the running app at 1440 and 1100 px, and in the e2e screenshots in light and dark.
- AC2 (writes stay owner-only): no write control was added. The jest test asserts that the row has no schedule button and no schedule menu item. The e2e asserts that no PUT/DELETE `/schedule` request is made across the flow, and that the detail chip is a `span`. The PUT/DELETE routes are unchanged.
- AC3 (no read per pipeline, with the statement count shown): `PipelineScheduleSharedListStatementCountSpec` asserts that 1 and 50 shared pipelines execute the same count. My re-run printed shared 1=(5,1,1) and 50=(5,1,50) (app, privileged, items); default mode is (3,0,0) at both N, which equals main. `statement-counts.md` matches.
- AC4 (a revoke drops the schedule, on an RLS harness): `PipelineScheduleSharedListRlsRoutesSpec` runs on `TwoUserRlsApiFixture` (the `helio_app_test` app pool). It asserts `rolsuper`/`rolbypassrls` false and drives the real route. It covers a revoke after a first read that saw the grant, a stranger (C sees only its own grant, B never sees "A to C only" or "A private") and a public-only grant (`grantee_id IS NULL`).
- Tasks are all ticked and match the diff. There is no scope creep: the schema `required` change is justified (see Phase 2). CONSTRAINTS C1-C15 are honoured in the diff, and no file goes past ~400 lines (the largest is `PipelineRepository.scala` at 329).
- `files-modified.md` matches the diff file for file. Only `.openspec.yaml` is unlisted, which is immaterial.

### Phase 2: Code Review — PASS
Issues: none blocking.

Gates I ran myself in WORKTREE_PATH, at HEAD:
- `npm run lint`, `npm run format:check` and `npm run typecheck`: clean.
- `npm test` with 3 workers: root 133 suites / 1373 tests and frontend 1191 suites / 12121 tests, all passed.
- `npm --prefix frontend run build`: OK.
- sbt `testOnly PipelineSchedule* PipelineSharedList*` (routes, persistence, services): 122 passed, 0 failed.
- sbt `testOnly com.helio.api.routes.pipelines.* com.helio.infrastructure.persistence.pipelines.*`: 1488 passed, 0 failed. This covers the `listVisibleSummaries` extraction; its existing RLS, bypass and seam specs are still green.
- I did not run the full `sbt testFull`. I ran the affected shards only, per C5.

Red-first claim (executor item 1): I reproduced it independently. In a `git worktree add --detach` of main 038ca557d, I checked out only the new and changed test files plus the fixture. On main's implementation, 11 tests failed and 11 passed, in these specs:
- `PipelineScheduleListRoutesSpec`: 4 of the 6 new cases, including `include=all` (today it answers 200, not 400).
- `PipelineScheduleSharedListRlsRoutesSpec`: 3 cases.
- `PipelineScheduleSharedListBypassRlsSpec`: 2 cases.
- `PipelineScheduleSharedListSeamSpec` and `PipelineScheduleSharedListStatementCountSpec`: both failed.

The statement-count baseline on main printed (3,0,0) everywhere. This matches `red-run-1.txt` (7 + 4 across its two shards). The tests that stayed green on main assert absence or unchanged behaviour, as `red-run-1.txt` says. The red is credible; only its commit was folded into the implementation commit. That breaks C12's ordering, but the pre-commit typecheck forced it and the red now reproduces from the commit itself, so I record it as acceptable.

Mutations (a)-(d): each was applied in the same scratch worktree at cd6ae22b2, run, then reverted. All four reproduce:
- (a) Drop the `owner_id = caller OR grant` filter. `PipelineScheduleSharedListBypassRlsSpec` goes red in 2 of 3 cases (the stranger/public-only case and the revoked case). The RLS spec stays green, as the design predicts.
- (b) Same as (a), and run `visibleRoles` on `withSystemContext`. `PipelineScheduleSharedListRlsRoutesSpec` goes red in 2 of 6 cases: B sees "A to C only", "A private" and "A revoked from B", and the public-only grant surfaces.
- (c) `listEnabledForPipelinesInternal` ignores its ids (no empty guard, no `inSet`). The bypass spec goes red in 2 of 3 cases and the RLS spec in 3 of 6.
- (d) Swap viewer and editor in `listRole`. The RLS spec goes red in 2 cases and `PipelineScheduleListRoutesSpec` in 2.

Schema `required` change (executor item 2): it is correct and in scope.
- spray-json omits a `None`, so the real route has never sent `nextRunAt`/`lastRunAt` when they are null. The schema was wrong against the wire.
- No validator used to check this schema against a real response; the new seam spec is the first. The client already normalises a missing field to `null`.
- Making the fields optional describes existing behaviour. It is the minimum fix needed for the seam spec to validate the shared editor item, which has no `nextRunAt`.

ResourceContextList jest green on unchanged code (executor item 3): this is acknowledged and correct.
- Meta is keyed by `pipelineId` (D5), so that test proves the no-write assertion, not the feature.
- The client red is `pipelineScheduleListService.test.ts`: it fails on main because the request has no `include` param and the type has no `accessRole`.
- I did not run that test against main's client in scratch; I judged its red by reading the code.

Use of `| tail`/`| grep` on test runs (executor item 4): a process lapse against C5. It does not affect the verdict, because every gate above is my own fresh run. Disclosure: one of my own sbt runs (the 122-test shard) was also piped through `grep`. Its exit status was not needed, because the summary line shows 0 failures. Every other sbt and jest run I made was unpiped, and I read it from its output file.

Seam: `PipelineScheduleSharedListSeamSpec` drives the real route on the RLS harness. It validates the body against the schema and requires the committed fixture to equal what the route produced, with ids replaced by placeholders (it rewrites the fixture only under `HEL2096_WRITE_FIXTURE`). The client test reads the same file through `fetchPipelineScheduleList`.

Code quality:
- `visibleRoles` is a pure lift of HEL-2077's step 1.
- The privileged read is restricted to the ids returned by `visibleRoles` with role editor or viewer, and an empty set is skipped.
- The default mode is the old call, verbatim.
- `include` is validated, and any other value is a 400 with a message.
- There are no `any`, magic values or dead code.
- The CONTRIBUTING [mechanical] rules hold: no inline FQNs and no files over budget.

### Phase 3: UI Review — PASS
Issues: none.

- Servers were started with `start-servers.sh` on 7528/10435 against the lane DB `helio_hel2096` (fresh PIDs; `assert-phase servers` printed PASS). Both were stopped with `stop-servers.sh`.
- e2e `e2e/hel2096-shared-pipeline-schedule-sidelist.spec.ts`: 3 of 3 passed with 2 workers (17.1 s). Its 6 throwaway users were deleted by the registry teardown.
- I ran a manual flow in the shared browser on port 7528 only, with no dialogs open. I registered my own owner and grantee and shared one scheduled pipeline:
  - The grantee's `include=shared` response carried `accessRole: "viewer"` and `sources: []`.
  - `include=all` returned 400 with "include must be 'shared'".
  - The side list showed "Eval shared sched / SHARED / next Dec 12, 10:28 PM" at 1440 (light) and 1100 (dark).
  - At 768 the context list is not mounted, and the page has no horizontal overflow.
  - There were no console errors in the flow. The only error was the 400 from my own deliberate `include=all` probe.
- Residue: my 2 users (ids 5558b695-..., 34b1e4ed-...) were deleted by exact id and email through `buildUserDeleteSql`. A follow-up count returned 0 users and 0 pipelines.
- Evidence (persisted):
  - /home/matt/Development/helio/.concertino/runs/HEL-2096/evidence/e2e-evidence/HEL-2096/side-list-light-1280.png
  - /home/matt/Development/helio/.concertino/runs/HEL-2096/evidence/e2e-evidence/HEL-2096/side-list-dark-1280.png
  - /home/matt/Development/helio/.concertino/runs/HEL-2096/evidence/e2e-evidence/HEL-2096/detail-chip-light-390.png
  - /home/matt/Development/helio/.concertino/runs/HEL-2096/evidence/e2e-evidence/HEL-2096/detail-chip-dark-390.png

  The 390 px dark capture shows the "View only" label and the plain-text chip "Every 15m next ...". The desktop captures show the SHARED marker and the next-run meta in both themes. None of these claims depends on file mtimes.
- Subjective visual cohesion is deferred to the skeptic.

### Overall: PASS

### Change Requests
None.

### Non-blocking Suggestions
- `PipelineScheduleSharedListRlsRoutesSpec`: under mutation (c) the spec goes red by accident. The `roles` helper calls `fields("accessRole")` and throws `key not found` before any set assertion runs. Assert the names first (as `names` does in the bypass spec), so the failure message names the leaked pipeline.
- e2e line 91: the comment "the list is one schedule read" is not asserted there; only the jest test asserts the single call. Either drop the comment or count `/api/pipeline-schedules` requests.
- The side list always sends `include=shared`, so every load pays 2 extra app-pool statements, including for an owner with no grants. This is stated in `statement-counts.md` and is acceptable; noting it for the record.
