## Skeptic Report — design gate (round 4, skeptic-design-4.md)

Reviewed at HEAD `c8af5aa1a23c127459ca29318255548c26312eb2`. The planning artifacts are untracked in the change dir.
I did not re-argue the owner's target or mechanism. I formed my view from the code first, then checked round 3.

### What I verified (with evidence)
- **The mechanism reaches the target.**
  - `upsertDebounce` (`PipelineAutoRunDebounceRepository.scala:38-50`) is the only write-arm path. Its sole caller is
    `AutoRunTriggerService.scala:78`, with `fireAt = now + debounceSeconds`.
  - `Main.scala:155` builds the single repository instance.
  - The scheduler service is built at `Main.scala:301`, and `HttpServer.start` runs only after it (:330-331). So a
    holder set right after spawning the wake actor is live before the first request.
  - Expected latency: 5 s, plus 0.1 s grace, plus a pass of a few reads and an insert (`started_at = Instant.now()`
    in `PipelineRunExecutor.executeRun`, before admission). That is about 5.3-5.5 s against a target of 6 s.
  - The baseline is valid red evidence: n=26, p95 28.9 s, method stated.
- **The scoped claim is sound.**
  - `claimDue` (:74-85) is one `UPDATE ... RETURNING`. Adding `pipeline_id = ? AND guard_retry_count = 0` keeps it
    a single atomic statement.
  - A re-arm increments `guard_retry_count` (:131), and a write resets it to 0 (:46). So a wake never claims a
    re-armed row, and the HEL-1504 tick spacing is preserved.
- **Mutation traces.** I traced each one against the code. All of them can go red:
  - **(a):** B's mutated claim re-stamps A's held row. `hasActiveRunInternal` is false, so B submits.
  - **(b)/(d):** no tick runs in the latency spec, so nothing fires.
  - **(e):** the Y-self wake case claims the count-1 row.
  - **(g):** a throw inside `.map` fails the future.
  - **(h):** the re-arm spec observes the call.
  - **(c):** red, but by a different mechanism than the design states (see notes).
  - **(f):** red only if Z has no active run (see CR 2).
- **The forced-interleaving fix holds on correct code.**
  - The `unclaim(pid, aToken)` compare-on-token (:108-114) returns the row to `claimed_at = NULL`. A's scoped pass
    then claims it and submits exactly one run.
  - The run's HEL-1739 `cancelIfGeneration` plus `releaseClaim` leave no row behind, so "no debounce row left" holds.
- **B's launch is now executable.**
  - `requireEnv` covers only the three Google variables (`Main.scala:126-134`), and the design supplies
    placeholders for them.
  - The 13 `--add-opens` flags are `Dockerfile:49-61`.
  - The jar path comes from `build.sbt:96-99` (`target/scala-2.13/helio-backend.jar`), and sbt-assembly 2.5.0 is in
    `project/plugins.sbt`.
  - `.env` is read only via `DevEnv.runEnv` (`build.sbt:152`).
  - The port is read by `Main.scala:232-233`.
- **Round 3 items 1-4 are resolved in the text.** These cover:
  - add-opens, placeholders, the `.env` rationale, the `succeeded` check and the `ps -p` check;
  - `unclaim` in place of `releaseClaim`;
  - the scope spec made required, (f) mapped to it, (g) and (h) added, and guards labelled;
  - the Risks bullet and D4 fixed, and one identical INFO string in D3 and V4.
- **File budgets.** `Main` is 349 lines, the repository 164, the firer 142 and the scheduler service 293. All have
  room. `ApiRoutes.scala` stays untouched.
- **New finding: an existing spec requirement is contradicted, and no delta modifies it.**
  - `openspec/specs/dataset-write-auto-run/spec.md:209-225` ("An auto-run that finds the pipeline already running
    fires after that run completes") says the pending auto-run "SHALL fire exactly once on the **first scheduler
    tick** after the active run completes". Its scenario says the same: "submitted on the first tick after the
    previous run completes".
  - `submit` holds its future through the whole run. `PipelineRunExecutor.runAdmitted` runs the engine inside it, so
    a wake pass that submitted a run stays in flight until that run is terminal.
  - Now take the common form-entry case. A write fires a run through the wake. While that run executes, further
    writes arm a new deadline. Their `Fire` finds the pass in flight, and D3 queues one re-run with a fresh `now`.
    That re-run claims and submits the follow-up immediately after the run completes, not on the first tick.
  - The design's own Non-Goal concedes this ("unless a fresh write ... arms a new wake"). The spec delta only ADDs
    a requirement, so the archived capability would carry two requirements that disagree.

### Verdict: REFUTE

### Change Requests
1. **Add a MODIFIED delta for "An auto-run that finds the pipeline already running fires after that run completes"**
   (in `specs/dataset-write-auto-run/spec.md`). Copy the full requirement block, as OpenSpec MODIFIED requires.
   - Change "on the first scheduler tick after the active run completes" to cover a deadline attempt too. Suggested
     wording: "on the first fire attempt after the active run completes (a scheduler tick, or the arming instance's
     queued deadline attempt)".
   - Change the "A write lands while the pipeline's run is in flight" scenario the same way.
   - Keep everything else unchanged: exactly once, no concurrent second run, HEL-1739 cancellation, and the
     unchanged retry allowance.
   - Add a guard assertion that a queued wake re-run after an in-flight wake-submitted run gives exactly one
     follow-up run, never two. This can go in the exclusivity or two-instance spec.
   - Make the D3 and Non-Goals text state this case explicitly.
2. **Pin the scope spec's Z row so that mutation (f) can actually go red** (design Verification 1 "Scope spec",
   task 1.2).
   - The example "e.g. left by an active-run `unclaim`" names the one shape in which (f) is invisible. If Z's
     pipeline still has an active run, then under (f) X's wake claims Z, `hasActiveRunInternal` is true, and
     `unclaim` restores `claimed_at = NULL`. The result is no Z run and an identical row, so the spec stays green.
   - Require that Z's pipeline has NO queued/running run when X's wake fires, and that it is otherwise eligible (an
     auto-runnable verdict). A wrongful claim then submits a Z run.

### Non-blocking notes
- **Mutation (c)'s stated mechanism is wrong; the red outcome still holds.** HEL-1739 snapshots the write
  generation at admission, and a `succeeded` run deletes the row through `cancelIfGeneration`. So the follow-up pass
  does not find "the row never released". The spec still goes red because both instances' actors hold their own
  timer, and each submits directly, which gives two runs. Record the actual failing assertion.
- **Two-instance deadline spec (V2):** state the debounce value. At 1 s, a stalled write call (more than 1 s on a
  loaded embedded PG) splits the burst into two windows, which is a flake source. At 5 s it is robust.
- **B's port:** `Main.scala:232` reads `PORT` before `HELIO_HTTP_PORT`. Either set `PORT=<B>` too, or confirm `/health`
  on `<B>`, which the design already does.
- **The V4 transcript claims "including B" for executed runs.** Record which instance's log has the wake line for
  each round, and assert that B claimed at least one round.
- Side observation: the scratch file `.concertino/scratch/HEL-1167/jar` is a curl cookie jar holding a live local
  session token. It is lane-local and within C13, but the scratch dir should be swept after merge.
