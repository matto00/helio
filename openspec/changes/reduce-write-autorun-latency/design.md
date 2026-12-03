## Context

HEL-1093 arms a `pipeline_auto_run_debounce` row on every eligible dataset write (`fire_at = now + 5 s`,
forward-only `GREATEST`). The only thing that fires it is `PipelineSchedulerService.tick`, which runs every
30 s per instance (re-armed after the previous tick completes) and calls
`PipelineAutoRunDebounceFirer.processAutoRunDebounce(now)`: `claimDue` (one atomic `UPDATE ... SET claimed_at
= now WHERE fire_at <= now AND (claimed_at IS NULL OR stale) RETURNING`), the HEL-1384 fire-time verdict, the
HEL-1504 active-run/guard handling, then `PipelineRunService.submit`.

Measured baseline on the lane backend (default config, n=26, random 0-30 s phase per sample, latency =
`pipeline_runs.started_at` minus client time before the write): p50 19.3 s, p95 28.9 s, max 29.2 s, min 6.7 s.
Evidence: `.concertino/runs/HEL-1167/evidence/baseline-latency.md`.

Owner ruling (2026-12-02, escalation answered `p95-6s-deadline-wake-keep-5s-debounce`): target p95
write->run-submission about 6 s, measured the same way; mechanism is a per-instance one-shot deadline wake
running the same atomic claim; the 5 s debounce default is kept; the tick stays as backstop.

Options compared (from `design-options.md` evidence): a debounce-only fast claim tick (p95 ~6 s but a claim
UPDATE every second per instance forever), a deadline wake (p95 ~5.5-6 s, zero idle DB cost), a lowered
default (3 s; trades extra runs for users pausing >3 s). The owner chose the deadline wake.

Constraints: no global tick cadence change; ten writes in two seconds give exactly one run, including across
two instances sharing one DB; every auto-run enters `PipelineRunService.submit`; guards never bypassed; no
blocking in actor paths and no `Thread.sleep` timers; every grown file stays under ~400 lines.
`ApiRoutes.scala` is 1198 lines (already over the limit) and MUST NOT grow.

## Goals / Non-Goals

**Goals:** p95 write->submission about 6 s at default config; exactly-one-run preserved and proven with two
real backend processes; tick remains the backstop.

**Non-Goals:**
- A pending row held back because its pipeline already had an active run (HEL-1504 `unclaim`) is not woken
  again by other pipelines' wakes (D3 scopes the wake to the notified pipeline). It fires on the first fire
  attempt after that run completes: the tick, or, when a write to that pipeline landed during the run on an
  instance whose wake pass for that pipeline was in flight, that instance's queued re-run (D3). A dedicated
  wake on run completion (for an active run started elsewhere) is out of scope.
- Run execution time and the SSE refresh after submission are not part of this latency.
- No new environment variable, no migration, no API change.

## Decisions

