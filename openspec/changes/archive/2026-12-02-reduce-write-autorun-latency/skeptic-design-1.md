## Skeptic Report — design gate (round 1, skeptic-design-1.md)

Reviewed at HEAD `c8af5aa1a23c127459ca29318255548c26312eb2` (planning artifacts untracked in the change dir).
I did not re-argue the owner's target or mechanism (p95 about 6 s, per-instance deadline wake on the same atomic
claim, 5 s default kept, tick as backstop). This review asks whether the plan reaches that target safely and
whether its proofs can actually go red.

### What I verified (with evidence)
- **Arm-path coverage without touching ApiRoutes: TRUE.** `upsertDebounce` has exactly one caller
  (`AutoRunTriggerService.scala:78`), and `rearmAfterGuardRejection` has exactly one
  (`PipelineAutoRunDebounceFirer.scala:80`, original numbering 244). `Main.scala:155` builds the one repository and
  passes it to `ApiRoutes` (`:280`, which builds `AutoRunTriggerService` from it at `ApiRoutes.scala:281-284`) and to
  `PipelineSchedulerService` (`:309`, which builds the firer at `PipelineSchedulerService.scala:79-84`). A listener on
  the repository therefore covers both paths with no `ApiRoutes.scala` change (1198 lines). D2's late binding is
  needed: the repository is built at `Main.scala:155`, before `ApiRoutes` (`:248`) and the scheduler service (`:301`).
- **Exactly-one-run via the claim: TRUE for the claim itself.** `claimDue` is a single `UPDATE ... WHERE fire_at <=
  now AND (claimed_at IS NULL OR claimed_at < stale) RETURNING` (repository lines 74-85). Early wakes match nothing.
  HEL-1739 `cancelIfGeneration` and HEL-1504 `unclaim` are untouched. The pending row left after an `unclaim`
  (pipeline already running) still waits for the tick, which design Non-Goals states openly.
- **`submit` has no per-pipeline overlap guard.** I grepped `PipelineRunService`/`PipelineRunExecutor` and found no
  active-run refusal. The only same-pipeline overlap check on the auto-run path is the firer's TOCTOU
  `hasActiveRunInternal` read (firer line 220). This matters for item 4.
- **Retry spacing is a documented contract today.** `CLAUDE.md:69` (the `PIPELINE_RUN_AUTO_RUN_MAX_RETRIES` row) says
  "retries are spaced at least `max(Retry-After, scheduler tick)` apart". `AutoRunGuardNoRetryStormSpec` (lines
  160-213) asserts "one attempt per tick". The firer re-arms to `now + max(1, retryAfter)` (line 243). The advisory
  concurrency Retry-After defaults to 15 s.
- **Two-process launch mechanics.** `start-servers.sh` writes a single `${PID_DIR}/backend.pid` (line 198) and a
  single `.concertino-backend.log` per worktree. A second backend comes from `HELIO_HTTP_PORT` (`Main.scala:233`).
  No archived auto-run change has a two-real-process precedent: I grepped
  `openspec/changes/archive/2026-09-23-auto-run-trigger-debounced`.
- File sizes: repository 164, scheduler service 293, `Main` 349, `DatasetWriteAutoRunCoalescingSpec` 243 lines. All
  have headroom under about 400.
- Baseline evidence: `/home/matt/Development/helio/.concertino/runs/HEL-1167/evidence/baseline-latency.md`. Its
  method is stated, n=26, p95 28.9 s, and it is a valid red measurement against the 6 s target.

### Verdict: REFUTE

### Change Requests
1. **Waking on the guard re-arm silently changes the HEL-1504 retry contract. Decide this explicitly.** D1 sends
   `Rearmed` to the listener, so retry attempts move from tick spacing to Retry-After spacing. With the default
   concurrency Retry-After of 15 s and a 10-retry allowance, a cap-blocked pending auto-run covers about 150 s
   before it is dropped with a WARN. Today it covers at least 300 s. That doubles the chance of dropping a write
   whose owner has long-running runs. It also makes `CLAUDE.md:69` false, and task 4.1 updates only the
   `DATASET_WRITE_DEBOUNCE_SECONDS` row. The owner's target is about write-to-submission in the uncontended case and
   does not need the re-arm wake. Do one of the following:
   - (a) Drop the re-arm listener call. The tick keeps owning retries, behaviour is unchanged, and mutation (d) and
     the spec delta's "deadline wake" clause in the retry scenario are removed.
   - (b) Keep it. Then state the new coverage arithmetic in design.md, add a spec scenario for it, update the
     `CLAUDE.md` `PIPELINE_RUN_AUTO_RUN_MAX_RETRIES` row in tasks 4.1, and say how `AutoRunGuardNoRetryStormSpec`'s
     "one attempt per tick" expectation is kept or re-stated.
