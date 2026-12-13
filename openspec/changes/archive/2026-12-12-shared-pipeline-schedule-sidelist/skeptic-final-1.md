## Skeptic Report — final gate (round 1, skeptic-final-1.md)

Reviewed HEAD 2e7b41bd9b2060ea5c98abf3d07f29e3bceaf1d9 (cd6ae22b2 implementation, af4b22ebe eval report, merge of
origin/main with HEL-2097 4b39fefb3). Diff base resolved live with `resolve-review-base.sh`: 4b39fefb3 (exit 0).
Spawn-cwd guard: READY. Working tree clean before and after every run (the seam spec did not rewrite its fixture).

### What I verified (with evidence)

**AC1: a grantee's side list shows a shared schedule the way it shows their own, read-only.**
- Server: `PipelineScheduleService.listEnabledWithShared` merges the unchanged owned read with
  `listEnabledForPipelinesInternal(granted.keySet)`, where `granted` is `visibleRoles` minus `owner`. Client:
  `fetchPipelineScheduleList` sends `params: { include: "shared" }`. `ResourceContextList` meta is keyed by
  `pipelineId`, so the shared row uses the same render path as an owned row. There is no new branch and no new style.
- `state.scheduledItems` has exactly one consumer (`ResourceContextList`, from a grep of `frontend/src`). Adding
  shared items to the slice therefore cannot leak into another surface that assumes ownership.
- e2e on merged HEAD (`hel2096-shared-pipeline-schedule-sidelist.spec.ts`, 2 workers, lane DB): 3/3 passed in 14.5 s.
  6 throwaway users were deleted by the registry teardown.
- I looked at the screenshots myself. The persisted copies below are my fresh captures (sha256 prefixes listed):
  - `/home/matt/Development/helio/.concertino/runs/HEL-2096/evidence/e2e-evidence/HEL-2096/side-list-light-1280.png` (74f7d474)
  - `/home/matt/Development/helio/.concertino/runs/HEL-2096/evidence/e2e-evidence/HEL-2096/side-list-dark-1280.png` (73bab658)
  - In both themes the row reads "Sched shared [SHARED] / next Dec 13, 01:34 AM", in the existing mono meta style
    under the name. Light and dark match. No new tokens or one-offs were introduced (the TSX diff is a doc comment
    only).
- 390 px:
  - `/home/matt/Development/helio/.concertino/runs/HEL-2096/evidence/e2e-evidence/HEL-2096/detail-chip-light-390.png` (75a6b590)
  - `/home/matt/Development/helio/.concertino/runs/HEL-2096/evidence/e2e-evidence/HEL-2096/detail-chip-dark-390.png` (8eb21eb5)
  - The side list is absent (asserted). The detail page shows "View only" and a plain `span` chip "Every 15m next
    Dec 13, 01:34 AM" in both themes.
- HEL-2097 interaction: I re-ran `hel2077-shared-pipeline-lists`, `hel2097-move-picker-desktop` and
  `hel2097-move-picker-sheet` on merged HEAD. 25/25 passed. The jest row test (menu items contain no "schedule"
  entry) is green on merged HEAD.
- None of these claims rests on file mtimes.

**AC2: schedule write controls stay owner-only; nothing in the side list writes a schedule.**
- PUT/DELETE `/api/pipelines/:id/schedule` are untouched by the diff. `PipelineScheduleRoutesSpec` (HEL-1837 grantee
  404 on writes) is green on HEAD.
- The side list has no schedule control. The jest test asserts this: no button named schedule, and no menu item
  matching /schedule/. The e2e asserts that no non-GET `/schedule` request is made across list, detail and revoke,
  and that the detail chip is a `span` with no Add/Edit schedule button.

**AC3: no per-pipeline schedule read, with the statement count shown.**
- `PipelineScheduleSharedListStatementCountSpec` on HEAD printed (app, privileged, items):
  - grantee shared mode: 1 = (5,1,1), 50 = (5,1,50).
  - default mode: (3,0,0) at both N.
  - owner with no grants, shared mode: (5,0,0).
