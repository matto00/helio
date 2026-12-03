## Skeptic Report — design gate (round 3, skeptic-design-3.md)

Reviewed at HEAD `c8af5aa1a23c127459ca29318255548c26312eb2`. The planning artifacts are untracked in the change dir.
I did not re-argue the owner's target or mechanism. I formed my view from the code first, then checked rounds 1-2.

### What I verified (with evidence)
- **The mechanism reaches the target and stays safe.** `upsertDebounce` (repository :38-50) is the only arm path. Its
  sole caller is `AutoRunTriggerService.scala:78`, with `fireAt = now + debounceSeconds`. `Main.scala:155` builds the
  single repository, and the scheduler actor is spawned (:321) before `HttpServer.start` (:336). So a holder that is
  set right after spawning is live before the first request. `claimDue` (:74-85) is one `UPDATE ... RETURNING`. A
  variant with `AND pipeline_id = ? AND guard_retry_count = 0` keeps that atomicity. `rearmAfterGuardRejection`
  (:121-147) sets `guard_retry_count + 1`, and a fresh write resets it to 0 (:46). So D3's scoping does exclude
  re-armed rows, and round 2 item 1(a) is resolved. Here is the expected latency: 5 s, plus 0.1 s grace, plus a pass
  of a few DB reads and an insert, comes to about 5.3-5.5 s, which is under the 6 s target. The baseline is valid
  red evidence (p95 28.9 s, n=26).
- **Round 2 item 2 is resolved.** `Fire(pipelineId)` now carries the id. Mutation (c) now maps to the two-instance
  spec, which delivers `Fire` through the actor. I traced it: an unclaimed direct submit leaves the row in place. B's
  pass then either unclaims (the run is active) or submits a second run. The follow-up pass then submits a second
  run. Either way the spec goes red.
- **Mutation (a) is deterministic.** I traced it. A holds a non-stale token, and B's mutated scoped claim re-stamps
  the row. `hasActiveRunInternal` is false because A never submitted, so B submits. The assertion "B submits zero"
  fails.
- **Mutations (b) and (d)** both remove the only firing path in the latency spec, because the tick is not running.
  Both go red.
- **(e)** is caught by the Y-self wake case: with the guard predicate dropped, Y's row (count 1) is claimed.
- **File budgets.** `Main` is 349 lines, the repository 164, the firer 142 and the scheduler service 293. All have
  room. `ApiRoutes.scala` is untouched.
- **New finding: B's launch command cannot boot as written.**
  - `Main.scala:126-134` `requireEnv`s `GOOGLE_CLIENT_ID`, `GOOGLE_CLIENT_SECRET` and `GOOGLE_REDIRECT_URI`, and
    terminates the system when one is missing.
  - The jar never reads `.env`. Only sbt forwards it (`build.sbt:151-152`, `DevEnv.runEnv`). So B launched from the
    scratch dir with only `DATABASE_URL`/`DB_USER`/`HELIO_HTTP_PORT` exits at boot. The design's rationale ("no
    `.env` there, so B cannot pick up the shared dev `.env`") names the wrong mechanism.
  - The command also omits the JPMS `--add-opens` flags. `build.sbt:130-143` and `Dockerfile:43-61` both say Spark
    3.5 needs them on Java 17+. This machine runs Java 21.0.13. Spark is local by default (`application.conf:147`)
    and is initialised eagerly (`Main.scala:197-198`). So any run B claims would fail.
  - C1 forbids reading `.env` to recover these values, so the executor would stall or improvise.
- **New finding: the forced interleaving's second half gives zero runs on correct code.**
  - A's held token is not stale, so "A releases/fires via its normal pass" re-claims nothing.
  - "The test releases A's token": `releaseClaim` (:96-101) is compare-and-DELETE, so the row disappears and A's pass
    also claims nothing.
  - Either way, "exactly one run in total" fails against a correct implementation.
