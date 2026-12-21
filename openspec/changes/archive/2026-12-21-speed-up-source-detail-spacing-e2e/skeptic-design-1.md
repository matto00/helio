## Skeptic Report — design gate (round 1, skeptic-design-1.md)

Reviewed: the uncommitted change dir `openspec/changes/speed-up-source-detail-spacing-e2e/` (ticket.md, proposal.md, design.md, tasks.md, .openspec.yaml) on worktree HEAD d8260a94772ba6ca4579c0c0edfe515b79185792 (the same as main; the only change is the untracked change dir).

### What I verified (with evidence)

- **CI ground truth, run 50858558617, job e2e (14), both attempts.** Read with `gh api --allow-escape-sequences .../actions/jobs/<id>/logs | grep`. Note: `gh run view --job 156973962385 --log` returned attempt 2's log (18:xx timestamps) for the attempt-1 job id, so the per-job API is the only reliable way to read attempt 1. Anyone citing "attempt 1" timings must use the API.
  - Attempt 1 (job 156973962385, started 17:30:42Z): `:145` desktop 1280px failed at **31.0 s**. Phone 390px passed at **27.1 s**. `:243` took 36.6/33.0 s and `:300` took 20.1/18.6 s.
  - Attempt 2 (job 157010731153, started 18:26:34Z): `:145` desktop failed at **30.8 s**. Phone passed at **27.1 s**. `:243` took 37.6/34.1 s and `:300` took 20.1/18.0 s.
  - Both failures read `Test timeout of 30000ms exceeded.` then `apiRequestContext.delete: Request context disposed.` at spec line 236:29, which is the second cleanup DELETE. Head c3779558d, retries 0 (`playwright.config.ts:185`), timeout 30_000 (`:184`).
  - The driver's claims hold: it failed on both attempts at desktop, attempt 2 took 30.8 s, the phone run took 27.1 s, and every `M|desktop|dark|...` line through `sql reclosed prev->tls` was logged before the failure.
- **Per-step CI timing from M-line timestamps.** Attempt 2, desktop:
  - User registered 18:37:23.4. The first M line came at 35.06, so 11.6 s went to the UI login, seeding, the `/sources` load and the REST detail load.
  - REST measurements took 0.75 s. The light SQL page took 5.0 s and its measurements 0.3 s.
  - The dark `/sources` plus REST loads took 6.2 s. The dark SQL page took 4.1 s. The last M line was at 52.62.
  - Attempt 1 has the same shape: 12.4 s, 4.7 s, 6.3 s and 3.9 s.
  - The phone run (attempt 2) shows the same pattern, and its cleanup took about 0.4 s.
  - Conclusion: page loads dominate the time, at about 4-6 s each on CI under the `[dev]` (Vite dev server) project. Measurement and screenshot steps are sub-second. No single step stands out in the logged timestamps.
  - Caveat: reporter timestamps lead the computed test start by about 1.4 s (the user-log line appears before end minus duration), so the DELETE window cannot be timed precisely from this log.
- **HEL-2172 investigation** (`/home/matt/Development/helio/.concertino/runs/HEL-2172/evidence/hel2010-flake-investigation.md`) says: 8-13 s locally, 18.5 s on a passing main run, 30.8/31.7 s on failing runs, identical request multisets on head and base, no reproduction locally. That agrees with the ticket.
- **Spec file** `e2e/hel2010-source-warning-spacing.spec.ts` is 353 lines. The design's description of `:145` is accurate:
  - It visits 2 themes × (`/sources`, REST, SQL) = 6 page loads, does 4 open/close cycles and takes 4 screenshots.
  - `near(sqlActions, restActions)` at :207 is the cross-source check.
  - The M-label tag is `${viewport.name}|${theme}`, so the labels survive a per-theme split unchanged.
- **D1 reasoning holds.** `near` uses TOLERANCE 1 (:18, :128-133). Two separate `near(x, 12)` checks bound `|sql - rest|` only to 2 px, so a per-source split would weaken :207. A per-theme split keeps both sources in one test.
- **D2 pattern exists.** `e2e/hel1260-orphan-owner-repair.spec.ts:62` and `:145` use `page.addInitScript((t) => window.localStorage.setItem("helio-theme", t), theme)`. Dropping the `/sources` visit removes one page load per theme. The theme assertion is unchanged, because the current test has none either.
- **`registerAndLogin` is not API-only.** It calls `uiLogin` (`e2e/support/auth.ts:92`), which runs `page.goto("/login")`, submits, then `waitForURL("/home")` (`e2e/support/isolateLivePage.ts:31-40`). That is two page loads per test.
  - Per viewport, page loads stay at 8 total: today 2 login + 6; after the split 2 × (2 login + 2). Each test drops from 8 to 4 page loads.
  - Projection from the CI timestamps: about 15-18 s per split test on a runner as slow as run 50858558617. That is inside the design's "≤ about 20 s" target, so the plan's lever is right.