- The spec asserts equality between 1 and 50. These numbers match `statement-counts.md`.
- The SQL path is one `withUserContext` statement plus one `inSet` system statement, so the count does not grow
  with N.

**AC4: a revoked grant drops the schedule, proven on an RLS-enforcing harness.**
- `PipelineScheduleSharedListRlsRoutesSpec` on HEAD: 6/6 green.
  - It queries `pg_roles` and asserts `rolsuper` and `rolbypassrls` are false on the app pool (`helio_app_test`).
  - The revoke case reads once and sees the grant, deletes the grant row, then reads again and the item is gone.
  - Stranger, public-only grant, self-grant and default-mode cases are covered.
- The BYPASSRLS twin `PipelineScheduleSharedListBypassRlsSpec` is green 3/3. It guards the explicit predicate.
- I reviewed the evaluator's mutation records (a)-(d). They are consistent with the code: the predicate and the
  user-context placement are the two guards, and each has a spec that goes red without it. I did not re-run the
  mutations.

**Gates I ran on merged HEAD**
- `npm ci` in both `frontend/` and the repo root. Root `node_modules` was absent before this.
- `tsc --noEmit` and ESLint (zero warnings): clean.
- jest with 3 workers over `ResourceContextList.test.tsx`, `pipelineScheduleListService.test.ts` and all of
  `src/features/pipelines`: 321 suites / 3639 tests passed.
- sbt with `nice -n 19 sbt -J-Xmx3g`, lane DB:
  - Shard 1 (the 4 new specs plus `PipelineScheduleListRoutesSpec`): 22/22 passed.
  - Shard 2 (`PipelineSharedListRlsRoutesSpec`, `PipelineSharedListBypassRlsSpec`, `PipelineSharedListSeamSpec`,
    `PipelineScheduleRoutesSpec`): 42/42 passed. This shows the `visibleRoles` extraction from HEL-2077 did not
    regress its owner.

**Ask 1: removing `nextRunAt`/`lastRunAt` from `required` in the schema.**
- Correct. The protocol uses plain `jsonFormat8`, and `NullOptions` is deliberately not mixed in anywhere, so a
  `None` is omitted on the wire. The editor item in the seam fixture really has no `nextRunAt`/`lastRunAt`, and the
  seam spec validates the real body against the schema.
- No consumer depends on the fields being present:
  - The only schema reader is the new seam spec (from a grep of scala, ts, js and json).
  - The client already normalized a missing field to `null`.
- In scope: it is the minimum correction needed for the first real validation of this contract, which this ticket
  introduces.

**Ask 6: adequacy of the red evidence.**
- Adequate for the server. `red-run-1.txt` records 11 failures on main with the tests only. The evaluator
  reproduced them independently in a scratch worktree, and the failure reasons match the behaviour that was added.
- For the client, the service test is the true red: on main the request has no `include` param. The
  `ResourceContextList` test is correctly labelled as a guard, not a red, since meta keying already handled it.
- The end-to-end behaviour is proven by the e2e: on main the grantee's list response carries no shared items, so
  "next" could not render.
- The folded commit breaks only the ordering of the red, not its existence. I accept it.

### Verdict: CONFIRM

### Non-blocking notes
- `schemas/pipelines/pipeline-schedule-list-response.schema.json` still lists `nextRunAt` as `required` on the
  `source` item. The route would omit it if it were `None`. This defect predates the branch and is only reachable
  if every feeding schedule has a null `nextRunAt`. The next ticket that validates a sources body should relax it.
- The comment at e2e line 91, "the list is one schedule read", is not asserted there. The evaluator noted this too.
- Every side-list load now pays 2 extra app-pool statements, including for owners with no grants. This is disclosed
  in `statement-counts.md` and acceptable.
