## Evaluation Report — Cycle 1 (evaluation-1.md)

Reviewed HEAD: 95ebe7e4e345dda0e49d3396e243bebd7071a72a (base c8af5aa1a, resolved live via resolve-review-base.sh).
Scope: backend only (no `frontend/**`, `schemas/**`, `openspec/specs/**`, or `ApiRoutes.scala` change), so the only gate is the backend one.

### Phase 1: Spec Review — PASS
- AC1 (p95 measured, meets the owner target): the owner's target is p95 of about 6 s (design.md, owner ruling 2026-12-02). Executor evidence `after-latency.txt` gives n=24, p50 5201 ms, p95 5214 ms, max 5223 ms, with the baseline method and both backends. I could not re-measure live (the proof pipeline is gone from the lane DB, see below). Two things back it up. First, the latency spec (debounce 1 s, real timers, no tick) passed 5/5 trials in each of my two runs. Second, both instances' logs together hold 15 + 15 = 30 wake-claim lines for pipeline f524021c, which roughly matches the 24 samples plus the 5 rounds.
- AC2 (HEL-1093 guarantees hold, including across two instances; every auto-run goes through `submit`): the wake goes `claimDueForPipeline` (one atomic UPDATE ... RETURNING, the same predicates as `claimDue` plus `pipeline_id = ? AND guard_retry_count = 0`), then the shared `processAutoRunClaim`, then `PipelineRunService.submit`. The actor submits nothing itself. Two-process transcript: 5 rounds, each +1 auto-run, all `succeeded`; B's log holds the wake line for rounds 2 and 4.
- Tasks 1.1–4.1 are all done and match the code. The commit order is right: skeleton 05c70a913, then specs plus red output aab085355, then implementation 95ebe7e4e.
- No scope creep. No migration, no API change, no new env var.
- Spec delta: an ADDED deadline requirement and the MODIFIED already-running requirement both match D1–D5.
- CONSTRAINTS C1–C3 are honored. No tick cadence change (`PipelineSchedulerActor` is untouched). No `Thread.sleep` or `Await` in main code: the actor uses `startSingleTimer` plus `pipeToSelf`. `ApiRoutes.scala` is unchanged (zero diff under `backend/src/main/scala/com/helio/api/`). Every created or grown file is under 400 lines: Main 356, PipelineSchedulerService 298, Repository 196, Firer 154, AutoRunWakeActor 77, AutoRunDeadlineWake 19, fixture 165, specs 71/84/116.
- CLAUDE.md `DATASET_WRITE_DEBOUNCE_SECONDS` row: accurate. It gives the mechanism, p95 of about 5.2 s (n=24, was 28.9 s), the tick as backstop, and re-arm retries staying tick-spaced. The `PIPELINE_RUN_AUTO_RUN_MAX_RETRIES` row is still accurate.

Executor-reported deviations, judged:
1. **The queued re-run spec is actor-level, with a controllable fire promise rather than a real in-flight run: acceptable.** The behaviour this change adds is the actor's per-pipeline serialisation and coalescing, and the spec pins exactly that: `started == 2`, `maxConcurrent == 1`, and three Fires coalesce into one re-run. Mutation (i) turns it red (3 != 1). The DB-side half — a write during the run survives the release (claimed_at reset to NULL, so `releaseClaim`'s `claimed_at = ?` misses) and HEL-1739 generation handling — is the pre-existing shared `processAutoRunClaim` path. That path is covered by `RunCancelsPendingAutoRunSpec` and `DatasetWriteAutoRun*`, all green in my run. The one weaker point: no spec ties a real wake-submitted run to its queued follow-up end to end. That is recorded below as a non-blocking suggestion.
2. **The re-arm and queued re-run specs were red, not green, against the skeleton: acceptable, and stronger than designed.** The re-arm spec asserts that a write DOES notify (`armed == 1`), which the skeleton never did. The queued spec needs a Fire to run at all. Both are still failable by their named mutations, (h) and (i).
3. **The two-instance spec was green against the skeleton: acceptable.** Design Verification 2 says the latency spec carries the wake proof and this spec carries exclusivity. B's tick at deadline + 300 ms makes it pass without a wake. Mutation (c) reds it (I re-ran it: 3 != 1).

Lane-DB note (not a finding against the code): at review time `helio_hel1167` holds only the baseline pipeline (27 runs, 21:09–21:22). The proof pipeline f524021c, its dataset and its runs are gone, so I could not re-query the transcript's counts. My own spec runs used embedded Postgres only: no eval log mentions `localhost:5432` or `helio_hel1167`. So the most likely cause is the executor's own cleanup. The transcript script `proof.sh` reads `helio_hel1167` via psql and blocks until the count changes, so the rounds could not have completed against a different DB. Because the per-process wake log counts are independent of the DB, they corroborate the transcript.

