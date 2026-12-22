## Skeptic Report — design gate (round 1, skeptic-design-1.md)

Reviewed: ticket.md, proposal.md, design.md, tasks.md, specs/backend-ci-test-execution/spec.md,
evidence/planning-main-leg-timings.tsv, evidence/leg-timings.sh (uncommitted change dir on HEAD a7a4c4c5d), against
.github/workflows/ci.yml, scripts/ci-sbt.sh, scripts/ci-prune-sbt-cas.sh, backend/build.sbt,
backend/project/TestShards.scala, backend/project/test-suite-weights.tsv, backend/project/build.properties,
openspec/specs/{backend-ci-test-execution,ci-sbt-invocation,ci-actions-cache-budget}/spec.md, CONTRIBUTING.md, and
real CI logs (milestone lines only).

### What I verified (with evidence)

1. **Current layout matches the design's description.** ci.yml:276-471: 4-leg matrix, job 18 min, step 15 min,
   `ci-sbt.sh --deadline 840 ... "eval ...maxMemory; compile; testFull"`; compile-cache restore of `backend/target/out`
   + `~/.cache/sbt` (test-reports excluded) keyed `backend-compile-v3-`; PR prune canary on every leg; main-only prune
   and both saves on shard 0; selftest on shard 3. `sbt.version=2.0.9`. The "C11 says 720 s" planner note is right:
   ci.yml carries 840 (HEL-2028).
2. **Planning TSV re-derived.** 161 distinct leg executions after de-duplicating attempt copies. Per-leg mean
   ScalaTest time: leg0 516 s, leg1 448, leg2 507, leg3 450 (max 667/594/690/565) — the "legs 0/2 ~60 s more" claim
   holds. Zero-source legs (n=77) have pre-test 15-31 s, so the "~24 s with 0 sources" claim holds.
3. **Compile-once is sound for sbt 2 in principle.** The hand-off tars exactly the two paths the existing
   compile-cache entry holds, restored to the same absolute paths (`/home/runner/...`) on a checkout of the same
   commit. The existing exact-key restores already prove sbt 2.0.9 then compiles 0 sources on a fresh checkout (77
   legs above). Symlinks from `target/out` into the CAS are a real hazard (ci.yml:349-352 documents run 37382209230
   failing on dangling links), and D2 handles it by tarring both trees with links preserved. No compile-affecting
   setting reads the shard env (`build.sbt` reads `HELIO_TEST_SHARD_*` / `HEL924_*` only inside the uncached
   `Test / testGrouping` and `concurrentRestrictions`), so a compile job without the matrix env produces outputs the
   legs can reuse. Sizes from PR run 50947903868 `backend (0)`: compile cache 372 MB compressed; ac 145M + cas 588M +
   target/out 686M on disk. Transfer cost is plausible and D2 measures it.
4. **The PR population supports the fix more strongly than the main sample does.** I ran the lane's own
   `leg-timings.sh` on HEL-527's PR runs (PR #1537): 50739975620, 50747093058, 50762362004, 50778577156. Five DEADLINE
   legs: 1429-1441 test sources and 293-310 s pre-test (more than the design's main-only max of 301). Completed legs
   on the same pushes ran tests in 354-547 s. Taking the compile out would leave those PR legs far under 840. The
   design's sample is main-only (40 runs), although the ticket says HEL-527 hit the limit "on several pushes", which
   were PR runs.
5. **Critical-path claim.** Run 50969486267: backend legs finished 11.5 min after the run started, e2e at 28.5 min, so
   a serial compile job ahead of the legs does not lengthen the run.
6. **The ticket's order is respected.** It measures first, then makes the work smaller (3 of 4 compiles removed, and
   compile no longer counts against a test deadline) and more even (D4), and keeps raising the limit as the fallback.
   Rejecting "split compile and test into two steps per leg" as "raising the limit by another name" is a fair call.
7. **ci-complete** (ci.yml:1038-1056) treats `skipped` as success. When the compile job fails, the legs are skipped,
   so the red result rests entirely on `backend-compile` being in `needs`. D8 adds it there, and D7b checks that
   ci-complete goes red. That is adequate.
8. **ci.yml length.** ci.yml is 1067 lines. Its six most recent commits each grew it (1017, 1019, 1026, 1049, 1053,
   1067). CONTRIBUTING.md:24 and rule 1 (:366-369) apply the limit to "source files" and exempt only Markdown by name;
   YAML workflow config is not explicitly covered. See the non-blocking notes.

### Verdict: REFUTE

The architecture is sound and I would build it. But the headroom criterion this change is judged by is not
well-defined: as written it either cannot be met or passes by a few seconds. The design also has one concrete CI
defect (partial reruns) and three missing contract or command details. All of these are cheap to fix in the
artifacts now and expensive to find in execution.

### Change Requests

