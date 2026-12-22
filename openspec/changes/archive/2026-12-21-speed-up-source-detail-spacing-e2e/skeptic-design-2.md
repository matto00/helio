## Skeptic Report — design gate (round 2, skeptic-design-2.md)

Reviewed: the uncommitted change dir `openspec/changes/speed-up-source-detail-spacing-e2e/` (ticket.md, proposal.md, design.md, tasks.md, .openspec.yaml, workflow-state.md) on worktree HEAD d8260a94772ba6ca4579c0c0edfe515b79185792. `git status` shows only the untracked change dir. Spawn-cwd guard: READY.

### What I verified (with evidence)

- **CI ground truth, main run 50858558617, e2e (14).** I read both attempts with `gh api --allow-escape-sequences repos/{owner}/{repo}/actions/jobs/<id>/logs | sed (strip ANSI) | grep`. No log was saved. Plain `gh api .../logs` returns a one-line refusal ("contains terminal escape sequences"), so the flag is needed.
  - Job 156973962385 is attempt 1, started 17:30:42Z. Job 157010731153 is attempt 2, started 18:26:34Z. Both ran head c3779558d, and both concluded failure.
  - On both attempts `:145` desktop failed with `Test timeout of 30000ms exceeded.` followed by `apiRequestContext.delete: Request context disposed.` at spec 236:29. Phone `:145` passed on both. `:243` took 36.6/33.0 s on attempt 1 and 37.6/34.1 s on attempt 2. `:300` passed.
  - Attempt 2 desktop timestamps: register at 23.44, first M at 35.06 (+11.6 s), light SQL reclosed at 41.11, dark REST at 47.35, last M at 52.62, ✘ at 55.64. The phone run's last M came at 21.08 and its ✓ at 21.49, so the 3 cleanup DELETEs take under 0.4 s there.
  - Attempt 1 has the same shape. The design's Context figures (page loads 4-6 s each, measurement steps sub-second) match.
  - On desktop the gap from the last M line to the reported failure is 2.6-3.0 s. The test starts at or before the register log line, so the 30 s timeout fires at most about 0.8 s after the last M line. The rest is the reporter and teardown. That is consistent with D0's caveat that the DELETE window cannot be timed precisely, and D0 makes the executor account for it explicitly. I see no sign that the DELETE itself stalls.
- **Contrast run 50115181706** exists and its e2e (14) passed (job 154522324164). The HEL-2172 investigation (`/home/matt/Development/helio/.concertino/runs/HEL-2172/evidence/hel2010-flake-investigation.md`) checks out:
  - lines 8 and 12: 8-13 s locally, CI 2.4x slower, 18.5 s desktop and 16.9 s phone on the passing run;
  - line 21: identical /api request multisets on head and base.
- **Round-1 change requests, each checked against the revised artifacts:**
  1. CI-first breakdown: addressed. D0 and task 1.2 name both job ids, the `gh run view` pitfall, the contrast run, the last-M-to-timeout window, "derived summary via Write", and the local trace as supplementary.
  2. Calibrated red: addressed. D3 says:
     - the default-timeout runs come first (3x);
     - T = floor(0.75 x min), rounded down to 500 ms, and is fixed before any spec edit;
     - `--grep "source detail panel"` matches only line 145 (I checked with grep; line 7 is a comment), so `:243` and `:300` are excluded;
     - if the run is not red, escalate, with no re-tune.

     Also, `playwright.config.ts:186` sets `fullyParallel: false`, so this file's tests run serially on one worker in both the full-file runs and the grep runs. The load conditions are therefore comparable, and T is calibrated sensibly.
  3. Standing Constraints: filled in tasks.md. They match db.cjs (`e2e/support/db.cjs:68-71`: it throws without `E2E_DATABASE_URL`/`DATABASE_URL`, strips `jdbc:`, and reads `DB_USER`).
  4. Cross-source mutation: addressed (task 3.2 (b)). It is correct. With both gaps around 12, `restActions + 3` gives a difference of 3, which is more than TOLERANCE 1 (spec :18, :128-133), while both `near(x, 12)` checks still pass. Task 2.1 adds the count of `near(`/`expect`.
  5. Cost model: corrected. The Risks section now says the UI login costs 2 page loads (`e2e/support/isolateLivePage.ts:31-40`). D4 sets the headroom threshold (≤ 20 s for each of the 4 timings) and the escalation fallback in advance.
