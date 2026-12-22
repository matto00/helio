## Skeptic Report — design gate (round 3, skeptic-design-3.md)

Reviewed on HEAD a7a4c4c5db8233c2c3d0b123c5c6ecf3a57c2fe6 (the change dir is uncommitted). I read:

- ticket.md, proposal.md, design.md and tasks.md, including its Standing Constraints
- specs/backend-ci-test-execution/spec.md and specs/ci-sbt-invocation/spec.md
- evidence/planning-main-leg-timings.tsv
- workflow-state.md (CONSTRAINTS)
- skeptic-design-1.md and skeptic-design-2.md
- the driver brief p2210.txt

I checked them against .github/workflows/ci.yml (lines 276-471 and 1030-1067), backend/build.sbt (the testFull references) and `git grep` of the artifact actions under .github.

### What I verified (with evidence)

Round-2 change requests:

1. **CR1 (the headroom tail check is pass/fail in one place and report-only in another, with no method): fixed.**
   - All four places now say the same thing, and each makes the tail check pass/fail:
     - D6 (iii): "after rebalancing the count must be 0 ... If any check fails, stop and escalate with the numbers".
     - tasks.md [C1]: "zero historical-tail legs over 720 s after repacking with the new weights (D6(iii) method); any failure: stop and escalate".
     - Task 1.4: "Check D6(i) and D6(iii) (pass/fail, method in D6) ... 0 tail legs > 720 s; escalate if not".
     - workflow-state.md CONSTRAINTS C1: "0 tail legs over 720 s after repacking (D6 iii); else escalate".
   - The method is now stated. For each sampled run whose JUnit is still retained, the executor:
     - repacks that run's measured per-suite times into four legs (TestShards LPT over the new weights);
     - converts each leg to wall time with that run's measured JUnit-to-"Run completed" ratio;
     - adds the 31 s boot;
     - counts the legs over 720 s, with the old weights and then the new.
   - D6 also explains why this check is needed. The old layout's worst leg is 715-721 s, so three proof runs cannot carry the claim alone.
   - Feasibility check:
     - The TSV sample is dated 2026-12-16..22.
     - The JUnit artifacts are kept for 14 days (`retention-days: 14`, ci.yml line ~452), and every leg uploads them `if: always()`, PR runs included.
     - The worst tail leg is in that window: 50082974061 leg 2 (TSV line 60, 2026-12-17, tests_s 690).
     - The data the method needs therefore exists today.
2. **CR2 (`retention-days: 1` breaks single-leg reruns after 24 h): fixed.**
   - D2 now sets `retention-days: 7`. It also specifies that an expired or missing hand-off makes the leg fail with an `::error::` that names the artifact and says to re-run `backend-compile` too.
   - The spec qualifies "one failed test leg is re-run on its own" with "within the hand-off's stated retention period".
   - A new scenario, "the hand-off has expired", covers the failure path.
   - The artifact name comes from a job output that includes the run_attempt, so re-running `backend-compile` itself cannot hit a same-name conflict.

Round-2 non-blocking notes:

- **`download-artifact`:** the Planner Notes now say it is new to the repo and first-party. I confirmed it: `git grep download-artifact -- .github` finds no hits. The version pin is still unstated (see notes).
- **Task 3.1 cold-compile source:** it now names "scratch cache-key prefix, nothing restored, the D7a run". There is a small residual ambiguity (see notes).
- **Main cache save now runs before `testFull`:** recorded in the Planner Notes, with the first post-merge `main` run named as the size check.
- **DraftPreviewHeapSpec:** D6 (i) now weights it explicitly as a single-suite floor.

Fresh pass on the whole plan:

3. **The current layout matches the design's Context section** (ci.yml:276-471):
   - a 4-leg matrix with an 18 min job bound;
   - the "Compile and test" step with a 15 min bound and `ci-sbt.sh --deadline 840`, plus `.jvmopts` and `eval maxMemory; compile; testFull`;
   - the compile-cache restore of `backend/target/out` and `~/.cache/sbt`, test reports excluded;
   - the PR prune canary on every leg;
   - the main-only prune and both saves on shard 0;
   - the `ci-sbt` selftest on shard 3.

   The matrix env (shard and group settings, the connector key) matters only at test run time, so one compile job with no matrix env can produce output that every leg reuses.
4. **`ci-complete` (ci.yml:1036-1067) treats `skipped` as success.** When the compile job fails, every leg is skipped, so a red `ci-complete` depends only on D8 adding `backend-compile` to `needs`. Two things already enforce that:
   - `check:ci-complete-needs` runs inside `ci-complete` itself;
   - D7b requires the proof run to show `ci-complete` red.
5. **The plan follows the ticket's order:**
   - measure first (D5, tasks 1.x);
   - then make the work smaller (one compile per run instead of four, and compile no longer counts against any test deadline);
   - then make it more even (D4);
   - and treat a deadline raise only as an escalated fallback (D6).

   For AC3, the hang proof (D7b) shows the deadline stop, the thread dump, the `sbt-diagnostics-backend-compile` upload, no legs run and `ci-complete` red, and every sbt step keeps the same wrapper. For AC2, the plan proves "room to spare on several runs in a row" with three consecutive full-recompile runs, each leg checked against 720 s.
6. **The spec deltas are consistent with the design.** The scenarios match D1-D3 and D6-D8. The job-timeout rule says the compile job's worst-case cold compile wins over the "2-3x typical" rule, and why. The ci-sbt-invocation delta adds the compile step and its 3221225472 heap scenario.
7. **I found no placeholders, TODOs or unresolved decisions that would block implementation.** The remaining executor choices are measured, bounded and named as optional, for example including `backend/project/target` in the hand-off. They do not block.

### Verdict: CONFIRM

Both round-2 defects are fixed, and the pass/fail check now reads the same in the design, the standing constraint, the task and the persisted workflow constraint. The architecture is sound and the proof plan is minimal. Each acceptance criterion has a task that produces evidence for it.

### Non-blocking notes

- **Task 3.1 vs D7a: which run supplies the cold compile.** D7a's trigger is "the cheapest trigger D5 finds; else a scratch compile-cache key prefix". Task 3.1 says the cold compile comes from "the D7a run" with the scratch prefix. If D7a uses a cheaper trigger, such as a build.sbt edit, which still restores the CAS, then "the D7a run" is not a nothing-restored run. Either use the scratch prefix for D7a (it covers both purposes) or do one extra prefix run for 3.1. The first push also needs a provisional compile deadline and step/job bounds before `Dc` is measured. Set something generous, under the step bound, and record that it is provisional.
- **Pin `actions/download-artifact`** to the same major version as the upload step that pairs with it. ci.yml mixes upload-artifact v4 and v7.
- **D6 (iii): name the runs that cannot be repacked.** Some runs have no complete JUnit for an attempt, for example a leg stopped at the deadline such as 50786743972 leg 2 attempt 1. Say whether the latest attempt's reports were used for those, so the "count = 0" result shows what it covers.
- **JUnit retention deadline.** The earliest sampled runs (2026-12-16) lose their JUnit artifacts about 2026-12-30. Tasks 1.2-1.4 should run early in execution.
- **Download failure path.** `actions/download-artifact` failing fails its own step, so the `::error::` D2 promises needs either a following `if: failure()` step or `continue-on-error` plus an explicit check. Task 2.3 should verify that the message actually appears, not just that the leg fails.
- **Spec scenario title.** "a pull request runs the prune canary on every leg" says the opposite of its THEN clause. Consider renaming it, for example "...runs the prune canary once".
