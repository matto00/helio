## Skeptic Report — design gate (round 1, skeptic-design-1.md)

Reviewed at HEAD e7acd522a12a0f1c58f791158a48349b845ef7ae (planning artifacts untracked in the change dir).

### What I verified (with evidence)

- **Spawn-cwd guard:** `assert-cwd.sh` printed `READY ambient=/home/matt/Development/helio branch=task/shard-frontend-jest-ci/HEL-2076`.
- **Measurements hold:** `gh api .../runs/48719937266/jobs`: frontend job 05:20:34 to 05:40:10 (1176 s);
  `npm test` 05:31:49 to 05:40:00 (491 s); `check:no-credential-leak:selftest` 05:23:45 to 05:30:52 (427 s); lint 76 s.
  These match design.md's table. The projection (~681 s left in `frontend`, 57% of 20 min) follows from them.
- **Jest shard/listTests ordering:** root `@jest/core` 30.2.0 `build/index.js:3372-3386` and frontend 30.3.0
  `:3367-3381` apply `sequencer.shard` before the `listTests` branch, and `--listTests` honours `globalConfig.json`
  (prints `JSON.stringify(testsPaths)`). Default sequencer `shard` (`@jest/test-sequencer` :144-161) hashes the
  rootDir-relative path, so the partition is the same on every runner. Design Decision 3's premise is correct; the
  "`--json` if available" hedge is unnecessary (it is available).
- **ci-complete:** `needs.*.result` contains/failure/cancelled covers a matrix job's aggregate result; adding
  `frontend-jest` to `needs` is sufficient for gating. `check:ci-complete-needs` is fail-closed on omission.
- **Parity:** `check-precommit-ci-parity.mjs` covers a hook script by name (`npm test`) in any job of
  `ci-complete.needs`; a matrix job's `steps[].run` is scanned like any other. Keeping the literal `npm test` in the
  legs keeps parity by name. Correct.
- **Timing capture:** `scripts/lib/jest-timing-capture.cjs` keys only off `HELIO_JEST_TIMING_DIR`; per-leg capture
  writes `jest-timing-root.ndjson` / `jest-timing-frontend.ndjson` on separate runners, with no collision.
- **Root jest cannot unit-test an `.mjs` module (probe):** in
  `/home/matt/Development/helio/.concertino/scratch/HEL-2076/skeptic-design-probe/`, a root-style jest config (same
  jest 30.2 binary, ts-jest transform for ts only, as root `jest.config.cjs` has) loading a `.mjs` that uses
  `import.meta.url`: `require("./mod.mjs")` failed in `Runtime.createScriptFromCode`, and `await import("./mod.mjs")`
  failed with `TypeError: A dynamic import callback was invoked without --experimental-vm-modules`. 2/2 failed.
  Existing root-jest-tested scripts are all CJS (`scripts/jest-timing-report.test.js`,
  `scripts/lib/jest-timing-capture.test.js`, ...).
- **Doc drift:** `CLAUDE.md:22` states "its script is `jest && npm --prefix frontend test`"; this change replaces that
  script, and no task updates the line.

### Verdict: REFUTE

### Change Requests

1. **Decision 2 / task 1.1 can't be done as written.** `scripts/run-jest-suites.mjs` (ESM, resolves paths with
   `import.meta.url`) "unit-tested by root jest" fails: root jest cannot load `.mjs` without
   `--experimental-vm-modules` (probe above, both `require` and dynamic `import` fail). Choose one and state it in
   design.md and tasks.md:
   (a) make the wrapper `scripts/run-jest-suites.cjs` (`__dirname`, `module.exports`) and test it with a root
   `scripts/run-jest-suites.test.js`, like the HEL-1601 scripts; or
   (b) keep `.mjs` and test `parseShardEnv`/`buildJestCommands` with a node selftest (`*.selftest.mjs` plus an npm
   script wired into the `frontend` job), like `check:e2e-shard:selftest`.
   Update the Gate-Chain checklist's "resolves from `import.meta.url`" line to match.

2. **The exact-once proof is not tied to what CI actually runs.** Decision 3 reads N from the matrix *length*. The
   legs' shard comes from a separate literal (`HELIO_JEST_SHARD: ${{ matrix.shard }}/3`), and the check invokes
   `jest --listTests --shard=i/N` itself rather than the wrapper's commands. Under that design the check stays green in
   at least two cases that would break CI coverage:
   - The matrix is `[1, 2]` while the env still says `/3`. The check proves 1/2 and 2/2, but CI runs 1/3 and 2/3, and
     shard 3/3 (about a third of the suites) never runs.
   - A `buildJestCommands` bug adds `--shard` to root jest only. Every leg then runs the full frontend suite, which is
     green, wastes time, and proves nothing.

   Required changes:
   - The check reads the leg values and the `HELIO_JEST_SHARD` template from ci.yml. It fails closed unless the matrix
     is exactly `1..N` and the template's denominator equals N.
   - The check builds its listTests invocations from the wrapper's own `buildJestCommands({HELIO_JEST_SHARD: "i/N"})`
     plus `--listTests --json`, so both commands are proved as the wrapper emits them.
   - The selftest gets a mutation for each case: denominator mismatch, a non-contiguous matrix, and a missing shard
     argument on one suite.

3. **Argument handling is ambiguous between unsharded and sharded mode.** Today, root `npm test -- X` runs
   `npm --prefix frontend test X`. There is no `--`, so `X` becomes an npm config flag and never reaches jest
   (CLAUDE.md:22). Decision 2 keeps that for unsharded mode ("same extra args as today"). It then switches sharded mode
   to `npm --prefix frontend test -- --shard=i/n <extra>`, where the extra arguments do reach jest. The spec only says
   "exactly the arguments it ran before".
   - State both argv forms in design.md: unsharded is `["--prefix","frontend","test",...extra]` with no `--`.
   - Pin both in the unit tests.
   - Either say that extra arguments in sharded mode reach jest on purpose (and why), or reject extra arguments when
     `HELIO_JEST_SHARD` is set.

4. **Add a task to update `CLAUDE.md:22`.** After this change, the sentence "its script is
   `jest && npm --prefix frontend test`" is false. The line must name the wrapper and still describe how the arguments
   behave. The optional comment at `scripts/check-precommit-ci-parity.mjs:23` uses the same text as an example. HEL-2074
   edits a different CLAUDE.md line in parallel, so keep this to a one-line edit to keep the rebase trivial.

### Non-blocking notes

- Decision 3 says "`--json` if available, else line parse". `--json` is available (verified above), so drop the
  fallback branch. "The listTests call must run with `CI=true`-independent config; it uses whatever the configs
  resolve" says nothing either way; replace it with the env the check actually sets.
- The wrapper should map a signal-killed child (`status === null`) to a non-zero exit (e.g. 1, or 128+signo). Never
  exit 0.
- The legs skip every step the `frontend` job runs before `npm test` today (lint, typecheck, pack, build, ...). I found
  no test that depends on those artifacts: `binSymlinkLaunch.test.ts` builds its own temp tree. The PR CI run is the
  real proof, so state this assumption in design.md so the evaluator checks for it.
- `check:jest-shards` adds 8 `--listTests` runs to `frontend`. Record its step time in measurements.md alongside the
  post-change job time.
- tasks.md has an empty "Standing Constraints" heading. Fill it or remove it.
