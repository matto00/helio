# Tasks

## Standing Constraints

- [C1] The value of `LINEAR_CI_API_KEY` is never read, printed or tested, `LINEAR_API_KEY` is never used instead, and nothing is created in the real Linear.
- [C2] Workflow permissions stay exactly `contents: read`. If something needs more, stop and tell the orchestrator.
- [C3] The tests a pull request runs stay the same files and titles as on main; no test is removed.
- [C4] No product code changes and no CI run is started before the driver gives the slot; `cut-release.sh` runs only with `DRY_RUN=1`.

## 1. Red first

- [x] 1.1 Selftest cases for `results`, `decide`, `flaky`, `linear`/`tickets`, `require-nightly` and the workflow's structure, with the red run saved and committed before the code
- [x] 1.2 Record main's `--list` output (files and titles) for the comparison in 3.3

## 2. Scripts

- [x] 2.1 `scripts/nightly/results.mjs` and `decide.mjs`
- [x] 2.2 `e2e/support/failedTestsReporter.ts` and its line in `playwright.config.ts`, with a planted failing spec outside `e2e/`
- [x] 2.3 `scripts/nightly/flaky.mjs` and `gather.mjs`
- [x] 2.4 `scripts/nightly/linear.mjs` and `tickets.mjs`
- [x] 2.5 `scripts/release/require-nightly.mjs` and the call in `cut-release.sh`
- [x] 2.6 All selftests green; each rule shown red by a mutation; `selftest:nightly` in `package.json` and `ci.yml`

## 3. Wide copies

- [x] 3.1 `e2e/support/nightly.ts`; reduced loops use `cells`, tests carry `@nightly`
- [x] 3.2 `nightly-cells.md`: every ledger row, "nightly" or "not, because"
- [x] 3.3 Without the variable: same files and titles as main. With it: the listed cells
- [x] 3.4 The whole nightly set run locally in legs of under 10 minutes; seconds per file in the saved JSON reports (`.concertino/runs/HEL-2306/evidence/nightly-local/`); leg count 3

## 4. Workflow

- [x] 4.1 `e2e-slow.yml`: decide, sweep, nightly-result, gather, tickets, two schedules
- [x] 4.2 Comments that say "weekly" corrected (`ci.yml`, `e2e/`, specs; `e2e/README.md` goes with 6.1, the canonical spec with the delta)

## 5. Proof

- [x] 5.1 Planted failure end to end against the fake Linear: ticket, comment, nothing
- [x] 5.2 Counting replayed over runs since 14 December, compared with the known list
- [x] 5.3 `DRY_RUN=1` run on real main and on this branch's commit; override prints what was skipped. Real main cannot refuse before the merge: its workflow has no `nightly-result` job, so D8 lets it pass
- [x] 5.4 Cost from the PR's own run written into `docs/nightly-browser-checks.md` (needs the CI slot; the local estimate first, marked as an estimate)

## 6. Documentation

- [x] 6.1 The files listed in design.md, "Documentation" (`infra/README.md` does not describe the release script's checks, so it is unchanged)
