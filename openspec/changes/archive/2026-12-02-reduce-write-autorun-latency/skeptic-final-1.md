## Skeptic Report — final gate (round 1, skeptic-final-1.md)

Reviewed HEAD: 95ebe7e4e345dda0e49d3396e243bebd7071a72a. The base was resolved live with `resolve-review-base.sh` to c8af5aa1a23c127459ca29318255548c26312eb2 (exit 0). Spawn-cwd guard: `READY ambient=/home/matt/Development/helio branch=task/reduce-write-autorun-latency/hel-1167`.

### What I verified (with evidence)

**Diff and constraints (read from `git diff c8af5aa1a...HEAD`)**
- Main-code changes are limited to `AutoRunDeadlineWake` (19 lines, new), `AutoRunWakeActor` (77, new), `Main` (356, +7), `PipelineAutoRunDebounceRepository` (196), `PipelineAutoRunDebounceFirer` (154) and `PipelineSchedulerService` (298). Every file is under 400 lines (`wc -l`).
- `ApiRoutes.scala`, everything under `backend/src/main/scala/com/helio/api/`, and `PipelineSchedulerActor.scala` have zero diff, so the tick cadence and its wiring are unchanged (C2, C3).
- The actor uses `startSingleTimer` + `pipeToSelf` only. It has no `Await` and no `Thread.sleep`; the only hit for that string is a doc comment. The holder is an `AtomicReference` plus a tell (C3).
- `claimDueForPipeline` is `claimDue`'s single `UPDATE ... RETURNING` statement plus `pipeline_id = ? AND guard_retry_count = 0`. `processAutoRunDebounceFor` feeds its result into the shared `processAutoRunClaim`, which leads to `PipelineRunService.submit`. The actor never calls submit itself (AC2: submit-only path; D3/D4).
- `onArmed` runs inside `upsertDebounce`'s `.map`, wrapped in `try`/`NonFatal`. `rearmAfterGuardRejection` does not call it (D1).
- Red-first commit order holds. 05c70a913 is the skeleton, aab085355 adds the specs plus `red-run-skeleton.txt`, and 95ebe7e4e is the implementation. The red file shows the latency spec failing at runtime (`0 was not equal to 1`, AutoRunDeadlineWakeLatencySpec.scala:35), not at compile time.
- The implementation commit also edits tests. I read those edits: the specs now arm rows through a listener-free `plainRepo`, because once wiring is live a listener-equipped repo would wake and race the spec's own claim, and `rowState` became `headOption`. No assertion was weakened.
- The CLAUDE.md `DATASET_WRITE_DEBOUNCE_SECONDS` row describes the shipped mechanism, the tick backstop and tick-spaced re-arm retries. It states p95 ~5.2 s, which my independent measurement below reproduces.

**Gates, run fresh by me** (`nice -n 19 sbt -J-Xmx3g`, lane DATABASE_URL exported in the same command)
- The three new specs: `Tests: succeeded 8, failed 0`, exit 0. That covers the latency spec (5 trials), listener safety, re-arm-does-not-wake, retry spacing, scope, queued re-run, the two-instance deadline spec (5 trials) and forced-interleaving exclusivity.
- Existing auto-run and scheduler specs: `Tests: succeeded 89, failed 0`, exit 0. The specs run were PipelineAutoRunDebounceRepository, AutoRunDebounceWriterAttribution, AutoRunGuardBurstProof, AutoRunGuardNoRetryStorm, AutoRunTriggerService, DatasetWriteAutoRun{Coalescing,DroppedFire,EndToEnd}, FireTimeRunConfigGate, RunCancelsPendingAutoRun and PipelineSchedulerService.
- I did not re-run mutations (a)-(i). `mutations-red.txt` records all nine with the failing assertion and line, and the evaluator independently reproduced (a), (c) and (f). I accept them.

**Independent real two-process re-verification on `helio_hel1167`.** I judged this necessary because the executor's proof rows had been deleted, so its transcript could not be checked against the DB.
- I ran `sbt assembly`, which reported the jar up to date. I then confirmed the jar contains the final code: strings `auto-run-deadline-wake` in `Main$.class`, `deadline pass claimed` in `AutoRunWakeActor$Runner`, and `AND guard_retry_count = 0` in the repository class. So B runs the reviewed source.
- Backend A came up through `start-servers.sh` 6599/9506 (`PASS servers`). A user registered through A appeared in `helio_hel1167` (`select id from users` returned the id), which proves A's DB.
- Backend B ran the jar from my scratch dir with PORT=HELIO_HTTP_PORT=19506, placeholder Google values and the 13 `--add-opens` flags. Its exact java PID was 567036, verified with `ss -ltnp` (`users:(("java",pid=567036)`). The PID captured by `$!` was the bash wrapper 567034, so I did not use it to kill anything.
- I created a fresh user, a dataset and a pipeline (3ae41c8e-…).

