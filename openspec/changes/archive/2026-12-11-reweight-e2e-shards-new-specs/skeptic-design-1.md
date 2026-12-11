## Skeptic Report — design gate (round 1, skeptic-design-1.md)

Reviewed at HEAD e7acd522a12a0f1c58f791158a48349b845ef7ae (change dir untracked). Scratch for this review:
`/home/matt/Development/helio/.concertino/scratch/HEL-2074/skeptic-design/`.

### What I verified (with evidence)

- **Spawn guard:** `assert-cwd.sh` printed `READY ambient=/home/matt/Development/helio branch=task/regenerate-e2e-shard-weights/HEL-2074`.
- **Decision 2 (fewer than five runs) is correct.** `scripts/e2e-shard/attribute.mjs` `weightsFromRuns` pushes a
  file's per-run sum only for runs that contain the file ("Files absent from a run skip it"), then takes the median of
  those samples. A spec in one run is weighted from that one sample. This matches the design's expectation.
- **Desktop/phone split specs do not trip `--list` ambiguity.** Both 4-line files call
  `defineAddSourceSpacingSuite`, whose describe title includes `${viewport.name} ${viewport.width}px`
  (`e2e/support/hel2034-add-source-suite.ts:172`), so their title paths differ.
- **Candidate runs** (`gh run list --branch main --workflow ci.yml`): 48741413898 (e7acd522a, attempt 2, in progress
  now; attempt 1 failed), 48733750326 (0c65851a6, att 2), 48723777012 (dd7ea5b03, att 2), 48699523617 (76649ba9f),
  48693336002 (ae06224dc); next older is 48683549612 (e1b5d362b). I downloaded the last four plus 48683549612:
  every leg report has `unexpected=0 flaky=0`.
- **The duplicate-artifact premise in Decision 1 is false for the runs at hand.** 48723777012 has two
  `playwright-json-shard-6` artifacts (06:08:04 and 06:41:19, per the artifacts API). `gh run download` exited
  without error and silently kept one: the kept report's `stats.startTime` is 06:20:00, so it came from attempt 2. The
  design's replacement rule ("a run whose download fails on duplicate rerun artifacts") would never fire here. The
  real guard is `validateRunReports` (`scripts/e2e-shard/reports.mjs`): it rejects a run that does not have exactly 8
  reports, or whose stats show unexpected > 0 or flaky > 0. Decision 1 names neither the flaky rejection nor what to do
  when `weights` throws.
- **New specs, measured per run** (sum of seconds; table median is 46 s over 222 rows):
  hel2033 handles 253/262/239, fit-and-chart 110/137/110, screenshots 59/43/48; hel2034 five files at 17-69;
  hel2035 resource-folders 145 and layout 63 (one run each, 48733750326); **hel2047-audit-server-sort 59/41**;
  hel2064 7/6/10/9; hel2048 none yet. The design's list of new specs leaves out
  `hel2047-audit-server-sort.spec.ts` (dd7ea5b03). `weights` will still cover it mechanically, but task 2.4's
  "per-new-spec run counts" would miss it.
- **Capacity (Decision 5).** In both runs I measured, each leg's summed test duration (the unit `shard-weights.tsv`
  uses) is 1.96-1.99 x its Playwright wall time, because there are 2 workers. Run 48733750326: summed 16,066 s, so the
  mean leg is about 2,008 weighted s, about 1,014 s (16.9 min) of Playwright. Job minus Playwright wall was 2.8-3.6
  min (e2e (6): 23.3 min job, 1,185 s wall; e2e (5): 16.4 min job, 815 s wall). A perfectly balanced plan therefore
  predicts a job of about 20 min. Even freshly weighted, legs spread about 3 min in 48683549612 (807-980 s wall). The
  slowest leg is likely to land at 21-23 min, against the design's own "<= ~21 min" target.
  - Decision 5's trigger ("the balanced plan's mean leg weight itself predicts a leg near 25 min") gives no
    conversion from weight to minutes, no overhead figure and no threshold. So as written it cannot fire, and it does
    not say what happens in the likely 21-25 min band. The check is not operational.
- **Decision 6 (CLAUDE.md).** `schemas/panels/panel.schema.json:49-53` agrees with the sentence: read-time only, live
  resolvable Output panels, omitted on `removed`/unbound/other panel types/other routes, never persisted. e7acd522a
  touches `PanelProtocol.scala` and `PublicPanelListResolver.scala` as task 1.1 says.
- **Scope.** The proposal and tasks change data and docs only. There is no ci.yml frontend edit. `skip_specs: true` is
  justified because no requirement changes. The AC "no defaulted specs" is narrowed for specs with no main timing,
  which is consistent with the owner's ruling in the driver brief.

### Verdict: REFUTE

The approach is sound: the tool is mechanical, Decision 2 matches the code, and the run choice is reasonable. Three
cheap revisions are needed before execution. They cover the acceptance signal and the replacement rule, which are
exactly where this ticket can go wrong.

### Change Requests

1. **Make Decision 5 operational (design.md Decision 5, tasks.md 2.6/3.2).** State the conversion and the thresholds:
   - Predicted Playwright wall per leg is about weight / 2. I measured 1.96-1.99 on runs 48733750326 and 48693336002;
     the executor re-measures it on the chosen runs.
   - Job overhead is about 3-3.6 min.
   - Name the numeric escalation trigger. For example, escalate if the after-plan's max leg weight / 2 + 3.6 min
     exceeds 21 min, or if the mean leg alone exceeds about 19 min.
   - State what to do when PR CI's slowest leg lands between the target (~21) and 25 min. Is it escalate, report and
     proceed, or one rerun as a second sample? One PR run is a single sample, and total wall varied 13% across
     same-day main runs (7,060 s vs 7,976 s).
   - Require the after-plan's predicted max leg (in minutes, via that conversion) in evidence.md next to the PR CI
     result.
2. **Fix the run-replacement rule (Decision 1, task 2.2/2.3).** Duplicate-named rerun artifacts did not fail the
   download: run 48723777012 downloaded cleanly and kept attempt 2's shard-6.
   - Replace a run when `weights` rejects it (wrong report count, `unexpected > 0` or `flaky > 0`), not only when the
     download fails.
   - For any run with duplicate-named `playwright-json-shard-*` artifacts, record in evidence which attempt's report
     was kept, by its `stats.startTime` against the artifact `created_at` times.
   - Note that a green leg with a flaky test is rejected.
3. **Complete the new-spec list (design.md Context, task 2.4).** Add `hel2047-audit-server-sort.spec.ts`
   (dd7ea5b03) to the specs merged since e1b5d362b, so its run count and weight appear in evidence.

### Non-blocking notes

- If 48741413898 (attempt 2) goes green, the five runs are exactly 48741413898, 48733750326, 48723777012, 48699523617
  and 48693336002. hel2035's two specs then get 2 samples and hel2048 gets 1. If it does not go green, 48683549612 is
  the fifth run (all its reports are clean). hel2035 then rests on one sample and hel2048 stays defaulted.
- Decision 6 could add that `outputKind` reaches every caller the route admits (public/share-token included), per the
  schema description. That is optional; the one-sentence limit comes first.
