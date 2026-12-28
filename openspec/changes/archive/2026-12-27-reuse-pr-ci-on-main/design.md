## Context

A PR run tests `refs/pull/N/merge` (head H merged into main's tip B at that time). After the merge GitHub keeps the run
record (head commit and its tree, path, event, jobs) but not the merge commit, and `pull_requests` is empty. The tested
tree therefore has to be derived. `ci.yml` has `permissions: contents: read`; run, job, PR, compare and issue-event records
of this public repository are readable without any right (checked: HTTP 200 anonymously); job logs are not (403).

## Goals / Non-Goals

Goals: skip the test jobs on main when the proof holds; fail towards a full run. Non-goals: see proposal.

## Decisions

**D1. How the tested tree is known.** Let M be the pushed commit and P the `before` of the push. If P is an ancestor of H,
every earlier tip B of main (main is append-only by ruleset) is also an ancestor of H, so merging H into B gives H's own
tree. Then `tree(M) == tree(H)` proves the PR run tested M's tree, whichever B it was. No timestamp, log or merge ref is
needed. If P is not an ancestor of H (two merges close together, a stale branch) the tested tree is unknown: full run.
Rejected: reading the merge SHA from job logs (needs a right, and PR code writes logs); an artifact or cache written by the
PR run (forgeable); recomputing the merge with a guessed B.

**D2. The rules.** Reuse needs ALL of these. Anything else, including a missing field, a page that may be truncated, an
HTTP error after the retries, a timeout or an exception, gives a full run and a one-line reason.

| # | Rule | Stops |
| - | --- | --- |
| R1 | the switch is on (`HELIO_CI_REUSE` unset or exactly `on`) | off switch |
| R2 | event `push`, ref `refs/heads/main`, not forced, run attempt 1 | other triggers; "Re-run all jobs" forces a full run |
| R3 | exactly one merged PR with `merge_commit_sha == M`, base `main`, head repository = this repository | direct push, revert by push, forks |
| R4 | that PR is the only one ever opened from its branch, and its issue events hold neither `base_ref_changed` nor `automatic_base_change_succeeded` (GitHub's own retarget of a stacked PR); a full page of events (100) is doubt; the PR's own record has no `stack` property | a green run against another base with a weakened ci.yml |
| R5 | P is an ancestor of H (compare: `behind_by == 0`) | merges close together, stale branch |
| R6 | `tree(M)` equals `head_commit.tree_id` of the run in R8 | any difference |
| R7 | P...M changes nothing under `.github/`, `scripts/` or root `package.json` (renames count on both sides; 300+ files = doubt) | a change to CI or to this check |
| R8 | the newest `pull_request` run of path `.github/workflows/ci.yml` for H, from H's branch and this repository, is `completed` / `success` | other workflows named CI, a rerun in progress, a later red run |
| R9 | that run's latest-attempt jobs are exactly the jobs and matrix legs ci.yml defines, all `success`; only `reuse` and `main-caches` are `skipped` | skipped, missing or extra jobs |
| R10 | M's tree has nothing in `openspec/changes/` but `archive` (read from M's tree, not from P...M) | `check:openspec` reads `origin/main`, which PR checkouts lack: only main's run catches a completed change that was merged unarchived |

A rerun counts only through R9: a partial rerun's latest attempt lists every job with its current result. R9's expected
names are parsed from the checked-out ci.yml with js-yaml (matrix lists included), so HEL-2263's new leg counts need no
edit; a matrix shape the parser does not know is doubt. The PR list for M can lag the push, so R3 retries an EMPTY list
for up to 60 s; a list with another PR is an answer. All lists are read with `per_page=100`; a full page is doubt.

**D3. Trust.** Only run, job, PR, issue-event, commit and compare records are read; GitHub writes them. Commit statuses, check runs, artifacts,
caches, logs and PR text are never evidence. Because the trees are equal, the PR ran the same ci.yml that main would run.
D1 relies on the ruleset that forbids non-fast-forward pushes to main without bypass; the docs say it must stay.
Limit: ci.yml and this script on main come from M itself, so a merged PR that edits them could switch the protection off.
It could equally weaken ci.yml today; review is the guard. R7 makes such a merge run everything unless the edit defeats R7.

Premise of skipping: every step of a skipped job depends on the tree only (apart from outside inputs that can move, such as Docker base image tags;
the PR run read those hours earlier). Checked against ci.yml, the scripts and the
tests: `check:openspec` is the one exception (R10). The structure test fails when a gated job gets a step whose `if`, `run`
or `env` names `github.event_name`, `github.ref` or `github.base_ref`; the probe step is the only allowed one.

**D4. What runs on main under reuse.** `reuse`, `security`, `backend-compile`, `main-caches`, `ci-complete`.
`security` needs nothing from `reuse` and queries live advisories. `backend-compile` is unchanged and saves the sbt and
compile caches and setup-sbt's own cache. The setup-node npm cache with three lockfiles is saved by `security`. The
`e2e-node-modules-*`, `e2e-apt-debs-*` and two-lockfile npm caches are saved only by the e2e jobs today, so `main-caches`
(ubuntu-24.04, the same runner image as `e2e`, or the apt key differs) calls the same composite action with a new input
`caches-only: "true"`, which skips Java, sbt, the backend, the browsers, the health wait and Vite. The keys stay defined
once. This also covers a lockfile change that reached main without a run (GITHUB_TOKEN merges start none).
Timing data is NOT uploaded by main under reuse: the JUnit, jest and Playwright reports need a real test run, and the PR run that `ci-complete` links holds the
same artifacts under the same names for the same 14 days. The regeneration commands take any green ci.yml run id. Docs say so.

**D5. Wiring.** `reuse` has `if: github.event_name == 'push'`, so PRs do not wait for it. Its steps use
`continue-on-error`, so a failure leaves the output empty. Gated jobs get `needs: reuse` and
`if: ${{ !cancelled() && needs.reuse.outputs.reuse != 'true' }}`; `backend` adds
`&& needs.backend-compile.result == 'success'`. `main-caches` runs only when the output is `true`.
The step gets values through `env:` only, never `${{ }}` inside `run:`; outputs are `true`/`false` and a numeric run id.
Step timeouts of `reuse`: checkout 1, setup-node 1, `npm ci` 2, decide 3 minutes; the job's 9 is above their sum, so a
stalled step fails alone and leaves the output empty. A job that hits its own bound is `cancelled` and turns CI red.

**D6. `ci-complete`.** The existing failure/cancelled step and the needs guard stay. A new step gets `toJSON(needs)` and
runs the verdict: with reuse, gated jobs must be `skipped` and kept jobs `success`; without it, every job must be `success`,
except `reuse` (`success` or `skipped`) and `main-caches` (`skipped`). An unknown job or a missing one is red, and so is
a reuse answer on any event other than a push to main, or one without a numeric PR number and run id. On reuse it
prints the PR number and the run link to the log, a notice and the step summary. Today a skipped job counts as success;
that has to end once jobs carry an `if:`. PR outcomes do not change: no job is skipped there today.

**D7. Probe on PRs.** `frontend` gets one step, on `pull_request` only, `continue-on-error`, 2-minute timeout, that runs
the decision for the PR's base commit and its first parent and prints the answer. It is the only way to prove the token can
read the records before a merge depends on it. On HTTP 403 with the token the client retries once without it, and every
answer prints which of the two was used (`access: token` or `access: anonymous`). The anonymous limit is 60 requests an
hour per runner address, so it is a fallback, not a plan. Delivery reads this output on this PR's own run: `access: token`
is required. Otherwise the change is not merged as finished and the owner is asked for `actions: read` and
`pull-requests: read`. The orchestrator of this ticket hands the check of the first eligible main run to the driver by name.

**D8. Files.** `scripts/ci-main-reuse.mjs` (CLI: `decide`, `probe`, `verdict`), modules in `scripts/ci-main-reuse/`
(rules, GitHub client, workflow parsing, verdict), and `scripts/ci-main-reuse.selftest.mjs` with case files, run in
`frontend` like the other selftests. The rules are a pure function over an injected client, so tests need no network.
`probe` takes any commit, so past merges can be replayed. js-yaml comes from root `npm ci`, as in `ci-complete`.
The selftest also reads the real ci.yml: every job is gated or kept, conditions are exactly those of D5, and mutations fail.

**D9. Off switch.** `gh variable set HELIO_CI_REUSE --body off` (no merge needed), or `'on'` to `'off'` in one ci.yml line.
Any value other than `on` is off. One main run can be forced full with "Re-run all jobs".

**D10. PR stacks (not supported, safe).** GitHub evaluates every PR of a stack as if it targeted the stack's base, so an upper
PR gets a ci.yml run although its base is another branch. D1's "B is an earlier tip of main" is then not given, and GitHub
does not document how a stack's merge records bases, commits or pushes. So a PR that belongs to a stack (`stack` in its
record), whose base is not `main` (R3) or was moved (R4) gives a full run.
What that means for a stack merged as n squash commits in one push: the push starts one run, for the last commit, and that
run is full. The commits before it get no run and no `ci-complete`, reuse or not; nothing reads one there, because a
release ships main's tip. If GitHub sends one push per commit, each gets its own full run.
What is already right for later: R5 to R7 compare with the push's `before`, not with the commit's parent, so a push of
several commits needs no change. Supporting stacks would replace only R3/R4 by a proof that the lower PR's head is
contained in the top PR's head; the last commit could then reuse the top PR's result.

