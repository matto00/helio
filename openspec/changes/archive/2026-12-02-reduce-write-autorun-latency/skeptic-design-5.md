## Skeptic Report — design gate (round 5, skeptic-design-5.md)

Reviewed at HEAD `c8af5aa1a23c127459ca29318255548c26312eb2`. The planning artifacts are untracked in the change dir.
I took the owner ruling of 2026-12-02 as fixed: p95 of about 6 s, a per-instance deadline wake on the same atomic
claim, the 5 s default kept, and the tick as backstop. I formed my own view from the code first, then checked the
round 4 items.

### What I verified (with evidence)

**The wake reaches the target.**
- `upsertDebounce` (`PipelineAutoRunDebounceRepository.scala:38-50`) is the only write-arm path. Its sole caller is
  `AutoRunTriggerService.scala:78`, with `now` = `Instant.now()` from `DataSourceService.scala:118/130`. So D1's
  listener covers every write.
- `Main.scala:155` builds the single repository. The scheduler service is built at `:301` and spawned at `:320`, and
  `HttpServer.start` runs at `:338`, after both. The D2 holder can therefore be set before any traffic arrives.
- Expected latency is the write request (~0.1 s), the 5 s debounce, the 0.1 s grace, and a handful of reads before
  `startAt = Instant.now()` (`PipelineRunExecutor.scala:118`). That comes to about 5.3-5.4 s, against a target of 6 s.
- The baseline (n=26, p95 28.9 s) states its method, and its numbers match analytic 5 s + U(0,30). It is valid red
  evidence.

**The scoped claim is atomic and keeps HEL-1504 spacing.**
- `claimDue` (`:74-85`) is one `UPDATE ... RETURNING`. Adding `pipeline_id = ? AND guard_retry_count = 0` keeps it a
  single statement.
- A re-arm increments `guard_retry_count` (`:131`), and a write resets it (`:46`). So a wake never claims a re-armed
  row, D1 never notifies on a re-arm, and retries stay tick-spaced.
- `processAutoRunClaim` (`PipelineAutoRunDebounceFirer.scala:55-91`) is the shared per-row path. It covers the
  active-run `unclaim`, the fire-time verdict, the cap pre-flight, `submit`, and re-arm or release. The wake reuses
  it unchanged.

**The queued re-run (round 4 CR 1) behaves as described.**
- `submit` holds its future through `runAdmitted` (`PipelineRunExecutor.scala:222`).
- A write during the run resets `claimed_at` and changes `write_generation`. As a result, the first pass's
  `releaseClaim` and the run's `cancelIfGeneration` both match nothing.
- The queued pass then claims the row and submits exactly one follow-up.

**The spec delta is consistent.**
- The MODIFIED block reproduces the existing requirement (`openspec/specs/dataset-write-auto-run/spec.md:209-236`)
  verbatim, except for "first fire attempt (a scheduler tick, or the arming instance's queued deadline attempt)" in
  the body and in the first scenario.
- The ADDED requirement does not contradict "Auto-run submissions enter through the guarded submission path"
  (`:130-176`). The re-arm spacing and the "at most one attempt per pipeline per scheduler tick" rule still hold,
  because only the first, write-armed attempt can be a wake.

**Each mutation can go red. I traced each one against the code.**

| Mutation | Spec that goes red | Why |
|---|---|---|
| (a) | forced interleaving | B re-stamps A's held row; `hasActiveRunInternal` is false, so B submits. |
| (b) / (d) | latency spec | The tick is not running, so nothing fires. |
| (c) | two-instance spec | Both actors hold timers and each submits directly. `submit` has no per-pipeline overlap refusal, and the default cap is 3. |
| (e) | retry-spacing spec, Y-self wake | The mutated claim takes the count-1 row. |
| (f) | scope spec | Z is idle and eligible, so a wrongful claim submits a Z run. |
| (g) | listener-safety spec | Red if the call sits inside the future's `.map`. |
| (h) | re-arm spec | The spec observes the listener call. |

**The red-first spec is runtime-red.** Against the skeleton, `onArmed` is not invoked, `Fire` does nothing and no tick
runs. So the latency spec fails on its assertion, not at compile time.

**The test seams exist.** `RunCancelsPendingAutoRunSpec.scala:114` has a `SeamBackend` with a `beforeExecute` hook,
so the queued re-run spec can hold a run in flight deterministically.

**Backend B's launch is executable.**
- `requireEnv` covers only the three Google variables (`Main.scala:125-134`), and placeholders are supplied.
- `PORT` is read before `HELIO_HTTP_PORT` (`:232-233`).
- The assembly jar path comes from `build.sbt:95-99`, with sbt-assembly 2.5.0. The `--add-opens` set is
  `build.sbt:131-143`.

**File budgets hold.** `Main` is 349 lines, the repository 164, the firer 142 and `PipelineSchedulerService` 293.
`ApiRoutes.scala` is untouched.

**Round 4 items are resolved in the text.**
- CR 1: the MODIFIED delta is present, D3 and the Non-Goals state the queued case, and the queued re-run guard spec
  is added.
- CR 2: the scope spec now pins Z as idle and eligible.
- The notes are addressed too: the mechanism of (c) is restated, V2 runs at 5 s, `PORT` is set, and B must claim at
  least one round.

### Verdict: CONFIRM

### Non-blocking notes
- **Queued re-run spec: tighten the assertion.** It reads "exactly ONE follow-up run ... or none if HEL-1739
  cancelled the row". In the spec's own setup the write lands after the run's admission snapshot, so HEL-1739 cannot
  cancel it. Assert exactly one. A `<= 1` assertion would also pass if the actor ran overlapping passes, because that
  path leads to unclaim and then no tick, which gives 0 runs. Ideally, name a mutation for it: overlapping passes
  instead of a queue.
- **Mutation (g) depends on where the call sits.** It goes red only if `onArmed` is called inside the future's
  `.map`. If the executor uses `andThen`/`onComplete`, removing the try cannot fail the write, and the mutation will
  not go red. Place the call in `.map`, or record why the mutation is vacuous.
- **The V4 command line omits `PORT=<B>`.** The following sentence requires it. Include it in the actual command.
- **The "arming instance is gone" scenario is covered by no named spec.** It rests on the tick path that already
  exists. Cite the existing tick spec in the PR.
- **The wording of the existing guard scenario is now loose.** `spec.md:143-145` says "not submitted on that tick",
  but the first rejected attempt may now be a wake. This is not a contradiction. Optionally reword it during archive.
