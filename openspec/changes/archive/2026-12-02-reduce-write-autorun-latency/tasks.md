## Standing Constraints

- [C1] Target: p95 write->run-submission <= about 6 s at the default config (5 s debounce kept), measured like the baseline (lane backend, n >= 20, random 0-30 s phase, `pipeline_runs.started_at` minus client time before the write). Mechanism: per-instance one-shot deadline wake running the same atomic claim statement scoped to the notified pipeline's write-armed row, then the firer's shared per-row handling; tick unchanged as backstop (owner ruling 2026-12-02).
- [C2] Exactly one run for ten writes in two seconds, proven with two REAL backend processes on the lane DB `helio_hel1167`, plus mutations; every auto-run enters `PipelineRunService.submit`; guards never bypassed; no global tick cadence change.
- [C3] No blocking in actor paths, no `Thread.sleep` timers; `ApiRoutes.scala` must not grow; every file created or grown stays under ~400 lines.

## 1. Skeleton and red first

- [x] 1.1 Commit a compiling no-op skeleton: `onArmed` repository parameter (accepted, not yet invoked), `AutoRunDeadlineWake` holder, `AutoRunWakeActor` whose `Fire` does nothing, `claimDueForPipeline` + `processAutoRunDebounceFor` + `PipelineSchedulerService.fireDueAutoRun` (design D3, Verification 1).
- [x] 1.2 Write the latency, listener-safety, re-arm-does-not-wake, retry-spacing, scope (Z idle and eligible), queued re-run, two-instance deadline and deterministic exclusivity specs (Verification 1-3); run them against the skeleton; commit the red output as `.txt` in this change dir, showing the latency spec's runtime assertion failure (not a compile error), before any implementation code. The other specs are guards (green against the skeleton), each proven failable by its mutation in 3.2.

## 2. Implementation

- [x] 2.1 `PipelineAutoRunDebounceRepository.upsertDebounce` invokes `onArmed` after success, non-blocking and `NonFatal`-safe; `rearmAfterGuardRejection` does NOT (design D1).
- [x] 2.2 `AutoRunDeadlineWake` late-bound holder (design D2).
- [x] 2.3 `AutoRunWakeActor`: per-pipeline timers sending `Fire(pipelineId)`, real clock, 100 ms grace, fresh `now` per pass, one queued re-run per pipeline, INFO log line per pass that claimed a row (design D3).
- [x] 2.4 Write-scoped claim `claimDueForPipeline` (`pipeline_id = ? AND guard_retry_count = 0`), firer `processAutoRunDebounceFor` reusing `processAutoRunClaim`, `PipelineSchedulerService.fireDueAutoRun`; the tick's `claimDue` unchanged.
- [x] 2.5 `Main.scala`: construct the holder, pass its `notifyArmed` to the repository, spawn the wake actor after the scheduler service and set the holder. Tick wiring unchanged; `ApiRoutes.scala` untouched.

## 3. Proof

- [x] 3.1 Specs from 1.2 green (timing-based ones 5/5 trials); existing auto-run, debounce-repository and scheduler specs green, including `AutoRunGuardNoRetryStormSpec`.
- [x] 3.2 Mutations (a)-(i) from design Verification 3 each turn a spec red; record each red result.
- [x] 3.3 Real two-process proof on the lane DB exactly as design Verification 4 (A via start-servers.sh, B via the assembled jar from the scratch dir with the --add-opens flags, placeholder Google values and its exact verified java PID); 5 rounds -> exactly 5 auto-run rows, all `succeeded`; commit the transcript as `.txt`.
- [x] 3.4 Lane latency measurement after the change (both backends, writes alternating, n >= 20, baseline method): p95 <= 6 s; commit as `.txt` and persist to `.concertino/runs/HEL-1167/evidence/`.
- [x] 3.5 Stop B by exact PID and A with stop-servers.sh; confirm both ports free.

## 4. Docs

- [x] 4.1 CLAUDE.md `DATASET_WRITE_DEBOUNCE_SECONDS` row: replace the "plus up to one tick interval" latency sentence with the deadline wake and the measured p95; note the tick as backstop and that guard re-arm retries stay tick-spaced (the wake never claims a re-armed row). The `PIPELINE_RUN_AUTO_RUN_MAX_RETRIES` row stays accurate (verify, do not change unless it is wrong).