Rounds (ten writes alternating A/B, all HTTP 200, then a wait of 35 s, longer than one tick on both instances, before counting):
```
round 1: burst 2960 ms, last write B, latency 5244 ms, auto-run delta 1, wake line A=0 B=1
round 2: burst 2441 ms, last write A, latency 5227 ms, auto-run delta 1, wake line A=1 B=0
round 3: burst 2370 ms, last write B, latency 5217 ms, auto-run delta 1, wake line A=0 B=1
runs by status: succeeded|3
```
The bursts ran slightly over 2 s because of curl overhead. That is a stricter test than the AC requires, and each burst still produced exactly one run. Both instances armed timers in every round, and the non-last instance's earlier wake claimed nothing.

Latency: 12 samples with a random 0-30 s phase, writes alternating B/A, latency = run `started_at` minus client time before the write:
```
5242,5236,5253,5223,5274,5207,5204,5175,5200,5204,5226,5205 (ms)
n=12 min=5175 p50=5207 p95=5274 max=5274
```
This meets the owner target of p95 about 6 s (C1) and is consistent with the executor's figure (n=24, p95 5214). Latency is independent of tick phase, since the maximum stayed at 5.27 s across random phases. The baseline p95 was 28.9 s.

Tick backstop, real processes: I wrote one row via B, then immediately ran `kill 567036`; B was confirmed gone and 19506 free before the deadline. A's tick then fired the row once (latency 34741 ms, consistent with tick phase). The count was still 16 after 35 s more, with all 16 runs `succeeded`. This exercises the spec scenario "The tick still fires a row whose arming instance is gone".

Observation (not a defect): 15 deadline-era runs produced 14 wake-claim log lines (A 6, B 8). The run at 23:18:14.577 (sample 8, latency 5175 ms, the lowest) has no wake line in either log. The most consistent reading is that a scheduler tick claimed it in the ~100 ms between `fire_at` and the wake's grace, and the wake's claim then matched nothing. That is a real tick-vs-wake race, and it still produced exactly one run, which is the outcome D4 promises.

Cleanup:
- B was stopped by its exact PID. A was stopped with `stop-servers.sh` (`STOPPED ports=6599,9506`), and `ss` shows 6599, 9506 and 19506 all free.
- I recorded my proof rows (the 16 run ids, dumped above in summary form) and then deleted them by exact id in one transaction: the pipeline 3ae41c8e-9167-42ff-8c24-686c7d606627, the data source 6f62cf54-d78b-43e8-bd33-7cbba47170f0 and the user aab1c581-fa41-4d70-b0b1-f2e69374f7e4. Afterwards runs_left=0, debounce_left=0 and user_left=0.
- No code was modified. `git status` shows only the untracked evaluation-1.md plus this report.

**Acceptance criteria**
- AC1 (p95 measured in a prod-like config, meets the owner target): met. The executor measured n=24, and I independently measured n=12 across two real processes with a p95 of 5.27 s against a target of about 6 s.
- AC2 (ten writes in two seconds give exactly one run, including across two instances; every auto-run goes through submit): met. The deterministic exclusivity spec and the two-instance spec are green. My real two-process rounds gave 3 of 3 exactly-one, and the single fire path into `submit` is confirmed in the code.
- Spec delta: the ADDED requirement's scenarios (deadline submission, two instances, tick backstop with the arming instance gone, re-arm stays tick-spaced) are each covered by a spec or by my live check. The MODIFIED already-running requirement is covered by the queued re-run spec, at actor level, together with the unchanged shared `processAutoRunClaim` path (RunCancelsPendingAutoRunSpec is green).

### Verdict: CONFIRM

### Non-blocking notes
- Same as the evaluator's note: no spec drives a real wake-submitted run that stays open, then lands a write during it, and asserts exactly one follow-up run end to end. The queued re-run spec is actor-level.
- `processAutoRunDebounceFor` repeats the traverse/recover block of `processAutoRunDebounce`, and `claimDueForPipeline` repeats `claimDue`'s row mapping. This is small drift risk.
- The log line says "claimed", but a tick-won race leaves no wake line, so the wake log undercounts fires (seen once in 15). An operator should not read the wake-line count as a count of auto-runs.
- Gate note: the evaluator accepted the executor's two-process transcript partly on log-line counts after the DB rows were gone. Those log counts are not self-authenticating (they would undercount, see above). That gap is now closed by this independent DB-backed re-run.