- **`e2e/support/db.cjs:68-70`** now throws when neither `E2E_DATABASE_URL` nor `DATABASE_URL` is set, so there is no shared-DB fallback for `psql()`. A Playwright run without the lane URL fails in `createRestSource`'s `psql` UPDATE, so every Playwright command must export it.
- **Scope.** The plan is test-only, touches one file, has no schema or API impact, and `skip_specs: true` is correct. AC coverage: AC1 maps to D0/1.2, AC2 to D1/D2, AC3 to D1 and task 2.1 (M-label set diff), AC4 to the design goal and a PR CI report (see CR 2), and AC5 to task 2.2. No scope drift. `:243` and `:300` are correctly out of scope.

### Verdict: REFUTE

The plan's direction is right: a per-theme split plus a theme init script is the correct lever, and the CI timestamps support it. But the two evidence tasks that the binding constraints depend on are under-specified. One of them, the scaled-timeout red, will probably not produce a red at all. Both need to be fixed before the change is built.

### Change Requests

1. **D0 / task 1.2: ground AC1 in CI timing, not only a local trace.** The failure happens only on CI, and HEL-2172 found that a local run at 8-13 s does not reproduce it. A local trace alone cannot show that "no single request or render stalls" on the runner where the test fails.
   - Revise D0 and task 1.2 so the step breakdown is built first from the M-line timestamps of run 50858558617, both attempts, read through `gh api .../actions/jobs/<id>/logs` (attempt 1 = 156973962385, attempt 2 = 157010731153). `gh run view --job <attempt-1 id> --log` silently returns attempt 2's log.
   - Add the passing HEL-2172 main run 50115181706 for contrast.
   - Explicitly account for the window between the last M line and the timeout, which is the cleanup DELETEs.
   - The local `--trace on` run becomes supplementary, giving per-request detail.
   - State that `step-breakdown.txt` is a derived summary written with Write and that it cites the job ids, not runner output.
2. **D3 / task 1.3: the scaled-timeout red is not calibrated and will often not be red.**
   - 30 s / 2.4 ≈ 12.5 s, while the current `:145` takes 8-13 s locally (HEL-2172). At `--timeout=12000` it will pass in many runs. Task 1.3 also runs the scaled run *before* the default-timeout run that would calibrate it, and it gives no instruction for what to do if the current test passes.
   - `--timeout=12000` on the full file also applies to `:300`, which takes 18-20 s on CI and has no `test.slow()`, and it can fail there too. The plan does not say how to read that result.
   - Revise as follows:
     - (a) Run the full file at the default timeout first, at least 3 times, and record the `:145` durations.
     - (b) Fix T *before* any spec edit by a stated rule. For example, T below the minimum measured current `:145` duration, with the arithmetic written into design.md. T must not be adjusted after the green run.
     - (c) State how `:243` and `:300` results under T are interpreted. Expected-fail or expected-pass must be stated per test, or the scaled run is limited with `--grep` while the full-file default-timeout run stays the C12 run.
     - (d) If the current `:145` does not fail at T in the committed red run, stop and escalate. Do not re-tune T or rerun until it goes red.
3. **tasks.md: the "## Standing Constraints" section is empty (a placeholder).** Fill it with at least the executor-relevant constraints:
   - `DATABASE_URL` (lane `helio_hel2184`, in the form db.cjs accepts; `jdbc:` is stripped at `db.cjs:71`) and `DB_USER` exported in the SAME command as start-servers.sh and as *every* Playwright run (1.2, 1.3, 3.1, 3.2). The spec's `psql()` throws without them.
   - `cd frontend && nice -n 19 npm ci` first.
   - At most 2 Playwright workers in total, everything under `nice -n 19`, and a Bash timeout of 600000.
   - Commit the red run as raw runner output (.txt) before any spec edit.
   - No product code. Separate Write/Edit calls per file. No output redirected into the change dir except verbatim runner output.
   - Stop servers with stop-servers.sh.
4. **Task 3.2: the mutation must cover the check the split was designed to keep.** D1 rejects the per-source split specifically to keep `near(sqlActions, restActions)` (:207). The only planned mutation (12 → 20) does not show that this cross-source check still runs in the split test.
   - Add a second mutation that offsets one side of that comparison. For example, `near(sqlActions, restActions + 3)` should go red while both `near(x, 12)` checks still pass.
   - In task 2.1, add a before/after count of `near(` and `expect` calls in the `:145` test body next to the M-label set diff.
5. **design.md Risks: correct the cost model.** The claim that the per-test seeding is "API-only (a few hundred ms)" is wrong. `registerAndLogin` performs `uiLogin`, which loads `/login` and `/home`: two page loads, several seconds on CI.
   - Restate the estimate from the CI timestamps. Each split test does 4 page loads instead of 8, about 15-18 s on a run-50858558617-class runner.
   - Then say what counts as "clear headroom" on the PR CI run (the ≤ about 20 s target) and which observed timing triggers the `test.slow()` fallback, so the fallback decision is not made after the fact.

### Non-blocking notes

- Where the init script goes (before or after `registerAndLogin`) does not change behaviour, because it re-applies on every navigation. Placing it before login matches hel1260 and is simplest.
- An option, not required: registering through `page.request` and dropping the UI login would remove 2 more page loads per test. It is out of scope unless the split misses the target.
- The PR CI report for AC4 should give both viewports × both themes, so four `:145`-replacement timings.
- The lane-constraints claim that db.cjs "falls back to the SHARED dev DB" is stale: `db.cjs:68-70` now throws. It is still right to export the URL, because the run fails without it.
