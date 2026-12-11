## Standing Constraints

- [C1] Never run npm ci/npm install at the worktree root; the worktree must keep no root node_modules (it is the reproduction environment). frontend/ npm ci is allowed.
- [C2] Red evidence (npm test, pre-commit hook, nested test) is recorded and committed as .txt before implementation code.
- [C3] Do not trust test-gate-in-isolation.sh for .cjs/.js script tests (CON-289); run them directly and save the transcript.

## 1. Red evidence (before any implementation)

- [x] 1.1 In the worktree (no root node_modules, `cd frontend && nice -n 19 npm ci` only), run `npm test` and the pre-commit hook; save each transcript as `red-npm-test.txt` / `red-precommit.txt` in the change dir showing the ENOENT; verify `ls node_modules` at the worktree root fails
- [x] 1.2 Write `scripts/run-jest-suites.nested.test.js` (design Decision 3) and run it with root jest against the unchanged wrapper; save `red-nested-test.txt` showing case 1 fails on ENOENT; commit 1.1-1.2 (red)

### Backend

- [x] 2.1 No backend change (verify: diff touches no `backend/` path)

### Frontend

- [x] 3.1 No frontend change (verify: diff touches no `frontend/` path)

### Tests

- [x] 4.1 Change `scripts/run-jest-suites.cjs` per design Decisions 1-2; verify the nested test goes green
- [x] 4.2 Update `scripts/run-jest-suites.test.js` per Decision 4; verify it passes with root jest
- [x] 4.3 Mutation: restore the `.bin/jest` path, show the nested test red, revert; save `mutation.txt`
- [x] 4.4 Run `npm test` and `.husky/pre-commit` in the worktree (still no root node_modules); save `green-npm-test.txt`, `green-precommit.txt`
- [x] 4.5 Run `npm run check:jest-shards`, `check:jest-shards:selftest`, `check:precommit-ci-parity` (+selftest), `check:ci-complete-needs` (+selftest); save output; all exit 0
- [x] 4.6 Run the wrapper directly with `HELIO_JEST_SHARD=1/3` and with `HELIO_JEST_SHARD=4/3` and show output (CON-289: do not rely on test-gate-in-isolation.sh); save `shard-direct.txt`
