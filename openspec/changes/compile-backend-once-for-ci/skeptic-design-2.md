## Skeptic Report — design gate (round 2, skeptic-design-2.md)

Reviewed on HEAD a7a4c4c5db8233c2c3d0b123c5c6ecf3a57c2fe6 (change dir uncommitted): ticket.md, proposal.md,
design.md, tasks.md (incl. Standing Constraints), specs/backend-ci-test-execution/spec.md,
specs/ci-sbt-invocation/spec.md, evidence/, workflow-state.md, skeptic-design-1.md, against .github/workflows/ci.yml,
package.json, openspec/specs/{backend-ci-test-execution,ci-sbt-invocation,ci-actions-cache-budget}/spec.md,
scripts/check-ci-complete-needs.mjs, scripts/check-ci-backend-selftest-leg*.mjs, backend/project/extract-fresh-junit.py
and the driver brief p2210.txt.

### What I verified (with evidence)

Round-1 change requests:

1. **CR1 (headroom metric): mostly addressed.** D6 now defines the metric (old layout: zero-compile boot, max 31 s,
   plus ScalaTest "Run completed"; new layout: the measured "Compile and test" step), sets 720 s as the bar, and makes
   D4's projected heaviest leg a pass/fail input (D4 last sentence, D6(i)). It also names the fallback: escalate with
   numbers. The old tail is real. In the planning TSV, 50082974061 leg 2 has tests_s 690, so 690 + 31 = 721 s, and
   50872278384 leg 2 has step_s 701 with 0 sources. Residual defect: see new CR1 below.