### D1. An armed-row listener on the repository, write path only
`PipelineAutoRunDebounceRepository` gains a constructor parameter `onArmed: (PipelineId, Instant) => Unit`
defaulting to a no-op. It is invoked after `upsertDebounce`'s future succeeds, with the `fireAt` the caller
computed. The call is a plain non-blocking tell to the actor (never `ask`), wrapped in `try`/`NonFatal` so a
throwing listener can never fail the write (HEL-1096 awaits `upsertDebounce`'s future for the write response).
The stored `fire_at` may be later than the notified `fireAt` (`GREATEST`); that is fine because the later value
was set by another write, which notified its own instance.

It is NOT invoked by `rearmAfterGuardRejection`, `unclaim`, `releaseClaim`, `cancelIfGeneration` or `claimDue`.
Design-gate round 1 item 1: waking on a guard re-arm would move HEL-1504 retries from tick spacing to
Retry-After spacing (a cap-blocked auto-run would be dropped after about 150 s instead of at least 300 s, and
`CLAUDE.md`'s `PIPELINE_RUN_AUTO_RUN_MAX_RETRIES` row and `AutoRunGuardNoRetryStormSpec`'s one-attempt-per-tick
expectation would become false). The owner's target is uncontended write->submission and does not need it, so
re-arms stay tick-owned and that contract is unchanged.

Why the repository: `upsertDebounce` has exactly one caller (`AutoRunTriggerService`), and `Main` constructs the
single repository instance it passes to `ApiRoutes`. So the write path is covered with zero change to
`ApiRoutes.scala` (1198 lines, over the limit). Alternative rejected: a `wake` parameter on
`AutoRunTriggerService` threaded through `ApiRoutes` (grows an over-limit file).

### D2. A late-bound wake target
The repository is built in `Main` before `ApiRoutes` and before `PipelineSchedulerService`, and the wake actor
needs the scheduler service. A small `AutoRunDeadlineWake` holder (an `AtomicReference` to the actor ref, set
once in `Main` after spawning) provides `notifyArmed(pipelineId, fireAt)`. Before it is set (startup),
notifications are dropped and the tick backstop covers them. The holder never blocks.

### D3. `AutoRunWakeActor`: per-pipeline timers running a write-scoped claim of that pipeline only
Design-gate round 2 item 1: an unscoped pass claims ALL due rows, which would let any write's wake pick up an
unrelated pipeline's guard re-armed row (making its retries Retry-After-spaced, contradicting D1) or an unrelated
pipeline's unclaimed active-run row. So the wake claims only the notified pipeline's write-armed row:

- Repository: `claimDueForPipeline(pipelineId, now, staleClaimAfter)` is the SAME single atomic statement as
  `claimDue` with two extra predicates, `AND pipeline_id = ? AND guard_retry_count = 0`:
  `UPDATE pipeline_auto_run_debounce SET claimed_at = now WHERE pipeline_id = ? AND guard_retry_count = 0 AND
  fire_at <= now AND (claimed_at IS NULL OR claimed_at < stale) RETURNING ...`. A fresh write resets
  `guard_retry_count` to 0 (V125 upsert), so every write-armed row is eligible; a guard re-armed row
  (`guard_retry_count >= 1`) is never claimed by a wake and stays tick-owned. The tick's `claimDue` is unchanged.
- Firer: `processAutoRunDebounceFor(pipelineId, now)` = `claimDueForPipeline` then the EXISTING per-row
  `processAutoRunClaim` (verdict re-check, active-run unclaim, guard handling, `submit`, release). The per-row
  handling stays the one shared code path; only the claim's scope differs from the tick.
- `PipelineSchedulerService.fireDueAutoRun(pipelineId, now)` delegates to it (no-op when unwired).
- Actor messages: `WakeAt(pipelineId, fireAt)` -> `timers.startSingleTimer(key = pipelineId, Fire(pipelineId),
  delay)` with `delay = max(0, fireAt - clock.now) + grace` (`grace` = 100 ms, absorbing DB timestamp truncation).
  The actor's clock is the real system clock (the write path's `fireAt` comes from `Instant.now()`); specs that
  drive the actor use a real clock too. A later `WakeAt` for the same pipeline replaces the earlier timer. Only
  writes send `WakeAt` (D1) and each write's `fire_at` is `now + debounce`. One corner: a guard re-arm moved
  `fire_at` to `t + Retry-After` (say t+15), then a fresh write at t runs the upsert; `GREATEST` keeps t+15 and
  resets `guard_retry_count` to 0, while the write notifies `WakeAt(t+5)`. The t+5 wake finds the row not yet
  due and claims nothing; the row then fires on the first tick after t+15. Latency only, never safety.
