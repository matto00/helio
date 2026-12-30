## Standing Constraints

- [C1] Never read, search or print a secrets file (`.env`, `.env.<name>`, `scripts/concertino/.concertino.env`, `.claude/settings.local.json`) and never dump an environment.
- [C2] Local only: no push, no pull request, no CI run started or rerun until the driver gives the CI slot.
- [C3] At most 2 workers under `nice -n 19`; every test server binds port 0 on loopback; stop only processes you started, by exact PID.
- [C4] No `permissions:` line, secret, other workflow file, new action, checkout input or product code changes.
- [C5] The live self-test case is judged on what git reports, never on elapsed time.

## 1. Red first

- [x] 1.1 Write the guard and its self-test (design D6, D7) and the npm script `check:ci-checkout-stall` (guard, then self-test)
- [x] 1.2 Run both against the unchanged workflow files, save the raw output as `evidence/red-guard.txt`, and commit it before the workflow edit

## 2. The setting

- [x] 2.1 Add the workflow-level `env` with a short comment to `ci.yml` and `e2e-slow.yml` (design D1)
- [x] 2.2 Add `npm run check:ci-checkout-stall` to the `frontend` job next to the other CI-only self-tests

## 3. Proof

- [x] 3.1 Save the green output as `evidence/green-guard.txt`
- [x] 3.2 Remove or misspell the setting in each file once, by hand, run guard and self-test as two separate commands, show both red, save as `evidence/mutations.txt`, restore
- [x] 3.3 Run the self-test 10 times under CPU load at `nice -n 19` with at most 2 busy workers, all green, save as `evidence/busy-machine.txt`
- [x] 3.4 Run the self-tests that read these workflow files: `selftest:ci-main-reuse`, `selftest:nightly`, `check:ci-complete-needs`, `check:precommit-ci-parity` and their self-tests, `check:workflow-tag-namespaces`; lint, format check, `check:openspec`
