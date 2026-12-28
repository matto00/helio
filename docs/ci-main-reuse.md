# Reusing a PR's CI result on main (HEL-2294)

A push to `main` skips the test jobs when GitHub's own records show that a green PR run already tested exactly the same
files. In every other case it runs everything. Any doubt, error or missing record means a full run.

The `reuse` job in `.github/workflows/ci.yml` decides (`scripts/ci-main-reuse.mjs decide`). `ci-complete` checks the
outcome and, on reuse, links the PR run.

## The rules

All of them must hold. The log of the `reuse` job names the first one that does not.

| #   | Rule                                                                                                                                     |
| --- | ---------------------------------------------------------------------------------------------------------------------------------------- |
| R1  | The off switch is not set.                                                                                                               |
| R2  | It is a push to `main`, not forced, and the first attempt of the run.                                                                    |
| R3  | Exactly one merged PR has this commit as its merge commit. It targets `main` and comes from this repository.                             |
| R4  | It is the only PR ever opened from its branch. Its base was never changed. It is not part of a stack.                                    |
| R5  | The commit `main` pointed at before the push is contained in the PR's head.                                                              |
| R6  | The pushed files are identical (same git tree) to the files of the PR's head commit.                                                     |
| R7  | The push changes nothing under `.github/` or `scripts/`, and not the root `package.json`.                                                |
| R8  | The newest PR run of `ci.yml` for that head is finished and green.                                                                       |
| R9  | That run has exactly the jobs and matrix legs that `ci.yml` defines, all successful. `reuse` and `main-caches` may be skipped or absent. |
| R10 | `openspec/changes/` holds nothing but `archive`.                                                                                         |

R5 and R6 together prove what the PR run tested. GitHub tests a PR merged into the tip of `main`. If the old tip is
already contained in the PR head, that merge has the same files as the head.

R10 exists because `check:openspec` also reads git refs. It can pass on a PR and fail on `main` for the same files.

Two merges close together, or a PR that did not contain the latest `main`, give a full run (R5). This is expected.

A very quick merge can also run in full: the PR run may still be `in_progress` for a few seconds after `ci-complete`
turned green (R8).

## What still runs under reuse

- `reuse`: the decision.
- `security`: its answer changes with time, not only with the code.
- `backend-compile`: saves the sbt and compile caches, and runs the sbt hang-diagnostics selftest (HEL-2298). It is here
  because a reused `main` run skips `backend`: after a PR that left the selftest's files alone, nobody would run it. The
  job may read the event: on a pull request `scripts/ci-sbt-selftest-needed.mjs` skips the selftest when no covered file
  changed, and on every push it runs. `check-ci-backend-selftest-leg.mjs` fails if the step moves to a job reuse skips.
- `main-caches`: saves the two caches that `e2e` leg 1 otherwise saves (`node_modules` and apt archives).
- `ci-complete`: the verdict and the link.

Skipped: `frontend`, `frontend-jest`, `backend`, `e2e`, `e2e-prod-build`, `docker-image`.

**Timing data.** A reused `main` run has no JUnit, jest or Playwright reports, because no tests ran. Use the PR run that
`ci-complete` links: it holds the same artifacts, under the same names, for the same 14 days. The regeneration commands
(for example in `e2e/README.md`) accept any green `ci.yml` run id.

**Leg-count changes.** Runs that count as evidence for a change to the number of legs must be full `main` runs or PR runs.
A reused `main` run has no legs.

## Turning it off

- Without a merge: `gh variable set HELIO_CI_REUSE --body off`. Any value other than `on` is off. Delete the variable to
  turn it on again.
- In the workflow: change `'on'` to `'off'` in the `reuse` job's `HELIO_CI_REUSE` line.

## Forcing one full run

Use "Re-run all jobs" on the `main` run. A second attempt never reuses.

## Keeping it safe

- `main` must keep its ruleset rule that forbids non-fast-forward pushes, with no bypass. R5 and R6 rely on it: they
  assume every earlier tip of `main` is still part of its history.
- A step in a gated job must depend on the files only. It must not read the event, the branch or the ref
  (`github.event_name`, `github.ref`, `github.base_ref`, `GITHUB_REF` and the like), and it must not read `origin/main`
  or git history. Such a step would be skipped on `main` without anyone noticing. The selftest catches the named
  variables in `ci.yml` and in the `e2e-setup` action. It cannot see what a script reads by itself. If a check needs
  `main`, put it in a job that always runs, or add a rule like R10.
- A new job must be added to `GATED_JOBS` or `KEPT_JOBS` in `scripts/ci-main-reuse/verdict.mjs`.
- A gated job needs `needs: reuse` and the same condition as the others.
- The records read are runs, jobs, pull requests, issue events, commits, trees and comparisons. Never add artifacts,
  caches, logs, statuses or PR text: a PR can write those.
- A merged PR that edits `ci.yml` or these scripts can weaken this, as it can weaken CI today. Review is the guard.

## PR stacks

Stacks are not supported, and they are safe: every `main` run of a stack merge is a full run.

GitHub runs CI for an upper PR of a stack as if it targeted the stack's base, so the proof above does not hold for it. A
PR that is part of a stack, whose base is not `main`, or whose base was moved gives a full run.

A stack merged as several commits in one push starts one run, for the last commit. The earlier commits get no run and no
`ci-complete`. Nothing reads one there, because a release ships the tip of `main`.

## Releases

No release script or deploy workflow reads a CI result of `main`. The released commit is the tip of `main`, which still
gets a `ci-complete` check from its own push run.

## Looking at a decision

`node scripts/ci-main-reuse.mjs probe <full sha>` prints what each rule says about an already merged commit. It needs
`CI_REPOSITORY=matto00/helio`, and `GH_TOKEN` for more than a few calls an hour. It uses the checked-out `ci.yml`.

On PRs, the `frontend` job runs this probe once and prints `access: token` or `access: anonymous`. `anonymous` means the
job token could not read a record. The anonymous limit is 60 requests an hour per runner address.

`npm run selftest:ci-main-reuse` tests the rules without the network. Add `-- --mutate` to see that each rule's cases
fail without the rule.