2. **D3's timer-replacement reasoning is wrong for one interleaving. Correct it.** The design says writes only push
   `fire_at` forward and a re-arm only happens after a fire attempt. But take this order: a re-arm sets `fire_at`
   to `t+15`, then a fresh write runs `upsertDebounce`. `GREATEST` keeps `t+15`, yet the write's listener sends
   `WakeAt(P, t+5)`, which replaces the `t+15` timer. The `t+5` wake claims nothing, and the row waits for the tick.
   This is latency only, not safety, and it goes away if 1(a) is chosen. If 1(b) is chosen, specify how the
   per-key deadline is kept (for example max(existing, new), with the cancel-then-earlier-write corner left to the
   tick) and add a test for this interleaving.
3. **The red-first spec cannot be a runtime red as written.** Verification 1's spec needs `AutoRunWakeActor`,
   `AutoRunDeadlineWake` and `fireDueAutoRuns`, none of which exist. Against unchanged code it fails to compile,
   which is not "nothing fires without a tick". Say how the committed red `.txt` shows an assertion failure. Either
   commit a compiling no-op skeleton first (holder, plus an actor whose `Fire` does nothing), or give the spec a
   wiring seam that compiles today. Then the red output must name the latency assertion. Mutation (b) needs the
   same runtime red.
4. **Mutations (a) and (c) are race-dependent as specified. Make them deterministic.** `submit` has no per-pipeline
   overlap refusal, so whether a doubled claim gives two runs depends on whether the second pass's
   `hasActiveRunInternal` read comes before the first run's queued row is inserted. If it comes after, the second
   pass calls `unclaim`, and the spec, with no tick running, sees one run. The mutation is then "green" and proves
   nothing. Specify a forced interleaving: for example, call `claimDue` on instance A, then run B's full pass
   before A proceeds. Also add a follow-up check: after the first run is terminal, run one more pass on each
   instance and assert the run count is still 1 and the debounce row is gone. That catches the leftover row that
   mutations (a) and (c) leave behind. State the number of trials for any part that stays timing-based.
5. **The real two-process proof is not concrete enough to execute safely.** "Backend B on a second free port"
   leaves open:
   - how B is launched. A second `start-servers.sh` in the same worktree overwrites `backend.pid` and the log, so
     `stop-servers.sh` would stop only one. A second `sbt run` in the same `backend/` dir contends for the sbt
     server, and bare `sbt` is forbidden;
   - the exact port, `HELIO_HTTP_PORT` plus the lane DB env in the same command;
   - where B's log goes (the scratch dir);
   - how B is stopped (its exact captured PID, not a pattern).

   Also state how the transcript proves:
   - each write hit the intended instance (alternation recorded per request);
   - each instance actually ran its wake (a log line per wake pass, grepped from each instance's log);
   - each run came from the deadline wake, not a tick (latency well below tick phase, plus that log line);
   - the 5-round exactly-one result was read from `pipeline_runs` on `helio_hel1167` with the query shown.
6. **D3's "passes on one instance never overlap" is false. Correct it.** The tick actor's pass (`runPasses`, which
   includes `processAutoRunDebounce`) runs independently of the wake actor, so a wake pass and a tick pass can
   overlap on one instance. This is safe only because of the atomic claim, and the design should say so instead of
   claiming non-overlap. Also specify that a queued re-run takes a fresh `clock.now` when it starts, not the `now`
   of the `Fire` that queued it.

### Non-blocking notes
- The listener must use a non-blocking tell (`!`), never `ask`. Wrap it in `try`/`NonFatal` so a throwing listener
  can never fail the awaited write response (HEL-1096 awaits `upsertDebounce`'s future). The design says this; the
  executor should test it.
- The two-process exactly-one proof will rarely see a real race between A's wake and B's 30 s tick. Its value is
  end-to-end confirmation. The in-process mutations (item 4) are the actual exclusivity proof, and design.md
  should label them that way.
- The spec scenario "within about one second after the debounce window elapses" is fine. The 100 ms grace and pass
  latency fit inside it.
