## Evaluation Report — Cycle 1 (evaluation-1.md)

Reviewed HEAD: `0b25871e281404c0662fa7a0e607b787f9ebc097` (base resolved live: `92412ad1e`, which is origin/main).
Worktree clean. Two-dot and three-dot diffs against the base are identical. The merge `0b25871e2` has parents
`100810320` and `92412ad1e` and no combined-diff hunks, so the merge from main is clean and touched nothing of this change.

### Phase 1: Spec Review — FAIL (evidence completeness only)

- AC1 (where the time goes): met. measurement.md covers compile vs tests vs split, from CI logs and JUnit. I fetched the
  JUnit of the three D4 runs myself and re-ran `repack.py`. It gives exactly 555 / 490 / 542 s for 50941895767 /
  50951827158 / 50959858033, the D6(i) figures claimed.
- AC2 (full recompile, room to spare, several runs): met. I pulled the step times myself from the jobs API for run
  51068027883 attempts 1-5. They match the evidence table exactly. Legs' "Compile and test":
  469/416/597/527, 602/611/482/546 and 461/412/584/452 s. The worst is 611 s of 840 s, under the 720 s C1 line. Compile
  job: 313/192/217 s. Attempt 4 re-ran only `backend (1)` (a new job id), which downloaded and unpacked the hand-off and
  ran for 465 s. In attempt 5, `backend (0)` ran "Report a missing compile output", which failed, and Unpack and Compile
  and test were skipped.
- AC3 (hang still stopped, diagnostics kept): met. I checked run 51062527604 through the API. `backend-compile` failed:
  its compile step ran 62 s against a 60 s deadline, and "Upload sbt hang diagnostics" succeeded. The artifact
  `sbt-diagnostics-backend-compile` (7,093 bytes) exists. The `backend` matrix was skipped and `ci-complete` failed.
  Milestones show the jcmd thread dump (610 lines) and the 3221225472 heap line.
- Standing Constraint C1: honoured on all three counts. (i) 555 s, reproduced by me. (ii) Worst 611 s, reproduced from
  the API. (iii) 0 tail legs over 720 s, max 636 s. I spot-checked the method on the three runs I fetched but did not
  re-fetch all 40.
- Same content as the proofs: `git diff 4be009a95 HEAD` (the proof commit) on ci.yml differs only in (a) the scratch
  cache prefix `backend-compile-scratch2210-` -> `backend-compile-v3-` and (b) the bounds: deadline 1080 -> 420 s,
  step 20 -> 10 min, job 30 -> 15 min. Both are disclosed. `scripts/ci-backend-compiled.sh`, its selftest,
  `scripts/ci-sbt.sh`, package.json and the weights file are byte-identical. In `backend/project`, only a docstring in
  `extract-fresh-junit.py` differs. The scratch `UserId` parent edit is reverted on HEAD. The hang commit `e6d63a3d6`
  changed only the compile command line. No scratch branch remains on the remote.
