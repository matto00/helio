# Reusing a PR's CI result on main (HEL-2294)

A push to `main` skips the test jobs when GitHub's own records show that a green PR run already tested exactly the same
files. In every other case it runs the frontend and backend suites. Any doubt, error or missing record means they run. A
push to `main` never runs a browser test; `rc/` pull requests and the nightly run do ([which tests CI
runs](ci-suites.md)).

The `reuse` job in `.github/workflows/ci.yml` decides (`scripts/ci-main-reuse.mjs decide`). `ci-complete` checks the
outcome and, on reuse, links the PR run.

## The rules

All of them must hold. The log of the `reuse` job names the first one that does not.

| #   | Rule                                                                                                                                   |
| --- | -------------------------------------------------------------------------------------------------------------------------------------- |
| R1  | The off switch is not set.                                                                                                             |
| R2  | It is a push to `main`, not forced, and the first attempt of the run.                                                                  |
| R3  | Exactly one merged PR has this commit as its merge commit. It targets `main` and comes from this repository.                           |
| R4  | It is the only PR ever opened from its branch. Its base was never changed. It is not part of a stack.                                  |
| R5  | The commit `main` pointed at before the push is contained in the PR's head.                                                            |
| R6  | The pushed files are identical (same git tree) to the files of the PR's head commit.                                                   |
| R7  | The push changes nothing under `.github/` or `scripts/`, and not the root `package.json`.                                              |
| R8  | The newest PR run of `ci.yml` for that head is finished and green.                                                                     |
| R9  | That run has exactly the jobs that the PR's branch name and changed files ask for, all successful, and the others skipped (see below). |
| R10 | `openspec/changes/` holds nothing but `archive`.                                                                                       |
| R11 | When that run left out the frontend or the backend suite, the CI run of `main`'s previous commit is finished and green.                |

For R9 the selection is worked out again on `main`, from the PR's branch name and the merged files (both names of a
renamed file). Browser test jobs may have run or not: `main` never runs them, so its result does not rest on them.
`reuse` and `main-caches` may be skipped or absent. A list of 300 changed files or more may be cut off, so R7 refuses it.

## Why a partial run is safe to reuse

A PR run that left a suite out did not test it. It is still enough, because:

- the files that the left-out suite reads did not change (the map in `scripts/ci-select/paths.mjs`, kept true by a
  selftest);
- the merged files are identical to the ones the PR run saw (R6);
- the suite was green on the previous commit of `main` (R11), and that result rests on the one before it in the same way.

This is a chain. **A red, cancelled, missing or still running CI run of `main`'s previous commit breaks it.** Then the
frontend and backend suites really run on `main`, which starts a new chain. So two quick merges can cost one full run.

`hygiene` always runs on `main`, so a `docs/` merge gets those checks too. A fault that only a browser test sees is
found by the nightly run, or by the `rc/` pull request before a release.

R5 and R6 together prove what the PR run tested. GitHub tests a PR merged into the tip of `main`. If the old tip is
already contained in the PR head, that merge has the same files as the head.

R10 exists because `check:openspec` also reads git refs. It can pass on a PR and fail on `main` for the same files.

Two merges close together, or a PR that did not contain the latest `main`, give a full run (R5). This is expected.

A very quick merge can also run in full: the PR run may still be `in_progress` for a few seconds after `ci-complete`
turned green (R8).

## What still runs under reuse

- `select`: on a push it always answers "hygiene, frontend and backend".
- `reuse`: the decision.
- `security`: its answer changes with time, not only with the code.
- `hygiene`: the repository-wide checks.
- `backend-compile`: saves the sbt and compile caches, and runs the sbt hang-diagnostics selftest (HEL-2298). It is here
  because a reused `main` run skips `backend`: after a PR that left the selftest's files alone, nobody would run it. The
  job may read the event: on a pull request `scripts/ci-sbt-selftest-needed.mjs` skips the selftest when no covered file
  changed, and on every push it runs. `check-ci-backend-selftest-leg.mjs` fails if the step moves to a job reuse skips.
- `main-caches`: saves the `node_modules` and apt archive caches that browser test jobs restore. It runs on every push to
  `main`, reused or not.
- `ci-complete`: the verdict and the link.

Skipped under reuse: `frontend`, `frontend-jest`, `backend`, `docker-image`. No push to `main` runs `docs-checks` or a
browser test job.

**Timing data.** A reused `main` run has no JUnit or jest reports, because no tests ran. Use the PR run that
`ci-complete` links: it holds the same artifacts, under the same names, for the same 14 days (if it ran that suite).
`main` never has browser reports; see `e2e/README.md` for where shard weights come from.

**Leg-count changes.** A reused `main` run has no backend legs, so it is no evidence for a change to the number of
legs.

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
- A new job must be given a selection output in `JOB_FLAG` (`scripts/ci-select/plan.mjs`), and in `REUSABLE_JOBS` there
  when a push to `main` may skip it under reuse. The selftest holds every job's condition to that table.
- The records read are runs, jobs, pull requests, issue events, commits, trees and comparisons. Never add artifacts,
  caches, logs, statuses or PR text: a PR can write those.
- A merged PR that edits `ci.yml` or these scripts can weaken this, as it can weaken CI today. Review is the guard.

## PR stacks

Stacks are not supported, and they are safe: every `main` run of a stack merge runs both suites.

GitHub runs CI for an upper PR of a stack as if it targeted the stack's base, so the proof above does not hold for it. A
PR that is part of a stack, whose base is not `main`, or whose base was moved gives a full run.

A stack merged as several commits in one push starts one run, for the last commit. The earlier commits get no run and no
`ci-complete`. Nothing reads one there, because a release ships the tip of `main`.

## Releases

No release script or deploy workflow reads a CI result of `main`. `cut-release.sh` reads the run of the `rc/` pull
request whose merge it releases, as [releases](releases/README.md) describes.

## Looking at a decision

`node scripts/ci-main-reuse.mjs probe <full sha>` prints what each rule says about an already merged commit. It needs
`CI_REPOSITORY=matto00/helio`, and `GH_TOKEN` for more than a few calls an hour. It uses the checked-out `ci.yml`.

On PRs that run the frontend suite, the `frontend` job runs this probe once and prints `access: token` or
`access: anonymous`. `anonymous` means the
job token could not read a record. The anonymous limit is 60 requests an hour per runner address.

`npm run selftest:ci-main-reuse` tests the rules without the network. Add `-- --mutate` to see that each rule's cases
fail without the rule.
