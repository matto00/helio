## Skeptic Report — design gate (round 2, skeptic-design-2.md)

Reviewed at HEAD `c8af5aa1a23c127459ca29318255548c26312eb2`. The planning artifacts are untracked in the change
dir. I did not re-argue the owner's target or mechanism. I formed my own view from the code before I read
`skeptic-design-1.md`.

### What I verified (with evidence)
- **The write path is covered without touching ApiRoutes: TRUE.** `upsertDebounce` has one caller,
  `AutoRunTriggerService.scala:78`. There is one `new PipelineAutoRunDebounceRepository` in main code, at
  `Main.scala:155` (found by grep). The write-time `now` is `Instant.now()` (`DataSourceService.scala:118,130`), taken
  after the write. `Main.scala` is 349 lines, the repository 164 and the scheduler service 293, so all have room.
- **The claim primitive is unchanged and atomic: TRUE.** `claimDue` is a single `UPDATE ... WHERE fire_at <= now AND
  (claimed_at IS NULL OR claimed_at < stale) RETURNING` (repository lines 74-85). Release, unclaim and re-arm all
  compare on the token.
- **Round-1 items 1-6 are addressed in the text.** The re-arm listener is dropped (D1). The skeleton-then-red order
  is set (V1). There is a forced interleaving plus a follow-up check (V3). The B launch is concrete, and
  `sbt-assembly` exists with output `backend/target/scala-2.13/helio-backend.jar` (`build.sbt:95-99`). D3 now says
  that wake and tick passes can overlap. A queued re-run reads a fresh `now`.
- **New finding: the wake pass claims every due row, and that breaks the retry contract the design says it keeps.**
  D3 says "The pass claims ALL due rows, exactly as a tick does" (and Risks: "A wake pass also claims other
  pipelines' due rows"). A guard re-arm for pipeline Y sets `fire_at = now + max(1, Retry-After)` with
  `claimed_at = NULL` (`PipelineAutoRunDebounceFirer.scala:79-80`, repository lines 130-133). Such a row is due for
  `claimDue` from ANY pass. So a deadline wake armed by an unrelated write (pipeline X, any tenant, same instance)
  that fires after Y's Retry-After claims Y and makes Y's next guard attempt. That attempt is not on a tick.
  Retry spacing becomes about Retry-After whenever wakes are frequent. With the default 15 s concurrency Retry-After
  and 10 retries, that is about 150 s of coverage instead of at least 300 s. This is the exact outcome round-1 item
  1 asked to avoid, and the design claims it is avoided. Wakes are bounded by writes, so in a busy multi-tenant
  instance they are frequent. `AutoRunGuardNoRetryStormSpec` (lines 160-213) drives only `scheduler.tick()` and
  cannot detect this.
- **New finding: mutation (c) is mapped to specs that never run the actor.** V3's forced interleaving and follow-up
  check call `claimDue` and `fireDueAutoRuns` directly on the service. Mutation (c) changes the actor's `Fire`
  handler, so those specs cannot turn red under it. In D3, `Fire` also carries no pipeline id, so "submit directly
  for the notified pipeline" cannot be implemented against the designed message.

### Verdict: REFUTE

### Change Requests
1. **Fix the contradiction between D3 ("claims ALL due rows") and the retry-spacing claims.** The claims are in D1
   ("re-arms stay tick-owned"), D5, the Non-Goals, Risks ("keeps today's tick-spaced retries"), the spec scenario
   "A guard re-arm keeps tick-spaced retries" ("its next attempt happens on a scheduler tick"), and task 4.1's
   CLAUDE.md wording ("guard re-arm retries stay tick-spaced"). The design must pick one of these and prove it:
   - (a) **Scope the wake's claim** so that it never claims a guard re-armed row. Two ways to do this:
     - add `AND guard_retry_count = 0` to a wake-only variant of the same single `UPDATE ... RETURNING`;
     - restrict the wake to the notified pipeline id.

     Either way the claim stays the same atomic statement with one extra predicate. A fresh write resets
     `guard_retry_count` to 0, so write-armed rows still wake. Then add a red-able spec. Arm a guard-rejected
     re-armed row for pipeline Y, let its Retry-After elapse, and fire a wake for an unrelated pipeline X. Assert
     that Y is NOT attempted (its `guard_retry_count` and `fire_at` are unchanged). Mutation: drop the predicate,
     and this spec must go red. Keep the tick's `claimDue` unchanged.
   - (b) **Accept that wakes can make retries Retry-After-spaced.** Then rewrite D1, D5, the Non-Goals, Risks, the
     spec scenario and task 4.1 to say so. Also update the `PIPELINE_RUN_AUTO_RUN_MAX_RETRIES` row in `CLAUDE.md`,
     which reads "spaced at least max(Retry-After, scheduler tick) apart". State the new coverage arithmetic. Note
     that this is the trade-off round 1 recommended against, so the owner may need to rule on it.

   Also correct the Non-Goals sentence "a pending row held back because the pipeline already has an active run ...
   still waits for the first tick after that run completes". An unrelated wake can claim it earlier. That is
   harmless, but the sentence is false as written. Under (a) with the notified-pipeline restriction it becomes
   true only for other pipelines' wakes, so say exactly which case holds.
2. **Re-map mutation (c) to a spec that runs the actor, and make it implementable.** Either:
   - give `Fire` the pipeline id, e.g. `Fire(pipelineId)` keyed per pipeline, so "submit directly for the notified
     pipeline" can be written; or
   - re-state the mutation as "the actor's `Fire` submits without claiming".

   Then name the spec that must go red under it. That spec must deliver `Fire` through `AutoRunWakeActor`, for
   example the two-instance deadline spec (exactly one run, and no debounce row left after the follow-up pass).
   The forced-interleaving spec calls `fireDueAutoRuns` directly and cannot catch it. Record which assertion fails.

### Non-blocking notes
- Run the latency spec and the two-instance deadline spec with a real `Clock` for the actor's delay computation.
  The write path uses `Instant.now()`, and a `FakeClock` in the actor would make `fireAt - clock.now` meaningless.
- If 1(a) restricts the wake to the notified pipeline, the wake no longer "runs the same pass" literally. The
  proposal and spec should then say "the same atomic claim statement, scoped to rows a write armed". This is still
  within the owner's ruling ("same atomic claim"). The firer's per-row handling (`processAutoRunClaim`) should stay
  the shared code path.
- Two backend instances with independent 30 s tick phases already make retry spacing shorter than one tick today
  (max-instances 2). The CLAUDE.md "at least max(Retry-After, scheduler tick)" holds per instance only. Fixing that
  wording is optional, but under 1(b) it must be corrected anyway.