- Tasks 1.1-4.5: all marked done and they match the diff. No scope creep. No application code changed.
- **Issue P1-1 (CR1): cited probe evidence is not in the tree.** measurement.md:5 says "Runner outputs are saved whole
  (`*.txt`, `*.tsv`, `probe/*.log`)". The D5 table (measurement.md:14-19) cites eight `probe/probe-*.log` files. They
  exist only in the worktree: `.gitignore:27 *.log` ignores them and `git ls-files evidence/probe` is empty. The spec
  scenario "why one change recompiles every test file ... from a reproducible probe" and brief C12 ("`*.log` is
  gitignored: commit ... as .txt") both need them committed. Otherwise they are destroyed at cleanup and the PR cites
  files it does not contain. (I read them locally, and their counts match the table, e.g. D2: 1 + 225 + 97 main and 1489
  test.)

### Phase 2: Code Review — FAIL (two narrow documentation defects; all gates green)

Fresh gate runs. Files changed: `.github/**`, `scripts/*.sh`, `package.json`, `MISTAKES.md`, `backend/project/*`,
openspec. No `frontend/**`. I ran these in the delivery worktree, or in a detached scratch worktree at HEAD where root
`node_modules` was needed (that worktree has since been removed). All passed:
- `check:ci-complete-needs` and its `:selftest`; `check:ci-sbt-guard` (includes `check:ci-backend-selftest-leg`) and
  its `:selftest`; `selftest:ci-backend-compiled`; `selftest:ci-sbt`; `selftest:ci-prune-sbt-cas`;
  `selftest:ci-backend-cache-key`; `check:openspec`; `check:openspec-version`; `openspec validate
  compile-backend-once-for-ci` reports valid.
- `npm run lint` (eslint, max-warnings 0) passes in the clean worktree. Rendered scripts are absent there, so CON-313
  does not apply.
- `npm run format:check` passes. ci.yml parses as YAML.
- Backend: a local `sbt testFull` (no shard env) never reads `test-suite-weights.tsv`; see `build.sbt:224-236`, where
  the hash grouping is used when unsharded. It therefore cannot exercise this diff. Instead I ran
  `HELIO_TEST_JVM_XMX=2g HELIO_TEST_SHARD_INDEX=i HELIO_TEST_SHARD_COUNT=4 nice -n 19 sbt -J-Xmx3g -batch "show
  Test/testGrouping"` for i = 0..3 on the merged tree. All four exited 0, and `TestShards.select` verifies the
  exactly-once partition before returning. The CI proof legs ran full `testFull` on all four shards with these weights
  (14,193 tests succeeded, equal to before). No sbt process was left running.
- Mutations, all caught:
  - `backend-compile` dropped from `ci-complete.needs`: check-ci-complete-needs exits 1, naming the job.
  - Selftest leg moved to shard 0: check-ci-backend-selftest-leg exits 1.
  - `ci-backend-compiled.sh` with `tar -h` (deref): selftest FAIL x2.
  - Exclude removed: FAIL.
  - check-log regex broken: FAIL.
  - Dangling check disabled: FAIL.
  - Missing-archive check disabled: FAIL.
  - Not caught statically: dropping `needs: backend-compile` from the legs. No guard (and no actionlint) catches it.
    At runtime it fails loudly through the unpack `::error::`, not silently. D7 only asks for a static guard "where one
    exists". Recorded as a suggestion.
- Weights: I regenerated them with the documented command (`gen-test-suite-weights.py --setup
  test-suite-setup.tsv`), using JUnit I fetched and filtered myself through `extract-fresh-junit.py`. The output is
  byte-identical (`cmp`) to the committed file: 1,274 suites, "setup rows applied: 143 of 143". The only test classes not
  covered are `ConnectorAuthChangeCredentialSpec` and `ConnectorCredentialUseSpec`. Both came from HEL-2228 on main,
  after the sample, and weigh the median by design.
- Artifact actions: upload-artifact@v7 with download-artifact@v8. CI shows the pairing working: 8 downloads in attempts
  1-3 and the attempt-4 re-run. The diagnostics upload stays on v4, consistent with the legs.
- `check-log` regex against real runner output: the proof log line `compiling 1489 Scala sources to
  .../helio-backend/test-classes` matches it. ci-sbt.sh writes all sbt output to `$RUNNER_TEMP/sbt-diagnostics/sbt.log`
  (ci-sbt.sh:30-38), which the check reads.
- Skipped hooks (CON-185): all three commits disclose `git commit -n`, giving the CON-313 reason. Content is covered by
  my runs above. jest (`npm test`) was not run by the executor and is not triggered by these paths. No changed file is
  JS or TS.
- File size: the new scripts are 82 and 83 lines. ci.yml grows 1067 -> 1173. CONTRIBUTING's rule names "source files".
  The design's reading that workflow config is out of scope matches history: the last 8 commits to ci.yml each grew it
  (e.g. 1053->1067, 1026->1049) through the gates. I accept the reading. The PR body must state it, as the design says.
  MISTAKES.md (577 -> 587) is a doc, not a source file.
- Compile-job bound judgment (deadline 420 s, step 10 min, job 15 min): safe, with a modest margin. The measured cold
  worst is 313 s over only 3 samples, with a 1.6x runner spread (192-313 s). Independent support: in the old layout,
  HEL-527's PR legs recompiling ~1,430 test sources (incremental main) reached pre-test 163-302 s over 16 leg rows
  (hel527-pr-leg-timings.tsv). A cold compile adds the ~55 s main compile, so a plausible worst is ~310-365 s, still
  under 420 s. 420 + ~33 s fits the 600 s step bound, and the job arithmetic (45 + 600 + 85 = 730 < 900) holds. The
  final bounds and the PR prune canary in the new job (skipped in the proofs because of the scratch cache prefix) have
  zero CI runs so far. The PR's own CI is their first exercise and must be green before merge. Widening is a suggestion,
  not a CR.
- **Issue P2-1 (CR2): stale present-tense comment.** `.github/workflows/ci.yml:500-501` reads "not shard 0: shard 0
  alone carries the main-only prune and cache saves". Since this change no leg carries them; `backend-compile` does.
- **Issue P2-2 (CR3): MISTAKES.md states more than the evidence shows, and misplaces files.** `MISTAKES.md:219-221`
  says "settings, dependency, new-member and body edits do not" recompile every test source. The probe tested one
  setting (`Test / javaOptions`) and one dependency. A `scalacOptions` setting edit is not covered and, in general, does
  invalidate everything, so this binding trap list would mislead. `MISTAKES.md:221-223` says "A leg's `.jvmopts`/heap,
  weights (...) and the evidence scripts are in `openspec/changes/archive/*compile-backend-once-for-ci/evidence/`".
  `.jvmopts` and the weights are not there: `.jvmopts` is written by the ci.yml step and the weights are in
  `backend/project/`.
- Everything else is clean: DRY (the logic is in one script), readable, typed N/A, no dead code, no over-engineering.
  Errors are loud at the boundaries (missing or empty archive, dangling links, download failure). check-log is
  deliberately non-failing, per D3.

### Phase 3: UI Review — N/A

No UI-trigger paths changed (no `frontend/**`, ApiRoutes, `schemas/**` or `openspec/specs/**`; only change-dir spec
deltas). No servers were started.

### Overall: FAIL

### Change Requests
1. Commit the eight D5 probe runner outputs. Copy each `evidence/probe/probe-*.log` verbatim to a tracked `.txt` (e.g.
   `evidence/probe/probe-D2-main-parent.txt`, content unchanged). Update measurement.md:5, :7 and the Log column at
   :14-19 to the `.txt` names, so the PR contains the evidence it cites.
2. `.github/workflows/ci.yml:500-501`: reword the HEL-1926 rationale so it does not claim shard 0 carries the main-only
   prune and saves. For example: "the last leg ... not shard 0 (HEL-1926: shard 0 then also carried the main-only prune
   and saves, which moved to `backend-compile` in HEL-2210)".
