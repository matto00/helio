## Skeptic Report — design gate (round 2, skeptic-design-2.md)

Reviewed HEAD: f1d7f7a7a3029b16ba79f7c48dc12f412a598cdb. The change dir is still uncommitted (`?? openspec/changes/fix-palette-e2e-open-timeout/`).

### What I verified (with evidence)

- Spawn-cwd guard: `READY ambient=/home/matt/Development/helio/.concertino/scratch/driver branch=bug/palette-e2e-open-timeout/HEL-2118`.
- I read the lane brief, ticket.md, skeptic-design-1.md, proposal.md, design.md and tasks.md.
- Spec ground truth: `openPalette` is at :28-38 (the blur at :29, the press/count poll at :30-37 with a 10 s poll timeout). :152 is `page.goto("/")` and :153 is `openPalette(page)`, after `grantee.context.close()` at :149. The design describes the spec accurately.
- `playwright.config`: `timeout: 30_000` (:184), `retries: 0` (:185) and `trace: "retain-on-failure"` (:203). A failing attempt-1 therefore has a retained trace, so Decision 1's trace reading is feasible.
- Artifacts for run 49122536804 (`gh api .../runs/49122536804/artifacts`):
  - one `playwright-report-shard-10` (15:02:28Z);
  - two `playwright-json-shard-10` (15:02:27Z and 15:20:18Z);
  - two `e2e-runner-shard-10` (15:02:26Z and 15:20:16Z).
  All are unexpired. So the claim "TWO of each name" is not exact for every run: the report appears to upload only once here. The plan's selection rule (match `created_at` to the attempt-1 job's completion time) still selects the right one, so this does not block.

Round-1 change requests, checked against the revised artifacts:

1. Premise corrected. proposal.md "Why" and design.md "Context" now state what each of the four logs shows (:34, :29, and two with no call site), the 30.5-31.1 s ends, and the 21.2 and 24.7 s reruns. The "always at :153" framing is gone. Met.
2. H0 (budget exhaustion) is named in Decision 1 and in task 1.3, with its prior evidence. Met.
3. The trace reading covers the whole test: the duration of every action, the time left at :152, press count and timings, mount state, 429s, and runner-sampler load. The discriminating rules are fixed in advance. Met.
4. Attempt-1 artifact selection is specified in Decision 1 and task 1.1. Met.
5. Decision 3 is conditional on the cause. The H0 fix shape is to shrink or split the test with its assertions intact, and a boot wait alone does not count unless measured. Met.
6. The proof gates are strengthened:
   - the probe must match the trace signature at a stated ~1.35-1.45x factor;
   - unfixed repeat runs, plain and under load, are saved as .txt, and a green plain run counts as a guard, not proof;
   - after the fix, max and p90 under load are recorded against 30 s;
   - a mutation re-red is required (task 4.1).
   Met.
7. Escalation trigger: there is no H0 fix unless the press count and the time left can be extracted from at least one trace, and the plan escalates when neither cause is supported. Met.

Round-1 non-blocking notes: the sibling-spec durations are listed under H0 (Decision 5), and the `evidence:` tests' leg load is noted in Context. "Standing Constraints" is now filled in.

I found no placeholders, contradictions between proposal, design and tasks, scope drift or uncovered acceptance criteria:

- AC1 (root cause first) is covered by tasks 1.x and 2.x.
- AC2 (fix the cause, with no timeout or retry) is covered by 3.1 and the non-goals.
- AC3 (repeat-each 10 with 2 workers, and a red probe) is covered by 2.2 and 4.1-4.3.

No contract delta is needed for a test-only change, and `skip_specs` is consistent with that.

### Verdict: CONFIRM

### Non-blocking notes

- **Calibrate the probe's load by observed slowdown, not the dial value.** A CDP `setCPUThrottlingRate` of 1.4 does not produce a 1.4x test slowdown: it throttles only the renderer, not the backend or the Playwright runner. The CI slowdown was host-wide. Choose the throttle or load factor so that the sibling `evidence:` tests (or the test's own pre-:152 steps) slow down by ~1.35-1.45x against the plain run, and record that measurement in root-cause.md. A parallel-load generator may reproduce the host-wide shape more faithfully. Stop it by exact PID, per the lane brief.
- **Artifact count.** Not every run has two `playwright-report-shard-10` artifacts (49122536804 has one). Select by attempt-1 timing as planned, and record which artifact id was read for each run.
- **Splitting under `mode: "parallel"`.** If H0 leads to a split, the new tests run beside the four `evidence:` tests on the same leg. Measure leg-level duration as well as per-test headroom (design Risks already says "measured, not assumed").
