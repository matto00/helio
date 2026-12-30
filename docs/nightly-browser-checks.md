# Nightly browser checks

`.github/workflows/e2e-slow.yml` (HEL-2306, HEL-2334) runs, every night on `main`, the browser tests that a push to
`main` and most pull requests do not: the whole normal suite, the production-build tests, the second-theme and
extra-size copies and the slow phone sweeps. A red night opens a Linear ticket. It does not gate a release; an `rc/` pull
request does ([releases](releases/README.md)).

## What runs

| Job              | What it runs                                                                              |
| ---------------- | ----------------------------------------------------------------------------------------- |
| `e2e` (17 legs)  | the normal browser suite, as `ci.yml`'s `e2e`                                             |
| `e2e-prod-build` | the `@prod-build` tests and the database guard self-tests, as `ci.yml`'s `e2e-prod-build` |
| `sweep` (3 legs) | every test tagged `@nightly`, with `HELIO_E2E_SLOW=1`, as `ci.yml`'s `e2e-sweep`          |

A selftest keeps the steps of these jobs equal to `ci.yml`'s. To run the `sweep` tests locally:

```bash
HELIO_E2E_SLOW=1 npx playwright test --grep @nightly
```

The variable makes `cells(usual, wide)` (`e2e/support/nightly.ts`) hand a loop its `wide` cells instead of its `usual`
ones, so `sweep` holds only what the normal suite does not run. To add a copy, use `cells` or `cellsWhere`
in the loop and tag the test or `describe` with `@nightly`. A test that would skip itself must not be tagged: a skipped
test fails the run.

To start it by hand on the newest commit of `main`: `gh workflow run e2e-slow.yml --ref main`.

## When it runs and when it skips

Two schedules, 03:37 and 07:37 UTC. GitHub starts them hours late and sometimes drops one, so the second is a spare.
A scheduled run tests nothing when another nightly run of the same commit has a result or is still going. A manual start
and a pull request that edits the workflow always test. When the earlier runs cannot be read, it tests.

Runs on `main` queue behind each other and GitHub keeps only one waiting, so a manual start that is waiting can be
dropped by a later start.

The result of a commit is the conclusion of the job `nightly-result`: red unless every leg of `e2e`, `e2e-prod-build`
and `sweep` passed, skipped on a skipped night. A skipped night counts for nothing.

## Tickets

Made in team HEL, project "Helio — Platform Readiness", labels `Bug` and `Follow-up`, priority Medium, no parent.

- **Red night**: it names the failed tests, the run and the commits since the last green night. A red run counts as
  already filed only by its own run link. With no open ticket, one is created, also on the same date. An open ticket
  gets at most one comment per UTC date. A person closes it.
- **Failed then passed**: a browser test that failed and then passed on a rerun of the same commit in two CI runs within
  14 days gets a repair ticket, at most 3 a night. An open ticket that names the test stops it. After a ticket is closed,
  only later runs count. Runs from before this workflow merged carry no test names, so counting starts at the merge.
  If one job's annotation cannot be read, `gather` fails every night with that run's name until the run is 14 days old;
  deleting the run (`gh run delete <id>`) ends it.

## The key

The `tickets` job is the only one with `LINEAR_CI_API_KEY` (a GitHub secret). It runs on `main` from the schedule or a
manual start, checks out `scripts/nightly` only and runs no test code. The key needs Read, Create issues and Create
comments on the team. See `docs/secrets-inventory.md`.

## When Linear fails

Each request is tried 3 times on a network error, a rate limit or a 5xx, and once when Linear refuses the key or the
request. The job then fails with one line. The browser result is a separate job, so a green night stays green. The next
start, or "Re-run failed jobs", tries again; on a skipped night the earlier red run is filed.

Two limits. A red night whose ticket failed is lost if `main` moves and the next night is green, unless someone re-runs
the failed job. A red night that a separate manual start turns green is not counted as fail-then-pass.

## Cost

With the whole suite added (HEL-2334) a night costs about what a `full-test` pull request's browser jobs cost: expect
roughly 4 to 5 hours of runner time. Not yet measured. The account runs at most 20 jobs at once, so some legs wait.

The part below is the `sweep` jobs alone, measured before that change on 2026-12-29 on GitHub's `ubuntu-24.04` runners,
run 52526080763 (the pull request that added the checks, merged with `main`, all green; 251 tests in three legs):

| Job                      |                         Job time | Browser test time |
| ------------------------ | -------------------------------: | ----------------: |
| `decide`                 |                          0.3 min |                   |
| `sweep (1)`              |                         16.6 min |             863 s |
| `sweep (2)`              |                         11.3 min |             535 s |
| `sweep (3)`              | 9.5 min, after 10 min of waiting |             429 s |
| `nightly-result`         |                    under 0.1 min |                   |
| `gather`                 |                          4.4 min |                   |
| **Total runner minutes** |                     **about 42** |                   |

`tickets` did not run (it never does on a pull request). `gather` finishes after the result: its counting step took
245 s (223 job lists, 85 annotation reads) of its 600 s budget.

Sweep leg 1 is the heaviest because Playwright splits by file order, so all three MAXIMAL phone sweeps land in it. It is
under the 30 minute limit.

## Planting a failure after the merge

To show a real red night and its ticket without breaking `main`'s other checks:

1. Open a small PR that adds one line to a test that runs a dark copy at night, for example in the first geometry test of
   `e2e/hel1749-home-opening-skeleton-lines.spec.ts`, after `openPlaceholder`:

   ```ts
   expect(GEOMETRY_THEME, "planted failure, revert me").toBe("light");
   ```

   It passes on pull requests (light) and fails only in the nightly run (dark). Merge it.

2. `gh workflow run e2e-slow.yml --ref main`. Expect a red `nightly-result` and one ticket. A second start adds one
   comment; further starts on the same UTC date add none.
3. Revert the PR, start the run again, check it is green, and close the ticket by hand.

While the line is on `main`, the `e2e-sweep` job of an `rc/` pull request fails too.