### Phase 2: Code Review — PASS
Gates, run fresh by me, in shards with the lane DATABASE_URL exported in each command (`sbt -J-Xmx3g`, `nice -n 19`):
- New specs (AutoRunDeadlineWakeLatencySpec, AutoRunWakeScopeSpec, AutoRunTwoInstanceDeadlineSpec): 8/8 green, and 8/8 again on a second run after the mutations were restored.
- Existing auto-run specs (RunCancelsPendingAutoRun, DatasetWriteAutoRun{Coalescing,DroppedFire,EndToEnd}, FireTimeRunConfigGate, AutoRunGuard{BurstProof,NoRetryStorm}, PipelineAutoRunDebounceRepository, AutoRunTriggerService): 76/76 green.
- Scheduler specs (PipelineSchedulerService{,StoredObjectDrain,MaintenanceHooks,InsightPass,DetachedRetention}): 23/23 green.
- Every other spec that constructs a changed class (12 specs, including AutoRunDebounceWriterAttribution, PipelineRunGuardIntegration, OrphanedRunReaper, LiveRunReaper and the RLS specs): 76 passed, 3 canceled. The 3 cancels are the pre-existing `HELIO_MEASURE=1` opt-in in DatasetWriteSubmitLatencySpec.
- `node scripts/check-scala-quality.mjs`: exit 0 (no inline FQNs). Only soft size warnings, on files that were already over 250 lines.
- A full `sbt testFull` was not run as one invocation (the lane brief requires shards under 600 s). It was replaced by the targeted shards above, which cover every spec referencing a changed class.

Mutations, spot-checked by me (each applied, run, then restored byte-identically — sha256 verified — and `git status` is clean):
- (a) the stale/unclaimed predicate is neutralised in `claimDueForPipeline` (PipelineAutoRunDebounceRepository.scala:78). The exclusivity spec goes red with "B's wake pass must not claim a row A holds: 1 was not equal to 0" (AutoRunTwoInstanceDeadlineSpec.scala:69). Matches the executor's record.
- (f) `pipeline_id = ?` is neutralised (line 75). The scope spec goes red with "Z's row must not be claimed or fired by a wake for X: 1 was not equal to 0" (AutoRunWakeScopeSpec.scala:75). Matches.
- (c) the wake pass submits without claiming (`processAutoRunDebounceFor` fabricates a claim, PipelineAutoRunDebounceFirer.scala:50). The two-instance spec goes red with "trial 1: 3 was not equal to 1" (line 42), and the exclusivity spec also goes red. Matches.

Code-quality checklist:
- Error handling: the listener sits inside `upsertDebounce`'s `.map`, wrapped in `try`/`NonFatal`, and logs a WARN. A pass failure in the actor is logged at ERROR and does not crash it (`Try(fire(...)).fold(Future.failed, identity)` also catches a synchronous throw). Per-row failures are recovered as on the tick.
- No blocking in the actor. The holder is an `AtomicReference` plus a tell, and drops notifications before it is bound (the tick backstop covers them).
- Tests are meaningful: each guard has a demonstrated red mutation.
- Type safety, dead code, over-engineering: no issues found. Ticket refs in comments follow existing repo style.

### Phase 3: UI Review — N/A
No trigger matched: no `frontend/**`, `ApiRoutes.scala`, `schemas/**` or `openspec/specs/**` change. The spec delta is under `openspec/changes/`.

### Overall: PASS

### Change Requests
(none)

### Non-blocking Suggestions
- `PipelineAutoRunDebounceFirer.processAutoRunDebounceFor` repeats the traverse/recover/log block of `processAutoRunDebounce` (about 6 lines). `claimDueForPipeline` also repeats `claimDue`'s SQL and row mapping. A small shared helper (for example `processClaimed(claimed, now)`, plus one row-mapping function) would remove the drift risk. This is optional because the duplication is small and the SQL difference is deliberate.
- A future end-to-end spec could drive a real wake-submitted run that stays open, then a write during it, and assert exactly one follow-up auto-run. This would close the gap between the actor-level queued spec and the shared per-row path.
- The proof pipeline's lane-DB rows were removed after the proof. Next time, keep proof rows until the gates have run, or record a `pg_dump` of the relevant rows as evidence, so a reviewer can re-query them.