## Releases

cut-release.sh and audit-releases.sh read no CI result; cd-backend.yml and cd-frontend.yml start on `v*` tags and build
themselves; the `main` ruleset requires `ci-complete` on PRs. The released commit is main's tip, which carries a
`ci-complete` check from its own push run, now also under reuse. No release file changes.

## Gate-Chain Implications Checklist

`.husky/**` is not touched, and no script that the hook runs is changed; answers are for the new scripts.
- **What does it execute?** Node built-ins and js-yaml; HTTPS GETs to api.github.com. No child process.
- **What environment does it inherit, and from where?** Only the named variables its workflow step sets.
- **Does it write anything outside its own sandbox?** Only `GITHUB_OUTPUT` and `GITHUB_STEP_SUMMARY`.
- **Does it behave differently from a linked worktree than from a main checkout?** No; paths are relative to the script.
- **What happens on its first run?** On its own PR the probe prints an answer; the merge touches `.github/`, so R7 makes
  the first main run a full one.

## Risks / Trade-offs

- Fewer runs on main show flakes later. About 1 merge in 5 still runs fully because of R7 (22 of the last 100).
- A full main run starts about 30 s later (decision job first).
- What only real merges show: a push-event decision, the skipped jobs' display, `main-caches`, the reduced cost.

## Planner Notes

- R4 and the 300-file limit are extra caution; replaying recent merges shows what they cost.
- ci.yml is a long configuration file and cannot be split without changing required jobs; logic goes to scripts.
