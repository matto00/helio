## Skeptic Report — design gate (round 1, skeptic-design-1.md)

Reviewed HEAD: f1d7f7a7a3029b16ba79f7c48dc12f412a598cdb (branch bug/palette-e2e-open-timeout/HEL-2118; the change dir is uncommitted).

### What I verified (with evidence)

- Spawn-cwd guard: `assert-cwd.sh` printed `READY ambient=/home/matt/Development/helio/.concertino/scratch/driver branch=bug/palette-e2e-open-timeout/HEL-2118`.
- I read the lane brief, ticket.md, proposal.md, design.md and tasks.md. There are no spec deltas, and `skip_specs: true` is consistent with a test-only change.
- Spec code: `openPalette` is at spec :28-38. It blurs at :29, then polls `press Control+k` plus `count()` with a 10 s poll timeout. :153 is the owner's call after `page.goto("/")` at :152 and the grantee context close at :149. The design's description of the spec is accurate.
- Job 151106880074, attempt 1, read through `gh api --allow-escape-sequences .../jobs/151106880074/logs`: `Error: locator.count: Test timeout of 30000ms exceeded`, `> 34`, `at openPalette (...:30:3)`, `at ...:153:3`, duration **30.9 s**. The orchestrator's fact checks out.
- **The other three failing jobs do not show the same thing**, and the proposal's "always inside openPalette at :153" is not supported by their logs:
  - 151119536361 (HEL-2110 PR): `Error: page.evaluate: Test timeout of 30000ms exceeded`, `> 29` (the **blur**, before any Ctrl+K press), at :153:9, duration 31.1 s.
  - 151150939027 (after HEL-2107): `Test timeout of 30000ms exceeded.` with **no error line and no stack at all**, duration 30.5 s.
  - 151166880800 (after HEL-2112): the same, with no stack, duration 30.6 s.
- Passing reruns on attempt 2 of the same leg (jobs 151116044898 and 151159549352) put the test at **21.2 s and 24.7 s**. The sibling `evidence:` tests in the same file took 10.8-13.1 s on the reruns and **15.7-17.1 s** on failing attempt 1 of 49122536804, so the whole leg ran about 35-45% slower when the test failed. 21-25 s times about 1.4 is about 30 s, which is the test budget.
- Artifacts: `playwright-report-shard-10` and `playwright-json-shard-10` are unexpired for all four runs. **Each run has two artifacts of each name**, attempt 1 and the passing rerun, told apart only by `created_at`. Each run also has an `e2e-runner-shard-10` artifact (the runner sampler, which records host load), and the design never mentions it.

Taken together, this is consistent with H0: **the test's whole 30 s budget runs out on a slow leg, and :153 is simply the last step and the place the clock happens to stop.** It does not show a palette that never opens. In one of the four failures the time ran out before any key press (:29), and two have no call site. H0 is not proven, since the traces are the evidence that decides it, but it is the leading hypothesis on the evidence I gathered. The plan does not name it.

### Verdict: REFUTE

The plan's structure is sound: diagnose from the traces, reproduce red, fix at the cause, mutate, then repeat. But its framing and gates leave a symptom fix able to pass:

- Every candidate cause (a boot race, a focus swallow, a 429, an unmounted palette, leg-10 neighbours) assumes "Ctrl+K does not open the palette".
- Decision 1 reads the timeline only "between goto("/") and the timeout".
- Decision 3 already prescribes a fix ("wait on the boot signal, then a single press"), and that fix mainly removes a little wasted time.
- The `--repeat-each=10` gate on an idle desktop very likely passes on the UNFIXED code too.

The result is that "add a boot wait" could clear every gate while the real cause, a test that runs too close to its budget under CI load, stays in place.

### Change Requests

1. **Correct the premise in proposal.md "Why" and design.md "Context".** State per run what the four logs actually show:
   - 151106880074 fails at :34 (`locator.count`).
   - 151119536361 fails at :29 (`page.evaluate`, before any press).
   - 151150939027 and 151166880800 show no call site.
   - All four end at 30.5-31.1 s, against passing durations of 21.2 and 24.7 s.

   Do not write "always inside openPalette at :153" or "Ctrl+K is pressed in a poll and never appears" as a fact.
2. **Add H0, budget exhaustion on a slow leg, as an explicit candidate cause in Decision 1 and task 1.2**, with the leg-wide slowdown above as its prior evidence.
3. **Widen the trace reading to the whole test, not just the owner window.** For each of the four traces, record:
   - the duration of every action from test start to timeout;
   - the time left when :152 `goto("/")` began;
   - how many Ctrl+K presses were actually dispatched, and how long each press and count took;
   - whether the palette host was mounted at each press.

   Also read `e2e-runner-shard-10` for host load in the failing window. Set the discriminating rule in advance:
   - "palette defect" needs several presses dispatched, with real time left and the app booted, and a count of 0 each time;
   - "budget exhaustion" means few or no presses and the earlier steps inflated.
4. **Specify artifact selection.** Download the **attempt-1** artifact of each name (match it to the attempt-1 job's completion time or `workflow_run` attempt, not just the name). Otherwise the executor may read the passing rerun's trace.
5. **Make Decision 3 conditional on the cause, and add the H0 fix shape.** Remove the pre-chosen "boot wait + single press" as the default. If H0 is confirmed, the fix at the cause shrinks the test's own work so it fits the existing budget with measured headroom under the reproduced load. Examples: split the test at the grantee/owner seam into independent tests, or drop redundant navigation and registration. The tests' assertions stay intact, with no `test.slow()`, raised timeout or retry, as already non-goals. A change whose only effect is to shave incidental time (the boot wait included) does not count as fixing H0 unless the measurement shows it removes the overrun.
6. **Strengthen the proof gates in tasks 2.x and 4.x:**
   - (a) The red probe must reproduce the cause identified in step 1, matching the failure signature the traces show (for H0: a 30 s overrun under a stated CPU-throttle or parallel-load factor that matches the measured 1.35-1.45x slowdown). An arbitrary forcing that produces a timeout does not qualify.
   - (b) Before the fix, run `--repeat-each=10 --workers=2` on the UNFIXED spec, both plain and under the probe's load, and save it as .txt. If the plain run is green, record that it is a regression guard and not proof of the fix. The probe (red before, green after, red again on mutation) is the proof.
   - (c) After the fix, record the test's duration under the probe's load (max and p90 over the repeats) against the 30 s budget, so "fits with headroom" is measured, not asserted.
7. **Escalation trigger.** If the traces support neither H0 nor any palette-side cause conclusively, escalate as the Risks section already says. Add explicitly that a fix may not be shipped on H0 when the press count and the time left cannot be extracted from at least one trace.

### Non-blocking notes

- Sibling specs that use `openPalette` (hel516, hel1634, hel519, hel503): if H0 is the cause, list their durations against budget rather than changing them.
- The `evidence:` tests in the same file run in parallel with :76 (`mode: "parallel"`), and each registers two users, which adds to leg load. That is worth noting in root-cause.md.
- `tasks.md` has an empty "Standing Constraints" heading. Either fill it from the lane brief (C12 red commit as .txt, lane DB C14) or drop it.
