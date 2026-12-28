## Skeptic Report — final gate (round 1, skeptic-final-1.md)

Reviewed commit de12a8afd01bd32ea8770102e0214f106a019985 against origin/main 178e3862a (base resolved live).

### What I verified (with evidence)

**Can `decide` say reuse for a tree no complete green run tested? I found no way.**
- D1 holds: every earlier main tip B is an ancestor of P, P is in H (R5), so merging H into B gives H's tree; R6 then
  equates it with the pushed tree. Its premise is live: ruleset 14964282 is active on the default branch, has
  `non_fast_forward`, an empty bypass list, and `current_user_can_bypass: never`.
- New probe: I took the passing fixture and deleted, nulled or changed every field of every record, 612 variants. The
  unchanged control answers reuse. The survivors are fields that carry no proof (`run_number`, `parents`, the text of
  harmless events, names of ordinary changed files, an unset switch). No proof field survives.
- Live `decide` with real push values for 8c5e5b1c2: anonymous gives `reuse`, PR 1595, run 52128448128. An invalid token
  gives `full` (HTTP 401) and exit 0.
- Live `probe` on the four newest merges: 178e3862a is full (R7, `scripts/e2e-backend.sh`); 8c5e5b1c2, eafddcf19 and
  19936da84 reuse.
- Partial reruns, live: run 52128448128 had `e2e (8)` and `e2e (12)` red in attempt 1. `filter=latest` lists all 28 jobs
  under attempt 3, all `success`. The design's claim is true.
- Stacks: an upper PR is stopped by `stack`, by R3 (base) or by R4 (retarget events). A push of several commits compares
  with `before`, which I confirmed live with an older `before`.

**Can `ci-complete` be green when a test job did not run without a valid reuse? No.**
- I changed each single job result in four base states (PR, full main, full main with empty output, reuse). The only other
  green states are `reuse` being `success` or `skipped`, both harmless. All jobs skipped without reuse is red. An output
  `TRUE`, which GitHub compares without case, is red too.
- Semantics read in ci.yml: `!cancelled()` replaces the implicit `success()`, so gated jobs run on PRs although `reuse` is
  skipped; `main-caches` keeps the implicit check and stays skipped. "Re-run failed jobs" keeps the first answer, "Re-run
  all jobs" is attempt 2 and full. A failed `reuse` job turns CI red, never green.

**Would main's own run be red where reuse says green?**
- `git grep` over the scripts, configs and backend for refs, `GITHUB_*` and history: only `check:openspec` reads main's
  ref and commit times, and only for unarchived changes. R10 covers it.
- History check: I listed the failing jobs of 21 recent red or rerun main runs. All are `e2e` or `backend` test legs or
  cancelled jobs, plus one `security` advisory. None is a gated check that only main can fail. `security` still runs.

**Other points**
- Off switch: any value but `on` is full; the decide step's whole `env` is pinned by the selftest.
- Caches: `security` saves the three-lockfile npm cache, `backend-compile` the sbt and compile caches, `main-caches` the
  e2e ones on the same runner image. `caches-only` defaults to `"false"`, so other callers are unchanged.
- PR runs differ by two skipped jobs, the selftest, the bounded report-only probe and the verdict step.
- Gate records: selftest and mutation answer REUSE for this commit; logs read, 131 of 131 and 10 of 10 rules. Lint and
  format-check were recorded at cde2bb478. Since then only main's own files came in and the merge has no hand edits, so
  I did not rerun them. Spot check, my own run: selftest 131 passed, 0 failed.

### Acceptance criteria
1. Skip only on an equal, tested tree; doubt runs everything: met (R1-R10, probes above).
2. Proof from GitHub's records: met. No artifact, cache, log, status or PR text is read.
3. `ci-complete` reports and links the run: met in code and tests; first seen for real on the first eligible main run.
4. Releases: met. No release script or deploy workflow reads a CI result.
5. Jobs that do more than test: caches met. Timing data: the literal wording cannot hold together with skipping the tests
   that produce it. The linked PR run's artifacts replace it, stated openly in proposal, docs and e2e README. I accept this
   reading, provided task 6.2 puts it in the PR description so the owner sees it.
6. Each rule has a test that fails without it: met (mutation log read).

Docs are plain and match the code. UI review: not applicable, no product source changed.

### Verdict: CONFIRM

Condition already in the plan, not a change request: task 6.1. The job token's read access is unproven until this PR's own
run prints `access: token`.

### Non-blocking notes
- design.md D3 says every step of a skipped job depends on the tree only. That is slightly too strong: the Dockerfile's
  base image tags (`eclipse-temurin:21-jdk-jammy`, `21-jre-alpine`) and package mirrors can move between the PR run and the
  merge. R5 keeps that window short, and the deploy builds its own image, so nothing unsafe follows.
- Red first attempts on main are frequent (about 40 of the last 100 main runs were red or rerun; the 21 I opened were nearly all test legs).
  Reuse removes that noise and also that flake signal. The design names this; tell the owner in the PR description.
