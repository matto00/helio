# Nightly browser checks

`.github/workflows/e2e-slow.yml` (HEL-2306) runs, every night on `main`, the browser tests that pull requests do not:
the second-theme and extra-size copies and the slow phone sweeps. A red night opens a Linear ticket, and
`scripts/release/cut-release.sh` refuses a commit without a green one.

## What runs

Every test tagged `@nightly`, with `HELIO_E2E_SLOW=1`:

```bash
HELIO_E2E_SLOW=1 npx playwright test --grep @nightly
```

The variable makes `cells(usual, wide)` (`e2e/support/nightly.ts`) hand a loop its `wide` cells instead of its `usual`
ones, so the nightly run holds only what CI on `main` has not already run. To add a copy, use `cells` or `cellsWhere`
in the loop and tag the test or `describe` with `@nightly`. A test that would skip itself must not be tagged: a skipped
test fails the run.

To start it by hand on the newest commit of `main`: `gh workflow run e2e-slow.yml --ref main`.

## When it runs and when it skips

Two schedules, 03:37 and 07:37 UTC. GitHub starts them hours late and sometimes drops one, so the second is a spare.
A scheduled run tests nothing when another nightly run of the same commit has a result or is still going. A manual start
and a pull request that edits the workflow always test. When the earlier runs cannot be read, it tests.

Runs on `main` queue behind each other and GitHub keeps only one waiting, so a manual start that is waiting can be
dropped by a later start. The release check then refuses until a run is started again.

The result of a commit is the conclusion of the job `nightly-result`: red unless every `sweep` leg passed, skipped on a
skipped night. A skipped night counts for nothing.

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
request. The job then fails with one line. The browser result is a separate job, so a green night stays green for a
release. The next start, or "Re-run failed jobs", tries again; on a skipped night the earlier red run is filed.

Two limits. A red night whose ticket failed is lost if `main` moves and the next night is green, unless someone re-runs
the failed job. A red night that a separate manual start turns green is not counted as fail-then-pass.

## The release check

`cut-release.sh` asks `scripts/release/require-nightly.mjs` for the newest nightly result of the exact commit, also
under `DRY_RUN=1`. Anything but green refuses, including "could not read". A commit whose own workflow has no
`nightly-result` job is older than the check and passes. For an urgent fix:

```bash
SKIP_NIGHTLY_CHECK="<reason>" scripts/release/cut-release.sh 0.10
```

It prints what was missing and the reason.

## Cost

**Local estimate, not yet measured on GitHub** (2026-12-28, 2 workers, this repository's desktop): 251 tests, about
38 minutes of test time. Three legs, allowing GitHub to be 1.5 times slower and 2.5 minutes of setup per leg:

| Leg | Tests | Local test time | Estimated job time |
| --- | ----: | --------------: | -----------------: |
| 1   |    86 |         9.4 min |             17 min |
| 2   |    84 |         6.1 min |             12 min |
| 3   |    81 |         4.7 min |             10 min |

About 40 runner minutes of legs a night, plus a few for the small jobs. `main` moves often, so a release usually needs
one more run started by hand, at the same cost. Leg 1 is the heaviest because Playwright splits
by file order, so all three MAXIMAL phone sweeps (about 7.5 minutes together) land in it. It is under the 30 minute
limit; four legs would only take it to about 15 minutes. Replace these figures with the measured ones from the first run.

## Planting a failure after the merge

To show a real red night and its ticket without breaking `main`'s other checks:

1. Open a small PR that adds one line to a test that runs a dark copy at night, for example in the first geometry test of
   `e2e/hel1749-home-opening-skeleton-lines.spec.ts`, after `openPlaceholder`:

   ```ts
   expect(GEOMETRY_THEME, "planted failure, revert me").toBe("light");
   ```

   It passes on pull requests and `main` (light) and fails only in the nightly run (dark). Merge it.

2. `gh workflow run e2e-slow.yml --ref main`. Expect a red `nightly-result` and one ticket. A second start adds one
   comment; further starts on the same UTC date add none.
3. Revert the PR, start the run again, check it is green, and close the ticket by hand.

While the line is on `main`, `cut-release.sh` refuses that commit.