- `Fire(pipelineId)`: runs `fireDueAutoRun(pipelineId, now)` via `pipeToSelf`, with `now` read from the clock when
  the pass starts. Note `PipelineRunService.submit`'s future stays open until the run finishes
  (`PipelineRunExecutor.runAdmitted`), exactly as on the tick, so a wake pass that submitted a run stays in
  flight for that run's duration. A `Fire` for the same pipeline arriving during it (a write landed during the
  run) is queued and runs right after that pass (and so that run) completes: it claims the write-armed row and
  submits exactly one follow-up run, or finds it cancelled by HEL-1739 and submits nothing. This is the
  "queued deadline attempt" case of the MODIFIED already-running requirement. Per pipeline, if a pass is already in flight the actor records one pending re-run for that
  pipeline and starts it with a FRESH `now` when the current one completes. Failures are logged, never crash
  the actor. One INFO line per wake pass that claimed a row, exactly
  `AutoRunWakeActor: deadline pass claimed auto-run for pipeline <id>`.
- Wake passes do NOT exclude the tick's own pass (the tick actor runs `processAutoRunDebounce` independently), so
  a wake pass and a tick pass can overlap on one instance and across instances. That is safe only because both
  claim through a single atomic `UPDATE ... RETURNING` on the same row (D4), which is the actual exclusivity
  mechanism.

### D4. Exactly-one-run is unchanged by construction
Every fire path (tick or wake, any instance) goes through `claimDue` (tick) or its pipeline-scoped variant
`claimDueForPipeline` (wake), each a single atomic `UPDATE ... RETURNING` on the same row; a row
claimed by one pass is not returned to another until released or stale (300 s). An early wake (another write
pushed `fire_at` forward) matches nothing. The wake does not change the claim, the release, the verdict
re-check, the guards or `submit`. Note `submit` itself has no per-pipeline overlap refusal; the firer's
`hasActiveRunInternal` read is a TOCTOU check, so the claim is the only exclusivity guarantee and the
mutation proofs target it with a forced interleaving (Verification 3).

### D5. Tick unchanged
`PipelineSchedulerActor`, `helio.scheduler.tick-interval-seconds` and the tick's own debounce pass are not
changed. Scheduled pipelines keep the 30 s cadence. HEL-1504 re-arm retries stay tick-spaced (D1).

## Verification plan (red first)