2. **CR2 (rerun-safe artifact name): addressed in design.** D2 makes the artifact name a `backend-compile` job output
   that includes `run_attempt`, and the legs read `needs.backend-compile.outputs.<name>`. A spec scenario ("one failed
   test leg is re-run on its own") and a D7a proof (`gh run rerun --job <leg>`, 0 sources compiled) now cover it.
   Whether `download-artifact` in attempt 2 can read an attempt-1 artifact is a platform behaviour I cannot prove from
   the repo. The D7a single-leg proof is exactly the empirical check that settles it, which is adequate. Residual: see
   new CR2 (retention).
3. **CR3 (.jvmopts): addressed.** D1 writes `printf '%s\n' -Xmx3g > .jvmopts` before `ci-sbt.sh`, which matches
   ci.yml:414-416 (working-directory backend, `--dir .`). Task 4.4 requires the compile job to print `3221225472`.
4. **CR4 (contract deltas): addressed.**
   (a) `ci-sbt-invocation`: a MODIFIED delta adds "backend compile" to the enumerated sbt steps and to the heap
   scenario. The requirement name matches openspec/specs/ci-sbt-invocation/spec.md:9 exactly.
   (b) "Every CI job owned here has a bounded run time" is MODIFIED. It names the compile job and states that the
   worst-case cold compile rule wins over the 2-3x rule, with a "cold compile is not mistaken for a hang" scenario.
   (c) "Backend CI timing is profiled from CI logs" is now planned in D5 and task 1.2: per-phase before/after, the 20
   slowest suites, and a per-shard count reconciliation.
   The other two MODIFIED requirement names also match the base spec (lines 111 and 132). The dropped base clause
   "fixed per-leg work SHALL NOT be concentrated on the cache-saving leg" is moot once the saves leave the legs. That
   is acceptable.
5. **CR5 (guard name): addressed.** D8 names `check:ci-complete-needs` (package.json:48, plus `:selftest` at :49).
   scripts/check-ci-complete-needs.mjs fails any ci.yml job missing from `ci-complete.needs`, so the red-first mutation
   in 4.1 has a real target. `check:ci-backend-selftest-leg` (package.json:27) also exists.

Fresh checks:

6. **The compile job can produce output the legs can reuse.** The matrix env (`HELIO_TEST_SHARD_*`, `HEL924_*`,
   `CONNECTOR_MASTER_KEY*`, ci.yml:298-319) only matters to test grouping and runtime. The hand-off covers the same two
   paths the existing compile-cache entry holds (ci.yml:359-363), and today's exact-key restores already compile 0
   sources (77 legs in the TSV with `test_sources_compiled` 0 and pre_s <= 31).
7. **Cache-budget contract still holds.** openspec/specs/ci-actions-cache-budget/spec.md:10-28 requires "exactly one
   job per run" to save, and only on main. Moving the saves from shard 0 to `backend-compile` keeps that. No delta is
   needed.
8. **Brief alignment.** The plan follows the ticket's order: measure first (D5, tasks 1.x), then make the work smaller
   (one compile, not four) and more even (D4), with raising the deadline as an escalated fallback only (D6). The hang
   proof (D7b) has a short-deadline scratch commit, a thread dump, the diagnostics artifact, no legs run, and
   `ci-complete` red. That meets "red before / green after". The proof has three consecutive full-recompile runs, with
   each leg's time against 840 s.
9. **Planning sample dates** are 2026-12-16 to 2026-12-22, inside the 14-day JUnit retention (ci.yml:440), so the
   per-suite repacking that new CR1 asks for is feasible from data that already exists.

### Verdict: REFUTE

Narrow: two plan-level defects. Both are cheap to fix in the artifacts. Everything else from round 1 is fixed, and the
architecture is sound.

### Change Requests

1. **The headroom tail check (D6 iii) contradicts Standing Constraint C1, and its "after rebalancing" method is
   undefined.**
   - D6 says: "if (i) fails, or (iii) still leaves legs over 720 s after rebalancing, stop and escalate". That makes
     the tail a pass/fail trigger.
   - tasks.md Standing Constraint [C1], which is also persisted in workflow-state.md CONSTRAINTS as binding, says
     "Pass = <= 720 s on D4's projected heaviest leg, on every leg of the three proof runs, and *reported* for the
     historical tail". That makes the tail report-only.
   - Task 1.4 ("the tail share before/after; escalate if not") can be read either way.

   Separately, D6 defines a leg's "projected step" as the boot plus the ScalaTest time measured under the old
   packing. A historical leg has no "after rebalancing" value under that definition. An implementer could compute it
   by:
   (a) repacking each sampled run's per-suite JUnit times with the new weights; or
   (b) scaling old legs by a predicted ratio; or
   (c) skipping it.
   Each would give a different escalation decision.

   Fix: make D6, C1 and task 1.4 say the same thing (pass/fail or report-only, with a reason), and state the method.
   The suggested method: for every sampled run whose JUnit artifacts are still retained, repack that run's measured
   per-suite times with `TestShards` LPT over the new weights, add the 31 s boot and the measured
   JUnit-to-wall ratio, and count the legs over 720 s. Name explicitly any runs that cannot be re-projected.

2. **`retention-days: 1` on the hand-off artifact breaks the single-leg-rerun scenario after 24 h (D2, spec scenario
   "one failed test leg is re-run on its own").** The repo's flake procedure is a literal `gh run rerun --job <id>`.
   On PRs that often happens hours later, including the next morning after an overnight run. Once the artifact has
   expired, the rerun leg's download fails hard. The spec promises it "finds the compile job's output from the earlier
   attempt", unconditionally.

   Fix: either
   - set a retention that covers the realistic rerun window (for example 3-7 days; public-repo artifact storage costs
     nothing, per design Context), or
   - qualify the spec scenario with the window and have the leg fail with a clear `::error::` telling the operator to
     re-run the whole run.

### Non-blocking notes

- Planner Notes say "actions already used in ci.yml". `actions/download-artifact` is not used anywhere under
  .github/ (`git grep download-artifact -- .github`: no hits). It is first-party, so this is not a new-dependency
  concern. Correct the note, and pin it to the same major as the upload step it pairs with (ci.yml mixes
  upload-artifact v4 and v7; v4 upload / v4 download is the known-compatible pair).
- Task 3.1: name where the "measured cold compile" comes from. A D7a run using the scratch compile-cache key prefix
  (no restore at all) is the true worst case. A build.sbt-edit trigger still restores the CAS and may understate it.
  HEL-1287's historical cold legs were 237-385 s (ci.yml:280).
- Today's shard-0 cache save happens after `testFull`, and the new one happens after `Test/compile`. If `testFull`
  ever wrote `ac` or CAS entries, the saved content changes. The spec's "prune result is unchanged" scenario compares
  the same input, so it would not notice this. Have the post-merge main check record the entry size against the
  previous main entry (the ci-actions-cache-budget "does not accumulate history" scenario).
- Round 1's note still stands: weight DraftPreviewHeapSpec (~210 s, a single-suite floor in one forked group)
  explicitly in D4's projected heaviest leg.
- D6's `Dc + ~33 s < step bound` arithmetic should be re-checked once `Dc` is measured (a cold compile of ~385 s +
  25% = ~480 s fits comfortably in, for example, a 10 min step).
