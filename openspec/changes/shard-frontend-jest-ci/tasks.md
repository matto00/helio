## 1. Red first

- [x] 1.1 Write `scripts/run-jest-suites.test.js` (root jest) pinning both argv forms, extra-arg rejection when sharded, malformed values, signal exit mapping
- [x] 1.2 Write `scripts/check-jest-shards.selftest.mjs` with every mutation in design.md Decision 3 plus a clean case
- [x] 1.3 Run both against stubs, save the red output as .txt in the change dir, commit it

## 2. Tooling

- [x] 2.1 Add `scripts/run-jest-suites.cjs` (pure exports + CLI) and point root `test` at it
- [x] 2.2 Add `scripts/check-jest-shards.mjs` (ci.yml matrix + template check, wrapper-built `--listTests --json`, `assertExactOnce`)
- [x] 2.3 Add `check:jest-shards` and `check:jest-shards:selftest` npm scripts

## 3. Workflow and docs

- [x] 3.1 Add the `frontend-jest` matrix job (3 legs, timeout 10, sampler/timing per leg, per-leg artifact name)
- [x] 3.2 Remove `npm test` and its sampler/timing steps from `frontend`; add the two new checks there
- [x] 3.3 Add `frontend-jest` to `ci-complete.needs`; update the `frontend` timeout comment
- [x] 3.4 Update CONTRIBUTING.md jest-timing reading procedure for the per-leg artifacts
- [x] 3.5 One-line edit of CLAUDE.md:22 and the example comment in `scripts/check-precommit-ci-parity.mjs:23`

## 4. Tests and evidence

- [x] 4.1 Green: unit tests, selftest (with mutation evidence), `check:jest-shards` on the real repo
- [x] 4.2 `check:precommit-ci-parity`(+selftest), `check:ci-complete-needs`(+selftest), lint, format, typecheck pass
- [x] 4.3 Local `npm test` unchanged: same commands with the variable unset; malformed value fails naming it
- [x] 4.4 Isolation transcript for `scripts/run-jest-suites.cjs` via test-gate-in-isolation.sh
- [x] 4.5 `measurements.md`: pre-change table now; post-change PR CI times per job/leg and `check:jest-shards` step time at Delivery (table prepared, filled at Delivery)
