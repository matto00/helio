## Evaluation Report — Cycle 1 (evaluation-1.md)

Reviewed HEAD `6209f7f3d0fede613a9a9e360d9919dc25d93b1d` against the live-resolved base
`a599a03f36cdb33d48123d53dce8887e3db6c7c9` (commits 6c1070234 red, 0b0e97f5a fix, 6209f7f3d green evidence).
I re-ran every check below myself. None of the executor's evidence files was accepted at face value.
`ls node_modules` at the worktree root still fails ("No such file or directory") before and after every run.

### Phase 1: Spec Review — PASS
Issues: none.

- AC1 (`npm test` and the pre-commit hook work in a nested worktree with no root `node_modules`): I ran
  `npm test` in the worktree and it exited 0: root 130/130 suites (1339 tests), frontend 1171/1171 (11949 tests).
  I ran `sh .husky/pre-commit` with `TMPDIR` set to the lane scratchpad and it exited 0 after 1137 lines, with the
  same suite counts. Every earlier hook step passed, including `lint` and `format:check` over the whole repo. Nothing
  was installed at the root.
- AC2 (resolve jest the way npm does, with paths from `__dirname` and never cwd): the code calls
  `require.resolve("jest/bin/jest", { paths: [ROOT] })` with `ROOT = path.resolve(__dirname, "..")`, at
  `scripts/run-jest-suites.cjs:19-21`, and runs the result through `process.execPath`. A cwd mutation
  (`paths: [process.cwd()]`) turns nested cases 1 and 2 red (see Phase 2), so the cwd-independence claim is
  tested, not just asserted.
- AC3 (a red-first test that reproduces the ENOENT): `scripts/run-jest-suites.nested.test.js` was committed in the
  red commit 6c1070234 before the fix. My own mutation, which restores `node_modules/.bin/jest`, makes cases 1 and 2
  fail with
  `failed to run <tmp>/with/wt/node_modules/.bin/jest: spawnSync ... ENOENT`. That is the ticket's exact symptom.
- AC4 (HELIO_JEST_SHARD behaviour and the exact-once proof are unchanged): `check:jest-shards` printed "root: 130
  suites, per shard 44 / 43 / 43; frontend: 1171 suites, per shard 391 / 390 / 390; every jest suite runs in exactly
  one shard". Its selftest, `check:precommit-ci-parity` (14/14 selftest), `check:ci-complete-needs` and its selftest
  all exit 0. Running `HELIO_JEST_SHARD=4/3 node scripts/run-jest-suites.cjs` prints `HELIO_JEST_SHARD must be
  "<i>/<n>" with 1 <= i <= n, got "4/3"` and exits 2. `=abc` behaves the same way, also exit 2. That is the same
  exit code as the base, because `parseShardEnv` still runs before the resolver.
- Tasks 1.1-4.6 are all marked done and match the diff. The diff touches no `backend/`, `frontend/`, `.github/`,
  `package.json` or hook file, so the HEL-2087 e2e job is untouched and there is no scope creep.
- The spec delta (`specs/ci-frontend-jest-sharding/spec.md`) adds a requirement that matches the implemented
  behaviour, including the non-zero exit naming jest when it resolves nowhere.
- CONSTRAINTS C1-C3 are honoured. C1: still no root node_modules. C2: the red .txt files and the nested test landed
  in 6c1070234, before the fix commit. C3: the .cjs tests were run directly, by the executor and again by me.

### Phase 2: Code Review — PASS
Issues: none blocking.

Fresh gate runs, all in `WORKTREE_PATH`. `CLEAN_WORKTREE` was not set. Transcripts are in
`/home/matt/Development/helio/.concertino/scratch/HEL-2086/eval-*.txt`.
- I ran both wrapper test files directly with root jest
  (`/home/matt/Development/helio/node_modules/jest/bin/jest.js --maxWorkers=3`), because CON-289's isolation gate
  skips .cjs and .js targets. Result: 2 suites and 30 tests passed. Afterwards there was no `helio-jest-nested-*`
  directory left in the temp dir, so `afterAll` cleanup works.
- Mutation A: I restored `ROOT_JEST = <ROOT>/node_modules/.bin/jest` as the command, in a two-file scratch copy (the
  delivery code was never modified). Nested cases 1 and 2 went red on `ENOENT`, case 3 passed, exit 1. The
  unmutated control copy passed 3/3. I then removed the scratch copy.
- Mutation B: I changed the resolver to resolve from `process.cwd()`. Cases 1 and 2 went red, exit 1.
- `npm test`, the full pre-commit hook, `lint` and `format:check` (both inside the hook): all exit 0.
- The changed files are 96, 106 and 144 lines, all under the ~250 soft budget, so no file crosses ~400.
- Comments follow the CONTRIBUTING "Comments" rules: each `HEL-2086:` reference carries its decision inline.
- Error handling: if jest cannot be resolved, `runSuites` logs one message and returns 1 before it spawns anything.
  A unit case with a throwing resolver checks zero spawns, exit 1 and one message. Nested case 3 checks the same
  thing end to end.
- Test-fixture safety: `beforeAll` refuses to run when `os.tmpdir()` has any ancestor holding `node_modules/jest`.
  Every helio checkout and lane worktree sits under the main checkout, which has jest, so the fixture cannot land
  inside one. The child's env drops `NODE_PATH` and `HELIO_JEST_SHARD`, and its cwd is a separate directory with no
  `node_modules`.

Deviation noted (not a code defect): early in the run the executor once piped a test run through `| grep -v WARN`,
as it reported itself. That run is not load-bearing for any evidence I relied on, since I re-ran every check myself.

### Phase 3: UI Review — N/A
This change only touches tooling (`scripts/run-jest-suites.cjs` and two jest tests). No file matches `frontend/**`,
`ApiRoutes.scala`, `schemas/**` or `openspec/specs/**`. The spec delta is under `openspec/changes/`. No servers
were started.

### Overall: PASS

### Change Requests
none

### Non-blocking Suggestions
- `scripts/run-jest-suites.test.js`: the existing spawn-error case now logs
  `failed to run <process.execPath>: ENOENT`, for example `/home/matt/.hermes/node/bin/node: ENOENT`, into the
  `npm test` output. It is harmless, but someone grepping for ENOENT may read it as the real failure. A `log` stub in
  that case would silence it.
- `scripts/run-jest-suites.nested.test.js:46-53`: `run` assigns `result` and then returns it straight away. It could
  return the `spawnSync` call directly.
- The nested test writes its fixture under `os.tmpdir()`, so it goes to `/tmp` when `TMPDIR` is unset. That is
  consistent with the repo's other tests (`check:test-temp-dir-hygiene` passed in the hook) and it is cleaned up.
