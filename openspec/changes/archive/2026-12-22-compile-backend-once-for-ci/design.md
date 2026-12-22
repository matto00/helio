## Context

See proposal.md (Why). The `backend` job in `.github/workflows/ci.yml` is a 4-leg matrix (`shard: [0,1,2,3]`, job bound
18 min). Each leg restores the sbt dependency and compile caches, runs the PR prune canary
(`scripts/ci-prune-sbt-cas.sh`), then one "Compile and test" step: `scripts/ci-sbt.sh --deadline 840 -- ... "eval
...maxMemory; compile; testFull"` (step bound 15 min). Shard 0 of a `main` push prunes and saves both caches; leg 3 runs
`npm run selftest:ci-sbt`. Suites are LPT-packed per leg by `backend/project/TestShards.scala` over
`backend/project/test-suite-weights.tsv` (regenerated 2026-12-05 by `gen-test-suite-weights.py`; unknown suites weigh
the median).

Planning measurement (`evidence/planning-main-leg-timings.tsv`, 40 main runs, 161 distinct leg executions, from job
logs by `leg-timings.sh`): pre-test time (sbt start to first suite line) is 36 s mean when < 100 test sources compile,
144 s (max 221) for 100-999, 240 s (max 301) for a full ~1441-source test compile. ScalaTest run time is 448-516 s mean
per leg, max 690 s; legs 0/2 average ~60 s more than legs 1/3. Two deadline stops in the sample (50786743972 leg 2:
301 s pre-test, then tests that took 548 s on rerun; 50258200911 leg 2: 561 sources, 221 s pre-test). So the worst
leg is compile (up to 301 s) plus the heaviest, slowest-runner test quarter (up to 690 s) against 840 s.

Constraints: the repo is public (artifact storage is free); the Actions cache holds 7.5 of 10 GB, and
`ci-actions-cache-budget` allows large caches to be saved only from `main`, by one job. `ci-complete` must `need` every
job (`ci-required-jobs-guard`). The e2e jobs end ~28 min into a run versus ~11 min for backend legs, so a serial
compile job before the legs does not lengthen the run's critical path.

## Goals / Non-Goals

**Goals:** a full test recompile no longer counts against any test leg's deadline; the four legs are even; at least
120 s spare under the 840 s test deadline on every leg of three consecutive full-recompile runs; hangs still stopped
with today's diagnostics in every sbt step.

**Non-Goals:** see proposal.md. Also not: changing `ci-sbt.sh`'s behaviour, the forked-group settings
(`HEL924_TEST_GROUP_*`), or `TestShards` packing logic (only its weights input).

## Decisions

