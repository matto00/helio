## Skeptic Report — final gate (round 1, skeptic-final-1.md)

Reviewed HEAD `790d0407da85b211703a0c6c4ad75aaabaca4435`. The base was resolved live with `resolve-review-base.sh` as `75df4e133`. The diff I read was `git diff 75df4e133...HEAD`.

### What I verified (with evidence)

**Spawn guard.** `assert-cwd.sh` printed `READY` with branch `task/tidy-shared-schedule-tests/HEL-2115`.

**Scope.**
- Non-openspec changes: two ScalaTest specs, one Playwright spec, and one schema line (`required` loses `nextRunAt`, plus its description).
- No production code changed.
- The spec delta's `MODIFIED` header, "Sources feeding a scheduled pipeline, with the soonest run", matches the canonical spec (`openspec/specs/pipeline-schedule-list-api/spec.md:24`).

**Green on HEAD (fresh run).** I ran `nice -n 19 sbt -J-Xmx3g "testOnly ...PipelineScheduleSharedListRlsRoutesSpec ...PipelineScheduleListRoutesSpec"`: 18 succeeded, 0 failed.

**Mutations (my own).** I ran these in a scratch detached worktree at HEAD and removed it afterwards. Three mutations were applied at once, and I ran the same two specs. Result: 13 passed, 5 failed, and every failure is a named, attributable one:

1. **Leak mutation, a different one from the executor's.**
   - Change: a named viewer grant to B added in the "public-only grant" test.
   - Result: `for ...b2: extra (leaked): [A public only]; missing: []; duplicated: []: Vector("A public only") was not equal to List()`. **AC1 holds:** the leaked pipeline is named, and on a test the executor never mutated.
2. **Duplicate mutation.**
   - Change: `PipelineScheduleService.scala:47` set to `granted = roles`.
   - Result: `duplicated: [B owned]` (first test) and `duplicated: [A self-granted]`. The multiset check catches a doubled item that the old `.toMap` would have collapsed.
3. **Schema revert.**
   - Change: `nextRunAt` restored to `$defs.source.required`.
   - Result: the new test fails with `$.sources[0].nextRunAt: is missing but it is required`.
   - The route-produced body shows the source entry with no `nextRunAt` key. **AC3 holds:** the test reads the real schema file and exercises the real route.

**AC2 (one schedule read).**
- **How the read is made:** `ResourceContextList.tsx:87` dispatches `fetchScheduledItems()`. Its `condition` refuses while `status === "loading"`, which dedupes the StrictMode double effect. The service issues `GET /api/pipeline-schedules` with `include=shared`. So exactly one read is the designed behaviour.
- **What the assertion matches:** the regex `/\/api\/pipeline-schedules\/?(\?|$)/` matches that URL and not `/api/pipelines/:id/schedule`.
- **The assertion is failable by construction:** `toEqual([stringContaining("include=shared")])` fails on 0 reads, on 2 or more reads, and on a read without `include=shared`.
- **The executor recorded a red run:** with a second-read mutation, the failure showed a second `...?include=shared` entry (`evidence/e2e-one-schedule-read.txt`). I did not repeat that mutation myself. Doing so would have meant editing the live worktree's frontend code under a running dev server.
- **Fresh run (mine):** servers were started via `start-servers.sh` on the lane DB `helio_hel2115` and `assert-phase.sh servers` printed PASS. Then `playwright test e2e/hel2096-shared-pipeline-schedule-sidelist.spec.ts --workers=2 --repeat-each=2` passed 6 of 6, and the 12 throwaway users were deleted. Servers were stopped with `stop-servers.sh` (`STOPPED ports=7547,10454`).

**Wire and client agreement.** `pipelineScheduleListService.ts` normalizes a source's `nextRunAt` with `?? null`. The backend omits `None`, as the red body above shows. The relaxed schema now matches both.

**UI judgment.** There is no UI change in this diff (no `frontend/**` source edits), so there is no design-standard review to make.

### Verdict: CONFIRM

### Non-blocking notes
- `evaluation-2.md` is untracked in the worktree (`git status`). The orchestrator should commit it with the delivery artifacts.
- The e2e count covers requests only up to the point where the row and its meta are visible. The comment says so. A later, stray re-read would not be caught. That is acceptable for the AC as written.
- `PipelineScheduleSharedListRlsRoutesSpec.scala:97`: the `should have size 1` is now redundant with the multiset check (the evaluator noted the same). It does no harm.
