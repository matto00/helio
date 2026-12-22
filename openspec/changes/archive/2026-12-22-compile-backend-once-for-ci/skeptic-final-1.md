## Skeptic Report — final gate (round 1, skeptic-final-1.md)

Reviewed HEAD: `fea4857694a68225f7d6b1b1abb5a5195ce384b8`. The base was resolved live with `resolve-review-base.sh` (exit 0):
`92412ad1e`, which equals `origin/main` after a fresh `git fetch`. `git merge-base --is-ancestor origin/main HEAD` holds.
This is a CI-only change, so no servers were started and the UI step was skipped.

### What I verified (with evidence)

**AC1: we know where the time goes.**
- `evidence/measurement.md` separates the cost into three parts:
  - compile before the first suite: 134-310 s on a full recompile;
  - tests ("Run completed"): 354-690 s;
  - uneven split: old packing 939/868/1000/916 s against new 931/930/931/930.
- I re-pulled the baseline stop myself. Main run 50786743972 attempt 1, `backend (2)`:
  - conclusion failure, "Compile and test" took 846 s;
  - its log shows `compiling 32` + `229` main sources, then `compiling 1441 Scala sources ... test-classes`.
  - The other legs of that attempt took 652/659/694 s.
- The "why every test recompiles" finding is backed by the committed probe logs (`evidence/probe/*.txt`). I grepped the
  compile lines myself:
  - D2 (`UserId`'s declared parents changed): 1 + 225 + 97 main sources and 1489 test sources;
  - A, B, C, D and E: 0 test sources.
- The finding is stated honestly. It is limited to the five probed edit kinds, says compiler options were not probed,
  and MISTAKES.md carries the same caveat.
- I checked the attribution "HEL-527 was a core-model API change" against `git show --stat c47525357`. That commit edits
  `domain/model/DataSource.scala` and `SourceConfigs.scala`, adds a `ConnectorAuthType` case, and touches 30+ other main
  files. That fits the 32 + 229 + 1441 cascade, and probes A/B rule out its `build.sbt` and `project/` edits.
- **Met.**

**AC2: a full recompile finishes with room to spare on several runs in a row.**
- I pulled every attempt of run 51068027883 myself through the jobs API: per-step durations, plus milestone log lines only.
- The scratch head was `4be009a9` on `scratch/hel-2210-ci-proof`. PR #1556 is CLOSED and the remote branch is gone.
- "Compile and test" step seconds per leg, against the 840 s deadline:

  | Attempt | Legs 0 / 1 / 2 / 3 (s) |
  | --- | --- |
  | 1 | 469 / 416 / 597 / 527 |
  | 2 | 602 / 611 / 482 / 546 |
  | 3 | 461 / 412 / 584 / 452 |

  - The worst leg is 611 s, which leaves 229 s spare and is under the 720 s headroom line.
  - All three tables in measurement.md match these numbers exactly.
- The compile job's step took 313 / 192 / 217 s. Its log shows `compiling 951 ... classes` and
  `compiling 1489 ... test-classes` in attempts 1, 2 and 3. That is a genuinely cold, full compile.
- In every leg I sampled, the log carries `ans: Long = 3221225472` and
  `ci-backend-compiled: this leg compiled 0 Scala sources of helio-backend, as intended`.
- `ci-complete` was success in attempts 1 and 2. In attempt 3 it failed only on e2e (6) and e2e (8), which do not need
  `backend-compile`; all four backend legs were success.
- Attempt 4 (single-leg rerun) shows `backend (1)` success:
  - download 10 s, then a step of 465 s;
  - its log shows 0 sources compiled and `Run completed in 7 minutes, 23 seconds`;
  - `backend-compile` was not re-run (its job carries attempt 3's 217 s).
- **Met.** "Several runs in a row" means three consecutive attempts of one run on the same code. Each attempt recompiled
  cold, because a PR never saves a cache and the scratch cache prefix matched nothing. That is a fair reading.

**AC3: a hang is still stopped and leaves today's diagnostics.**
- In the compile job, hang run 51062527604 (head `e6d63a3d`, scratch branch) shows the stop and its diagnostics:
  - `ci-sbt: deadline 60s exceeded -- capturing diagnostics`;
  - `thread dump via jcmd (610 lines) -> threads-2542.txt`;
  - `##[error]ci-sbt: sbt did not finish within its 60s in-step deadline; thread dump captured`.
- The same run shows the rest of the failure path:
  - `Upload sbt hang diagnostics` = success, and the artifact `sbt-diagnostics-backend-compile` exists (7093 bytes);
  - `backend` = skipped and `ci-complete` = failure;
  - Pack and Upload of the hand-off = skipped.
- On the legs, the hang path is unchanged code. The diff leaves these as they were:
  - the `ci-sbt.sh --deadline 840` command;
  - `timeout-minutes: 15` (step) and `18` (job);
  - `Upload sbt hang diagnostics` (`sbt-diagnostics-backend-shard-N`, `if: failure()`).
- The new `Warn if this leg recompiled` step only reads `$RUNNER_TEMP/sbt-diagnostics/sbt.log` (ci-sbt.sh:32 writes it
  there) and always exits 0, so it cannot mask a failure or remove a diagnostic.
- **Met.**

**Ticket order: measure first, smaller and more even, raising the limit as a fallback.**
- The legs' 840 s deadline, 15-minute step and 18-minute job bounds are not raised.
- The work per leg is smaller, because compile moved out of the legs, and more even, because the weights were regenerated
  (1,004 to 1,274 suites).
- The compile job's 480 s is a new limit on a new step, not a raised one.
- **Respected.**

**Expired hand-off.**
- Attempt 5, `backend (0)`, shows:
  - `##[error]Unable to download artifact(s): Artifact not found for name: backend-compiled-51068027883-3`;
  - then `##[error]The compile output artifact 'backend-compiled-51068027883-3' could not be downloaded (expired after 7 days, or missing). Re-run the backend-compile job too`;
  - Unpack and "Compile and test" skipped, and the job failed. This matches the claim.

**Gates re-run fresh at fea485769. Each exited 0 (non-evidence runs, output read in full):**
- `selftest:ci-backend-compiled` ("all passed")
- `check:ci-complete-needs` (8 needs, including `backend-compile`) and its `:selftest`
- `check:ci-sbt-guard` (no-pattern-kill ok, selftest-leg ok) and its `:selftest`
- `openspec validate compile-backend-once-for-ci`: valid

**Debris.**
- No scratch cache prefix remains: both compile-cache steps use `backend-compile-v3-${{ runner.os }}-`.
- No `backend/src` file is in the diff, so the `UserId` scratch edit is gone.
- The real branch was never pushed.
- The evidence scripts call `gh auth token` into a variable and commit no secret value.
- The `/home/matt` paths in the probe logs have ample precedent: 4,131 archive files already carry them.

**Final compile bounds (480 s / 10 min / 15 min) were never run on CI. I judge this acceptable:**
- The deadline mechanism is the same `ci-sbt.sh` that was proven at 60 s (the hang) and at 1080 s (the proofs). Only the
  integer changes.
- 480 s is 167 s above the worst of three cold samples (313 s). The old full-recompile pre-test time of 293-310 s
  included sbt boot from a partial cache, so it is no worse.
- The arithmetic holds:
  - 480 + ~33 = 513 s, under the 600 s step bound;
  - 45 + 600 + 85 = 730 s, under the 900 s job bound.
- Caveat for the record: the PR's own run will compile incrementally from main's cache. It will exercise the 480 s and
  10/15-minute bounds and the prune canary, but nowhere near the worst case. Do not cite it as a worst-case proof.

**ci.yml length: 1067 lines on the base, 1175 at HEAD (+108).**
- CONTRIBUTING.md:24 binds "source file[s]". Each of the last 8 commits that touched ci.yml grew it, by 3-23 lines, with
  no split.
- design.md Risks states that reading and commits to putting it in the PR body for the owner.
- I accept that reading as non-blocking. It does need an owner decision eventually, and this PR is the largest single
  growth so far.

### Verdict: CONFIRM

### Non-blocking notes
- The PR body must state:
  - the ci.yml file-length reading (+108 lines, workflow YAML treated as not a "source file"), so the owner can overrule it;
  - that the PR's own run exercises the final 480 s bound only on an incremental compile;
  - the first `main` run after merge as the check on the main-only prune and saves;
  - that the mutation-red evidence was committed with the implementation.
- The stale comments on the leg are historical and harmless:
  - ci.yml "Compile and test" still lists "the main-only prune and saves on shard 0" among the post-steps;
  - the 18-minute job comment counts the 107-183 s prune canary in its 106 s pre-steps.
  - A one-line "(before HEL-2210)" marker would stop a future reader re-deriving the bound from them.
- Queueing: in attempt 1 `backend-compile` started 709 s into the run, waiting for a runner, and the last backend leg
  ended at 1816 s against e2e's 2221 s. Backend is still off the critical path, but by ~400 s rather than the ~17 min the
  design implies.
- `evaluation-2.md` is untracked in the worktree. The orchestrator should commit it with the delivery.
- One transient tool reading: the first `gh api .../jobs/<id>/logs | grep` returned nothing. That call rejects terminal
  escape sequences, so it was a measurement artifact, not missing logs. I re-ran every log read with `gh run view --log
  --job` before using it.