**D1 Compile once in a `backend-compile` job; the legs `needs:` it.** It does the cache restores, the PR prune canary,
then, exactly like the leg step (HEL-1273: `-J-Xmx3g` alone printed 1 GiB on the runner and a test compile OOM'd),
`printf '%s\n' -Xmx3g > .jvmopts` and `ci-sbt.sh --deadline <Dc> --dir . -- -batch -J-Xmx3g "eval
java.lang.Runtime.getRuntime.maxMemory; Test/compile"` (its log must print `3221225472`),
then the hand-off (D2), then, on `main` only, the prune + compile-cache save + dependency-cache save that shard 0 does
today (same `if:` conditions minus `matrix.shard == 0`), and uploads `sbt-diagnostics-backend-compile` on failure.
The legs keep their restores of the dependency cache, download the hand-off instead of restoring the compile cache,
and run the unchanged "Compile and test" command (the step name is kept: `extract-fresh-junit.py`, specs and evidence
refer to it; its `compile` is now a no-op check). Rejected: splitting compile and test into two steps per leg (still
4x compile, and only moves the budget, i.e. raising the limit by another name); a 5th leg or more forked groups
(owner's ~4-leg cap, HEL-924 contention); faster scalac flags alone (cannot remove 200-300 s, unmeasured).

**D2 Hand-off as a tar artifact, not a cache entry.** `scripts/ci-backend-compiled.sh pack|unpack` tars
`backend/target/out` (excluding `**/test-reports`) and `~/.cache/sbt` with symlinks preserved (sbt 2 leaves symlinks
from `target/out` into its CAS; `upload-artifact` alone would dereference them), `zstd`-compressed;
`actions/upload-artifact` with `retention-days: 7` (public repo, storage is free; it matches how long a flake rerun
stays reasonable). If a leg's download still fails (an expired or missing hand-off), the leg fails with an `::error::`
naming the artifact and saying to re-run `backend-compile` too. The artifact name is a `backend-compile` job **output**
(e.g. `backend-compiled-${run_id}-${run_attempt}` computed inside that job), and legs download
`needs.backend-compile.outputs.<name>`: a single-leg `gh run rerun --job <id>` (the repo's flake procedure) does not
re-run `backend-compile`, keeps its outputs, and so still finds the attempt-1 artifact; a re-run of `backend-compile`
itself uploads under a new name, so there is no same-name conflict. The unpack runs after `sbt/setup-sbt@v1`'s own
`sbt-diskcache` restore (additive into `~/.cache/sbt`); the executor confirms that ordering. Rejected: a per-run `actions/cache` entry (would evict main's entries from a nearly full 10 GB cache and breaks
the main-only-save rule). The executor measures pack/upload/download/unpack seconds and archive size on CI and records
them. If `backend/project/target` (meta-build, ~12 s per leg) round-trips safely it may be included; measured, optional.

**D3 Stale hand-off is loud.** After the leg's sbt step, a small check greps its log for `compiling N Scala source`
under `helio-backend` and emits `::warning::` with N (non-failing: a fallback recompile is slower, not wrong).

**D4 Rebalance weights.** Regenerate `test-suite-weights.tsv` with the documented command over JUnit artifacts of three
recent green `main` runs (fresh reports only, via `extract-fresh-junit.py`), keeping `--setup test-suite-setup.tsv`.
Record the predicted per-leg totals before/after (from `TestShards` LPT over old/new weights) and the measured legs.
Pass/fail input to D6: the heaviest predicted leg after rebalancing, scaled to wall time by the measured
JUnit-sum-to-ScalaTest-wall ratio of the D4 runs, must project to <= 720 s with the zero-compile boot added.

**D5 Where the time goes and why everything recompiles.** Evidence (`evidence/measurement.md`): the planning table
plus HEL-527's PR runs 50739975620, 50747093058, 50762362004, 50778577156 (five deadline stops, 1429-1441 test
sources, 293-310 s pre-test); per-leg JUnit sums vs ScalaTest wall time for the three D4 runs (tests vs uneven split);
the "Backend CI timing is profiled from CI logs" profile before and after (per-phase timings: setup, dependency
resolution, compile, test-compile, test execution; the 20 slowest suites; per-shard test counts reconciled to the
total); and a local probe in a
detached scratch worktree (`nice -n 19 sbt -J-Xmx3g`, lane-safe) counting test sources recompiled after each of: a
`backend/build.sbt` setting edit, a `backend/project/*.scala` edit, a dependency added, a widely used main signature
change, a private main body change. HEL-527 changed `build.sbt` and `project/LocalJvmHeap.scala`. Findings are
recorded; a fix for the invalidation itself is out of scope unless trivial (escalate first).

**D6 Deadlines and headroom.** Test legs keep `--deadline 840`, step 15 min, job 18 min. Metric ("leg test step"):
for the old layout, the projected test-only step = zero-compile boot (measured max 31 s over the 77 exact-hit legs)
plus the leg's ScalaTest "Run completed" time, over the planning sample and the HEL-527 PR runs; for the new layout,
the measured "Compile and test" step time (it compiles nothing). Required headroom: >= 120 s under 840 s (the HEL-2028
margin), all three pass/fail: (i) D4's projected heaviest leg after rebalancing <= 720 s, before any CI proof
(DraftPreviewHeapSpec, ~210 s in one forked group, is weighted explicitly as a single-suite floor); (ii) every leg of
the three D7a proof runs <= 720 s; (iii) the historical tail: for every sampled run whose per-suite JUnit is still
retained (14 days; the sample is 2026-12-16..22), repack its measured suite times into four legs with the new weights
(TestShards LPT), convert each leg's JUnit sum to wall time with that run's measured JUnit-to-"Run completed" ratio,
add the 31 s boot, and count legs over 720 s, before (old weights) and after; after rebalancing the count must be 0.
The old layout's worst is ~715-721 s, about 120 s spare to within 5 s, so proof runs alone cannot carry the claim.
If any check fails, stop and escalate with the numbers: raising the deadline alone is the ticket's fallback and needs the
owner. Compile job: `Dc` = measured worst cold compile (no compile-cache match) + >= 25%; Dc + ~33 s capture/grace <
step bound; worst pre-steps + step bound + worst post-steps < job bound. That worst-case rule wins over the "roughly
2-3x typical" job-timeout rule for this job (typical is ~1 min on an exact hit, so 2-3x would kill a legitimate cold
compile); the arithmetic is recorded and the spec says so.

**D7 Proofs on CI, minimal pushes.** (a) Full recompile: one scratch commit on the PR branch that forces every test
source to recompile (the cheapest trigger D5 finds; else a scratch compile-cache key prefix so nothing is restored,
the worst case), then three consecutive green runs (push + two `gh run rerun`; a PR run never saves a cache, so each rerun
recompiles everything again), each leg's step time vs 840 s recorded, plus one `gh run rerun --job <leg>` of a single
leg showing it finds the hand-off and compiles 0 sources; the commit is reverted before review. The main-only prune
and saves now in `backend-compile` can only be observed on the first `main` run after merge: that run is named in the
PR as the post-merge check. (b) Hang: one scratch commit making the compile job's sbt step hang
(e.g. `eval Thread.sleep(...)` with a short deadline), showing the step stopped by the deadline, the thread dump
captured and `sbt-diagnostics-backend-compile` uploaded, no test leg run, and `ci-complete` red; reverted. Locally,
`npm run selftest:ci-sbt` passes (wrapper unchanged) and a mutation (artifact upload step removed or `needs` dropped)
is shown caught by the relevant static guard where one exists.

**D8 Guards.** `ci-complete.needs` gains `backend-compile` (`check:ci-complete-needs` and its `:selftest`; ci-complete
treats a skipped leg as success, so the red result on a compile failure rests on this entry). `check-ci-backend-selftest-leg`
still parses the `backend:` job; it must stay green and keep failing on its mutations.

## Risks / Trade-offs

- [A cold or failed compile now blocks all four legs serially] -> backend still ends well before the e2e legs (~28
  min); compile failure surfaces once instead of four times.
- [sbt in a leg decides the restored output is stale and recompiles] -> D3 warning; proof runs must show 0 compiled.
- [Artifact transfer cost exceeds the saved compile on small changes] -> measured in D2; on an exact compile-cache hit
  the compile job is ~1 min.
- [ci.yml is already ~1,067 lines and grows] -> CONTRIBUTING's ~400-line rule names "source files"; its six most
  recent commits each grew ci.yml through the gates, so the working reading is that workflow config is out of scope.
  Growth is kept small (the logic lives in the new script, itself < 400 lines) and the PR body states this reading so
  the owner can overrule it.
- [Weights go stale again] -> unchanged regeneration command, documented in the weights header.

## Migration Plan

CI-only. Rollback: revert the PR; caches keep their keys (`backend-compile-v3-`), so no cache migration.

## Planner Notes

- Self-approved: new CI job and artifact. `actions/upload-artifact` is already used in ci.yml;
  `actions/download-artifact` is new to this repo but first-party GitHub, not a new external dependency.
- The `main` compile-cache save now runs before `testFull` instead of after it (test reports were excluded anyway).
  The first `main` run after merge compares the saved entry's size with the previous `main` entry and is named in the
  PR. Sibling lanes
  HEL-2215/2231/2216 touch backend sources, CONTRIBUTING/CLAUDE.md and cd-backend.yml, not the backend CI job.
- The brief's C11 still says "720 s deadline": stale; it is 840 s (HEL-2028).

## Executor Notes

- Action versions (skeptic-design-3 note 2): the hand-off uses `actions/upload-artifact@v7` (the newest family; ci.yml
  already mixes v4 and v7) paired with `actions/download-artifact@v8`, the release that handles the v7 uploads (v8's
  notes: "to support direct uploads in upload-artifact"). `compression-level: 0` because the tars are already zstd.
- The compile job's bounds were set from the measured cold compile (evidence/measurement.md): deadline 480 s (+53% over the
  313 s worst; 480 + ~33 s capture/grace = 513 s < the 600 s step bound), step 10 min, job 15 min (45 + 600 + 85 = 730 s
  < 900 s, unchanged because the step bound, not the deadline, enters that sum). The proof runs themselves ran with provisional wider bounds (deadline 1080 s, step 20 min, job 30 min)
  because the cold compile was not yet measured (note 1); the final bounds are first exercised by the PR's own run.
- The download failure path (note 5) is a `continue-on-error` download step plus a following `if: outcome == 'failure'`
  step; its message was shown on CI by deleting the hand-off artifact and re-running one leg (evidence/measurement.md).
- Hand-off size and cost (CI): sbt-cache.tar.zst 430 MB + target-out.tar.zst 44 MB; pack 1-4 s, upload 4-6 s, per-leg
  download 5-20 s, unpack 4-6 s.