- **New finding: mutation (f) can be "proved" by a case that cannot go red.** Under (f), the guard predicate is
  still there. Y's re-armed row (`guard_retry_count = 1`) is therefore still excluded from X's wake, so the X-wake
  case stays green. Only the "dedicated Z" assertion can catch (f). The design offers it as an "or", and neither
  V1 nor task 1.2 lists it.
- **Specs with no named mutation.** Two specs are green against the skeleton by construction, because `onArmed` is
  never invoked there: the listener-safety spec and the re-arm-does-not-wake spec. Both are guards, not reds, and
  no mutation is named that turns them red.
- **Stale text contradicts D3.**
  - Risks, last bullet (design.md:196): "A wake pass also claims other pipelines' due rows on that instance;
    identical to tick semantics."
  - D4 (:102) says every fire path goes through "`claimDue`'s" statement, but the wake uses `claimDueForPipeline`.
  - The INFO line differs between D3 (:94, "claimed auto-run for pipeline <id>") and V4 (:172, "claimed N auto-run
    row(s)"). The V4 proof greps for that line.

### Verdict: REFUTE

### Change Requests
1. **Make backend B's launch executable (design V4, task 3.3).**
   - Add the 13 `--add-opens` flags from `Dockerfile:49-61` / `build.sbt:131-143` to the `java` command.
   - Supply explicit non-secret placeholder values for `GOOGLE_CLIENT_ID`, `GOOGLE_CLIENT_SECRET` and
     `GOOGLE_REDIRECT_URI` in the same command. OAuth is not exercised: the proof uses password register/login and
     a DB-backed session, so a session from A also works on B.
   - Correct the `.env` rationale: the jar never reads `.env`; sbt's `DevEnv.runEnv` does.
   - Add a check that the runs B claims reach `status = 'succeeded'`. That shows B executes runs and does not merely
     insert rows.
   - Optionally confirm with `ps -p` that the captured PID is the `java` process.
2. **Fix the forced-interleaving procedure (V3).** After B's wake pass submits zero, specify that the test hands A's
   claim back with `unclaim(pipelineId, aToken)`, not `releaseClaim`, which deletes the row. Then run A's pass and
   assert exactly one run in total. Keep the follow-up check as written.
3. **Make every guard spec failable by a named mutation (V1/V3, tasks 1.2 and 3.2).**
   - Promote the "wake for X does not claim a due, unrelated write-armed row Z" assertion from an alternative to a
     required case. Z must have `guard_retry_count = 0`, for example a row left by an active-run `unclaim`. List it
     in V1 and task 1.2, and map mutation (f) to it alone.
   - Add mutation (g): `upsertDebounce` invokes `onArmed` without the `try`/`NonFatal` wrap. The listener-safety
     spec must go red.
   - Add mutation (h): `rearmAfterGuardRejection` invokes `onArmed`. The re-arm spec must go red.
   - Label these specs as guards that are green against the skeleton, and the latency spec as the only red.
4. **Remove the stale contradictions.**
   - Delete or rewrite the Risks bullet at design.md:196 so it matches D3: a wake claims only the notified pipeline's
     write-armed row.
   - In D4, say every path goes through `claimDue` or its pipeline-scoped variant `claimDueForPipeline`. Both are a
     single atomic `UPDATE ... RETURNING`.
   - Use one exact INFO log string in both D3 and V4, so the V4 grep matches what D3 specifies.

### Non-blocking notes
- In the two-instance deadline spec, B's manual full pass "at the fire time" can win the claim. The spec then
  passes its latency assertion with no wake at all, and it is green against the skeleton. That is acceptable,
  because the latency spec carries the wake proof. Running B's pass a little after deadline + grace would make the
  spec's latency figure mean something.
- `nice -n 19 setsid java ... &` in non-interactive bash execs through to `java`, so `$!` is the java PID. Still,
  verify it before relying on `kill <pid>`.