3. `MISTAKES.md:219-223`: (a) narrow the claim to what was probed. For example: "a `Test / javaOptions` edit, an added
   dependency, a new member or a method-body change did not (HEL-2210 probe); a compiler-option change was not probed".
   (b) Fix the location sentence: the evidence scripts are under the archived change's `evidence/`; the weights are in
   `backend/project/test-suite-weights.tsv` (regenerate with `gen-test-suite-weights.py` over `extract-fresh-junit.py`
   output); `.jvmopts` is written by the CI step.

All three are documentation and evidence fixes with no behaviour change. The CI proofs stay valid: none of these files
is ci.yml logic, the script or the weights. CR2 touches only a comment.

### Non-blocking Suggestions
- Consider widening the compile deadline to ~480-540 s (step 10 min still holds: 540 + 33 < 600). The current 420 s
  rests on 3 cold samples with a 1.6x runner spread, and a false stop there now blocks all four legs (recovery is one
  job re-run, the same as before). If you keep 420 s, name the PR's own run and the first main run as the checks on it.
- A static guard (or actionlint) that every `needs.<job>.outputs` reference has `<job>` in that job's `needs:` would
  catch the "needs dropped" mutation before CI. It fails loudly at runtime today. Follow-up candidate (MINOR).
- Red evidence for the new selftest and guard is mutation-red, committed with the implementation (897261751) rather
  than in an earlier commit. That fits a guard that is red by mutation and labelled as such. Say so in the PR body.
- PR body: name the first main run after merge as the observation of the main-only prune and saves in
  `backend-compile`, and state the ci.yml file-length reading (design Risks).
- Follow-up candidate (MINOR, observation): the legs are even by weight (931/930/931/930), but wall times within one
  attempt still spread ~200 s (412-611 s), and the heaviest leg changes between attempts. That is runner and forked-group
  variance, not the weights.
