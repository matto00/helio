## Standing Constraints

## 1. Selection scripts

- [x] 1.1 Commit the red run first: selftest cases for D2, D3, D5, D6, D13 against stubs, raw output saved as `.txt` in the change
- [x] 1.2 `scripts/ci-select/branch.mjs` (D2) and `paths.mjs` (D3); verify every example name and path of the specs in the selftest
- [x] 1.3 Drift selftests of D3: top-level entries; string literals in jest and Scala tests, files, directories and documentation; mutations: `domain/steps/**` and `helio-mcp/src/**` dropped from the map
- [x] 1.4 `e2e/areas.tsv` (D6), `areas.mjs` and `check:e2e-areas`; verify every spec file has one area and print weighted seconds per area
- [x] 1.5 Import graph and part planning in `areas.mjs` (D6); verify groups, label, helper, suite helper, config-loaded, fixture, guard, unused-file, missing-row, empty and unknown-label cases
- [x] 1.6 `plan.mjs` and `scripts/ci-select.mjs` (`select`, and `plan --branch --files` for local use); verify one case per row of the D4 table, and a rename out of `backend/` on a `docs/` and a `frontend/` branch

## 2. CI workflow

- [x] 2.1 Read every step of `frontend` and split it into `hygiene`, `docs-checks` and `frontend` (D4); record the reason per step in the change; `docs-checks` copies steps, and a selftest fails if one of them is not in `hygiene` too
- [x] 2.2 Add `select`, job conditions, `e2e-part` and `e2e-sweep` with anchors; `main-caches` on every push; verify with the structure selftests
- [x] 2.3 `verdict.mjs` (D5); verify a matrix test: every row of D4 green, and each job of each row turned skipped, failed, cancelled and run red
- [x] 2.4 `decide.mjs`, `workflow.mjs`, `facts.mjs`: R9 and R11 (D7); verify new rule cases (previous tip red, cancelled, missing, running; rename; 300 files) and the mutation mode
- [x] 2.5 `e2e-shard.mjs` runs a chosen part (D6); verify exact-once, undiscovered and empty cases
- [x] 2.6 Update the other scripts and selftests that read `ci.yml` (cache saves, compile cache, parity, checkout stall, sbt leg); verify each passes

## 3. Nightly and release

- [x] 3.1 `e2e-slow.yml`: `e2e` and `e2e-prod-build` (D11); `gather.mjs`, `flaky.mjs` job names; verify the night row of D4, a red `e2e` leg making the night red, and that `rc` covers every nightly test job (D10)
- [x] 3.2 `require-rc.mjs` in place of `require-nightly.mjs` (D10); verify a selftest with one case per refusal, the override and a green case
- [x] 3.3 `cut-release.sh` uses it and the release notes file (D9); verify with stub `gh` and a temp git repository, no real tag or push

## 4. Rules and docs

- [x] 4.1 `CONTRIBUTING.md`: full rule (names, choosing, `full-test`, parts, area rows), old format line gone; `CLAUDE.md`: short table, old line gone
  - `CLAUDE.md` was edited after the owner agreed (commit 215f42784)
- [x] 4.2 `.claude/commands/release.md` from a ticket; `docs/releases/README.md` with the ticket template and checklist
- [x] 4.3 `docs/ci-suites.md` (table of D4, how to read a run, labels, no `full-test` ticket in a stack), `docs/ci-main-reuse.md` (R9, R11, why safe), nightly, e2e README, MISTAKES
- [x] 4.4 PR template line for the reason (D13); verify the template itself counts as "no reason" in a selftest
- [x] 4.5 `scripts/ci-pr-cost.mjs` (D15); verify it gives the recorded before-numbers for the same runs

## 5. Tests

- [x] 5.1 Every selftest is wired in `package.json` and `ci.yml`, passes, and its mutations are red
- [x] 5.2 Lint, typecheck, format, OpenSpec checks and root jest pass; evidence saved by the runner
- [x] 5.3 Dry plans for ten merged PRs and the open ones (names and files from GitHub) recorded in the change