1. **Compiling skeleton, then red, committed before the implementation.** First commit a no-op skeleton that
   compiles: the `onArmed` repository parameter (accepted but NOT yet invoked by `upsertDebounce`), the
   `AutoRunDeadlineWake` holder, `AutoRunWakeActor` whose `Fire` does nothing, and
   `PipelineSchedulerService.fireDueAutoRun`, `claimDueForPipeline`/`processAutoRunDebounceFor` (fully implemented,
   since they are not yet wired to anything). Then write the specs below and run them against the skeleton.
   The committed red `.txt` (in this change dir) MUST show runtime assertion failures naming the latency
   assertion (not a compile error). The lane baseline (p95 28.9 s > 6 s) is the red measurement.
   - Latency spec (embedded Postgres, real typed `ActorSystem`, REAL timers, debounce 1 s, tick NOT running):
     one write -> one `pipeline_runs` `auto-run` row within debounce + 1.5 s of the write. 5 trials, each must
     pass (timing-based part).
   - Listener-safety spec: a throwing `onArmed` does not fail `upsertDebounce` / the write.
   - Re-arm spec: a guard re-arm (`rearmAfterGuardRejection` -> `Rearmed`) does NOT invoke `onArmed`.
   - Retry-spacing spec: arm pipeline Y's row, guard re-arm it (`guard_retry_count = 1`), let its Retry-After
     elapse (its `fire_at` is due), then deliver a wake for an unrelated pipeline X through the actor -> Y is
     NOT attempted (`guard_retry_count` and `fire_at` unchanged, no Y run). Also: a wake delivered for Y itself
     while its row is re-armed -> Y is not attempted.
   - Scope spec (required): a due, unclaimed, write-armed row Z (`guard_retry_count = 0`) for pipeline Z, where
     Z has NO queued/running run and passes the auto-run eligibility verdict (so a wrongful claim WOULD submit a
     Z run); deliver a wake for an unrelated pipeline X through the actor -> Z is NOT claimed (no Z run, row
     unchanged).
   - Queued re-run spec (guard): a wake-submitted run of P is in flight (the wake pass still open), a further
     write to P's dataset arrives and its `Fire(P)` is queued; after the run completes -> exactly ONE follow-up
     run of P (assert EXACTLY one; the write lands after the run's admission snapshot, so HEL-1739 cannot cancel it).
     Mutation (i): the actor runs overlapping passes for the same pipeline instead of queueing -> this spec fails.
   - Labels: the latency spec is the red-first spec (red against the skeleton). The listener-safety, re-arm,
     retry-spacing, scope and exclusivity specs are GUARDS: green against the skeleton by design, and each is
     proven failable by its named mutation below.
2. **Two-instance deadline spec** (new file, under ~400 lines, debounce 5 s (robust against a stalled
   write splitting the burst; the 1 s latency spec is single-write)): two independent
   repository/trigger/scheduler-service/wake-actor sets on one DB, ten writes split across both within 2 s, the
   last write on instance A; instance B also runs a full tick pass shortly after the deadline + grace (so the wake normally wins and the
   latency figure reflects the wake; the latency spec carries the wake proof, this spec the exclusivity). Assert exactly one
   run, submitted within debounce + 1.5 s of the last write. 5 trials.
3. **Deterministic exclusivity spec + mutations** (the actual exclusivity proof; the two-process run in 4 is
   end-to-end confirmation, it will rarely hit a true race):
   - Forced interleaving: arm a due row; call instance A's `claimDue` directly and HOLD its token (not
     released); then run instance B's wake pass `fireDueAutoRun(pipelineId, now)` to completion -> B submits ZERO runs. Then the
     test hands A's claim back with `unclaim(pipelineId, aToken)` (NOT `releaseClaim`, which deletes the row)
     and runs A's wake pass -> exactly one run in total.
   - Follow-up check: after the run is terminal, run one more full pass on each instance -> the run count is
     still 1 and no `pipeline_auto_run_debounce` row remains for that pipeline.
   - Mutations (each must turn a spec red; record each red output and the failing assertion in the PR):
     (a) drop `AND (claimed_at IS NULL OR claimed_at < $staleTs)` from `claimDueForPipeline` -> the
     forced-interleaving assertion "B submits zero" fails;
     (b) `upsertDebounce` no longer invokes `onArmed` -> the latency spec fails;
     (c) the actor's `Fire(pipelineId)` calls `PipelineRunService.submit` for that pipeline directly, without
     claiming -> the two-instance deadline spec (which delivers `Fire` through `AutoRunWakeActor`) fails on
     "exactly one run": both instances' actors hold their own timer for P (each received writes) and each
     submits directly, giving two runs. Record the actual failing assertion;
     (d) the actor's `Fire` does nothing -> the latency spec fails;
     (e) drop `AND guard_retry_count = 0` from `claimDueForPipeline` -> the retry-spacing spec fails (the
     wake for Y attempts the re-armed row);
     (f) drop `AND pipeline_id = ?` from `claimDueForPipeline` -> the scope spec fails (Z is claimed);
     (g) `upsertDebounce` invokes `onArmed` without the `try`/`NonFatal` wrap -> the listener-safety spec fails
     (the call MUST sit inside the future's `.map`, so a throw would fail the write; not in `andThen`/`onComplete`);
     (h) `rearmAfterGuardRejection` invokes `onArmed` on `Rearmed` -> the re-arm spec fails.
   - The two-instance deadline spec (Verification 2) also gets the follow-up pass: after the run is terminal,
     one more tick pass and wake pass on each instance -> still exactly one run, no debounce row left.

4. **Real two-process proof on the lane DB `helio_hel1167`.**
   - Backend A: `scripts/concertino/start-servers.sh` on 6599/9506 with
     `DATABASE_URL=jdbc:postgresql://localhost:5432/helio_hel1167 DB_USER=$USER` exported in the same command.
   - Backend B: a second `start-servers.sh` in the same worktree is NOT allowed (it overwrites the single
     `backend.pid` and log) and a second `sbt run` in the same project contends for the sbt server. Instead,
     build the fat jar once BEFORE starting A (`cd backend && nice -n 19 sbt -J-Xmx3g assembly`, producing
     `backend/target/scala-2.13/helio-backend.jar`), then launch B from the scratch dir:
     `cd /home/matt/Development/helio/.concertino/scratch/HEL-1167 && DATABASE_URL=jdbc:postgresql://localhost:5432/helio_hel1167 DB_USER=$USER HELIO_HTTP_PORT=<B> PORT=<B> GOOGLE_CLIENT_ID=hel1167-placeholder GOOGLE_CLIENT_SECRET=hel1167-placeholder GOOGLE_REDIRECT_URI=http://localhost:<B>/api/auth/google/callback nice -n 19 setsid java -Xmx3g <the 13 --add-opens flags copied from Dockerfile:49-61 / build.sbt:131-143> -jar <worktree>/backend/target/scala-2.13/helio-backend.jar > backend-b.log 2>&1 & echo $! > backend-b.pid`.
     The jar never reads `.env` (only sbt's `DevEnv.runEnv` does), so B's DB is exactly the exported lane URL;
     the Google values are non-secret placeholders (OAuth is not exercised: the proof uses password
     register/login, and the DB-backed session from A also works on B). `Main` reads `PORT` before
     `HELIO_HTTP_PORT`, so set `PORT=<B>` as well in the same command. `<B>` is 19506 unless taken; verify it is
     free with `ss -ltn` first and record the value. Verify the captured PID is the `java` process (`ps -p <pid> -o
     comm=`), confirm B's `/health`. Stop B by that exact PID (`kill <pid>`, verify gone), A with
     `stop-servers.sh`.
   - The wake pass logs one INFO line per wake-triggered pass that claimed at least one row (exactly
     `AutoRunWakeActor: deadline pass claimed auto-run for pipeline <id>`, as D3 specifies), so each instance's log shows its wakes.
   - Proof transcript (committed `.txt`, persisted to evidence): for each of 5 rounds, ten writes alternating
     A/B within 2 s, each request line recording the target port and response status; then the query
     `SELECT count(*) FROM pipeline_runs WHERE pipeline_id = '<id>' AND trigger_source = 'auto-run'` on
     `helio_hel1167` (shown) after each round -> +1 per round, 5 in total, and every one of those runs reaches
     `status = 'succeeded'` (so the instance that claimed it executed it, including B); for each round, which instance's log carries the wake line (assert B claimed at least one
     round; if the alternation never ends on B, make round 2 and 4 end with a write to B); the per-round latency (well below a
     tick phase) and the wake log line grepped from whichever instance's log claimed it.
   - Latency: n >= 20 samples, same method as the baseline (random 0-30 s phase, `started_at` minus client time
     before the write), writes alternating A/B: p95 <= 6 s.
5. Existing auto-run specs (`DatasetWriteAutoRun*`, `AutoRunGuard*`, `RunCancelsPendingAutoRunSpec`,
   `PipelineAutoRunDebounceRepositorySpec`, `FireTimeRunConfigGateSpec`, scheduler specs) stay green, including
   `AutoRunGuardNoRetryStormSpec`'s one-attempt-per-tick expectation (unchanged by D1).

## Risks / Trade-offs

- Timers are in-memory: lost on restart or instance scale-down -> tick backstop (worst case unchanged at ~35 s
  for those rows only).
- Cross-instance clock skew: the arming instance computes `fire_at` and fires with its own clock, so skew
  cannot fire early; it can only make another instance's tick claim slightly earlier or later than the wake,
  still exclusively.
- Each early wake costs one no-op claim UPDATE; bounded by writes, not by time.
- A cap-blocked or rate-limited auto-run keeps today's tick-spaced retries (no latency gain there, by design):
  the wake's claim excludes `guard_retry_count >= 1` rows.
- With two instances, each with its own 30 s tick phase, tick-spaced retries were already shorter than one tick
  across the fleet; this change does not alter that.
- A wake claims only the notified pipeline's write-armed row (D3); other pipelines' due rows wait for their own
  wake or the tick.