1. **D6 / the "room to spare" criterion is ill-defined and its margin is overstated (brief point 2).** D6 requires
   "the worst measured leg sbt step (planning sample + the proof runs) <= 720 s". The planning sample's `step_s`
   includes compile under the old layout: 799, 782, 781 s and two 840 DEADLINE rows. Read literally, the criterion
   fails before any work starts. Read as a test-only projection (zero-compile boot, max 31 s, plus `tests_s`), the
   sample's worst leg is 690 + 25-31 ≈ 715-721 s (run 50082974061 leg 2), and a directly measured zero-compile leg
   already took 701 s (50872278384 leg 2). That is 120 s of spare time to within about ±5 s, before rebalancing. The
   proposal's "raising the deadline not needed per the measurements" is therefore not yet supported with margin.
   Revise D6 (and the spec delta) to:
   (a) define the metric explicitly: projected test-only step = zero-compile boot plus measured ScalaTest time, over
   the planning sample *and* the HEL-527 PR runs;
   (b) make D4's predicted heaviest leg after rebalancing (LPT over the new weights) a pass/fail input with a stated
   threshold. The existing requirement "Backend shard packing weights reflect current suites", scenario "the heaviest
   leg has headroom", already demands that, and D4 currently only "records" it;
   (c) say what happens if the projection after rebalancing is still above 720 s: the ticket's fallback, with numbers.
   Three proof runs (12 legs) cannot see a tail that appears in about 3 of 161 legs, so they cannot carry the headroom
   claim alone.

2. **D2 artifact name keyed by `github.run_attempt` breaks the standard single-leg rerun.** `gh run rerun --job <id>`
   on one failed leg (the repo's documented flake procedure) re-runs that leg and its dependents only, not
   `backend-compile`. The leg's attempt number becomes 2 while the artifact was uploaded under attempt 1, so the
   download fails and a flake rerun turns into a hard failure. Specify the name so that a partial rerun still finds it,
   for example by exposing it as a `backend-compile` job output (`needs.backend-compile.outputs.<name>`), which is
   preserved when the upstream job is not re-run. Still avoid a same-name re-upload conflict when the compile job
   itself is re-run. Add a scenario to the spec delta and cover it in D7, for example by re-running one leg of a proof
   run with `gh run rerun --job`.

3. **D1's compile command omits `.jvmopts`, which is what actually sets the 3 GiB heap.** ci.yml:410-417 (HEL-1273):
   `-J-Xmx3g` alone printed 1 GiB on the runner, and a test compile OOM'd at 1 GiB. The compile job is exactly where a
   full test compile now happens. D1 must write `printf '%s\n' -Xmx3g > .jvmopts` in the compile step, as the leg step
   does, and the evidence must show the compile job printing `3221225472`.

4. **Missing contract deltas.**
   (a) `ci-sbt-invocation` enumerates every CI sbt step ("backend 'Compile and test', security ..., e2e backend start"),
   and its heap scenario names "Compile and test". The new compile step needs a MODIFIED delta.
   (b) `backend-ci-test-execution` "Every CI job owned here has a bounded run time" lists the jobs it governs and
   requires roughly 2-3x the typical duration. Add `backend-compile`, and reconcile it with D6's
   "cold compile + 25%" rule. On an exact hit the job is about 1 min, so a cold-compile bound may be well over 3x
   typical. State which rule wins.
   (c) `backend-ci-test-execution` "Backend CI timing is profiled from CI logs" binds "the change that alters backend
   CI execution". It requires per-phase timings (setup, dependency resolution, compile, test-compile, test execution),
   the 20 slowest suites before and after, and a test-count reconciliation. D5 and tasks 1.x do not plan this. Plan it
   in measurement.md (most of it falls out of D4's JUnit pull), or MODIFY the requirement with a reason.

5. **Task 2.2 names a non-existent script.** `check:ci-required-jobs` is not in package.json. The guard is
   `check:ci-complete-needs` (and `:selftest`). Fix D8 and task 2.2 so the red-first mutation in 4.1 targets a real
   guard.

### Non-blocking notes

- **Brief point 1 (soundness): yes, with CR2/CR3 fixed.** The legs compiling 0 sources rests on the same mechanism as
  today's exact-key restore, which is demonstrated across 77 legs. D3's warning is the right backstop. `sbt/setup-sbt@v1`
  also restores its own `sbt-diskcache` entry (361 MB, run 50947903868) into the sbt cache before the compile-cache
  step. Unpacking over it is additive, but the executor should confirm that ordering and the CI-cache-budget claim
  (7.5/10 GB) account for it.
- **Brief point 4 (proofs): adequate and minimal**, with CR2's rerun check added. `gh run rerun` of a PR run restores
  main's entry again (PRs never save), so the full-recompile condition repeats across all three runs. The main-only
  prune and saves, moved into the new job, can only be observed after merge. Say so, and name the first post-merge
  main run as the check.
- **Brief point 5 (ci.yml length):** CONTRIBUTING exempts only Markdown by name, but six consecutive merged PRs grew
  ci.yml past 1000 lines through the gates, so the working interpretation is "workflow config is not a source file".
  Keep the growth small (D2's script carries the logic), keep `scripts/ci-backend-compiled.sh` under 400 lines, and
  state the interpretation in the PR body so the owner can overrule it. If the owner wants this enforced, the
  remedies are a reusable `workflow_call` file for the backend jobs, or a ruling. I do not escalate this; it is not a
  blocker.
- Include HEL-527's PR runs (verified item 4) in measurement.md. They are the "slow jobs" AC1 asks about, and they
  show pre-test up to 310 s, above the design's stated 301 s max.
- D5's five local full-recompile probes are heavy on a three-lane desktop. Some answers (for example, build.sbt or
  `project/*.scala` edits → 1441 sources) can be read from CI logs of past runs that made exactly those edits, such as
  HEL-527. Prefer that where it suffices.
- `DraftPreviewHeapSpec` weighs 210 s, a single-suite floor inside one forked group. Weight it explicitly when
  predicting the rebalanced heaviest leg.
