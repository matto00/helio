## 1. Red first

- [x] 1.1 Write `scripts/ci-e2e-compile-cache.selftest.sh` (decide, check, wiring; D7) and commit its red output as `evidence/red-selftest.txt`

## 2. Build

- [x] 2.1 `scripts/ci-e2e-compile-cache.sh decide|check` (D2, D4; `check` takes the restore step's matched key and outcome), refusing to delete outside CI unless both roots are given
- [x] 2.2 `e2e-setup`: decide, restore, check, all before "Start backend", all skipped under `caches-only` (D1, D4, D5)
- [x] 2.3 `fetch-depth: 2` in the checkouts of `e2e`, `e2e-prod-build` and `e2e-slow`
- [x] 2.4 `scripts/e2e-backend.sh wait` prints how many main source files were compiled (D6); extend `selftest:e2e-backend-lane`
- [x] 2.5 Run the self-test in ci.yml's `frontend` job; add the `package.json` script

## 3. Proof

- [x] 3.1 Deliberate faults, each red (including the matched-key check removed), saved as `evidence/mutations.txt`
- [x] 3.2 Never old code on the real backend, cases (a) to (d) of design.md, saved as `evidence/never-old-code.md` with raw sbt output
- [x] 3.3 `selftest:ci-main-reuse`, `check:ci-complete-needs`, `check:ci-sbt-guard`, `check:precommit-ci-parity`, `selftest:cache-janitor`, `check:ci-backend-selftest-leg`, and their self-tests pass

## 4. Docs

- [x] 4.1 MISTAKES.md's CI compile entry and e2e/README.md (or the CI section of CONTRIBUTING.md): what a group restores, the limit, how to read the log line
- [x] 4.2 `evidence/measurements.md`: the figures before, the method, the sensitivity, and design.md's pass condition for the pull request's own CI run (its result goes in the pull request's description)

## Standing Constraints

- [C1] No CI run is started or rerun, nothing is pushed and no pull request is opened until the driver gives the slot.
- [C2] No workflow permission, group count, test or product code changes; no step added here saves a cache.
- [C3] Real-backend proofs use a private sbt store and one sbt at a time (`nice -n 19 sbt -J-Xmx6g`), never the desktop's shared `~/.cache/sbt`.