- **D1 (per-theme split)** is still correct. `near(sqlActions, restActions)` at :207 needs both sources in one test. The M tag `${viewport.name}|${theme}` (:154) survives a per-theme split unchanged.
- **D2 (init script)**: the pattern exists at `e2e/hel1260-orphan-owner-repair.spec.ts:62` and `:145`. Per-test users are unique: `uniqueEmail` adds a timestamp and a random number (`e2e/support/auth.ts:45-48`), so the per-theme tests cannot collide on registration.
- **Projection check.** I worked it out from attempt 2's timestamps. One split test costs about 11.6 s (login, seed and the REST load, minus one `/sources` load of about 3 s) + 0.75 + 5.0 + 0.3 + 0.4 cleanup, which comes to about 15-16 s. That is consistent with D4's projection of 15-18 s and is under the 20 s threshold on a runner that slow. On the passing-run class (18.5 s today) the split test projects to about 10 s.
- **Scope.** Test-only, one file (353 lines), `skip_specs: true`, no API or schema impact. Every AC maps to a task: AC1 to 1.2, AC2 to 2.1/D1/D2, AC3 to 2.1/3.2, AC4 to 3.3/D4, AC5 to 2.2.

### Verdict: REFUTE

Narrow. The plan is sound and all five round-1 requests are fixed. One gap is left in the red/green evidence path: what happens when the green at T fails. Together with an inconsistent `test.slow()` rule, it lets the scaled green become vacuous. It needs two short text edits.

### Change Requests

1. **D3 and task 3.1: define what happens when the green fails at T, and forbid `test.slow()` during the scaled runs.**
   - D3 defines only the red-side failure path (4: not red means escalate). If one of the four split tests fails at `--timeout=T` in task 3.1, the plan does not say what to do.
   - The only escape hatch the proposal offers is `test.slow()`. Under `--timeout=T` that triples T, as D3.3 itself notes for `:243`. A split test with `test.slow()` would then pass a 3T budget, which is above the old test's own local duration. That green proves nothing about the change.
   - Add to D3 and to task 3.1: the split tests carry no `test.slow()` and no `test.setTimeout` in the scaled runs. If any split test fails at T, T is not re-tuned and the run is not repeated until it goes green. The executor stops and escalates with the measured durations, using the same options as D4.
2. **proposal.md: make the `test.slow()` rule match D4.**
   - proposal.md "What Changes" says "No `test.slow()` unless the split alone leaves no clear headroom (stated with its reason in design.md if used)". That reads as permission for the executor to add it on their own judgement if they write down a reason.
   - D4 says it must not be added silently: report the timings and raise it to the driver.
   - Reword the proposal line so that `test.slow()` is added only after a D4 or CR1 escalation is answered, never by the executor alone.

### Non-blocking notes

- Risks, shard-weight bullet: "the file's total time barely changes" is a little optimistic. Each split test opens a fresh browser context, so each one pays a cold first app load (`/login` under the Vite dev server). Today each viewport pays 1 cold load; after the split it pays 2, plus a second register-and-seed. The increase is a few seconds per viewport on CI. It does not affect the per-test budget, and regenerating the shard weights is not needed for correctness. Just do not report it as "unchanged".
- The `--allow-escape-sequences` flag is needed for `gh api .../jobs/<id>/logs` on these jobs. Task 1.2 could mention it so the executor does not take an empty grep as "no matches".
- The lane-constraints claim that db.cjs falls back to the shared DB is stale (round 1 already noted this). db.cjs now throws without the URL. The tasks' C1 wording ("db.cjs psql() throws without them") is the accurate one.
