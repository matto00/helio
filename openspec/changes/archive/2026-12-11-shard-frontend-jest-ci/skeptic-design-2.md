## Skeptic Report — design gate (round 2, skeptic-design-2.md)

Reviewed at HEAD e7acd522a12a0f1c58f791158a48349b845ef7ae. The planning artifacts are untracked in the change dir.

### What I verified (with evidence)

- **Spawn-cwd guard:** `assert-cwd.sh` printed `READY ambient=/home/matt/Development/helio branch=task/shard-frontend-jest-ci/HEL-2076`.
- **Round-1 CR1 (.mjs cannot be tested by root jest): resolved.** Decision 2 and the Gate-Chain checklist now name
  `scripts/run-jest-suites.cjs`, with paths taken from `__dirname`, and a root test `scripts/run-jest-suites.test.js`.
  The root `jest.config.cjs` `testMatch` is `**/?(*.)+(spec|test).[tj]s?(x)` and `scripts/` is not ignored, so root
  jest will collect that test.
- **Round-1 CR2 (the proof was not tied to what CI runs): resolved.** Decision 3 and the spec requirement now:
  - read both the matrix and the `HELIO_JEST_SHARD` template from ci.yml;
  - fail closed unless the matrix is exactly `[1..N]` and the template is `${{ matrix.shard }}/N`;
  - build the listTests invocations from the wrapper's own `buildJestCommands`;
  - assert that every command carries `--shard`.

  The selftest list covers the three mutations I asked for (denominator mismatch, `[1, 3]`, a missing `--shard` on
  one suite), plus a missing matrix and a clean case.
- **Round-1 CR3 (argument handling): resolved.** Both argv forms are stated:
  - Unsharded: `["--prefix","frontend","test",...extra]`, with no `--`. This matches today's
    `jest && npm --prefix frontend test` (root `package.json:78`).
  - Sharded: extra arguments are rejected before anything is spawned, and the error names the variable.

  Task 1.1 pins both forms, the rejection, malformed values and the signal-to-exit mapping.
- **Round-1 CR4 (CLAUDE.md): resolved.** Task 3.5 and Decision 8 cover `CLAUDE.md:22` and
  `scripts/check-precommit-ci-parity.mjs:23`. I confirmed both lines still carry the old script text.
- **Round-1 non-blocking notes were addressed:**
  - The `--json` fallback was dropped.
  - `CI=true` is stated.
  - A signal-killed child exits 1.
  - The Decision 7 assumption is stated.
  - The `check:jest-shards` step time goes in measurements.md (task 4.5).
  - The empty "Standing Constraints" heading was removed.
- **Jest 30 shard partition, re-measured live (frontend jest, worktree `frontend/node_modules`):**
  - `CI=true jest --config jest.config.cjs --shard=i/3 --listTests --json` gave 388 / 388 / 388 files. The sha1
    prefixes of the three sorted lists differ (55b1d00f, d04b95d5, e4eb0cb1).
  - The unsharded run gave 1164 files. 388 x 3 = 1164.
  - So `--shard` is applied before `--listTests`, and the check's method works.
  - I could not run root jest here: the worktree has no root `node_modules`. Round 1 verified the same code path in
    `@jest/core` 30.2.0.
- **Decision 7 (the legs skip the earlier `frontend` steps):** in ci.yml the frontend build
  (`npm --prefix frontend run build`) runs after `npm test` today, so no test can depend on it.
  - `check:helio-mcp-pack` builds `helio-mcp/dist`, but root jest ignores `/helio-mcp/dist/`.
  - A grep of `helio-mcp/src` and `scripts` tests for `dist/` finds only `ajv/dist/2020.js` imports and
    `binSymlinkLaunch.test.ts`, which builds its own temp tree.
  - Fresh worktrees run the hook's `npm test` with no dist at all.
  - The assumption holds on the evidence available. PR CI is the final proof.
- **Timing capture:**
  - Only two consumers of the artifact name exist, ci.yml:211 and CONTRIBUTING.md:307/313. Task 3.4 covers the
    CONTRIBUTING.md one.
  - The sampler bound of 540 s is below the 600 s leg timeout, which satisfies the MODIFIED requirement.
  - CONTRIBUTING.md:332 states the 1080 s bound, so it must be updated under task 3.4. That fits the task's scope.
  - The unmodified requirement "The artifact is readable in one command" still holds for each leg's artifact.
- **OpenSpec:** `openspec validate shard-frontend-jest-ci --strict` reports `Change 'shard-frontend-jest-ci' is valid`.
  The MODIFIED requirement names match `openspec/specs/ci-jest-timing-capture/spec.md:38,48` exactly.
- **Headroom against the ACs:**
  - `frontend` projects to about 681 s of a 1200 s timeout (57%).
  - Each leg projects to about 225 s of a 600 s timeout (38%).
  - Both are under 75%. The spec requires the measured PR CI times to prove this, so it is not left as a projection.
- **Scope:**
  - Every AC has at least one task: measurement (design table plus 4.5), headroom (3.1/3.2/4.5), ci-complete and
    parity (3.3/4.2), local caps (4.3, no worker change).
  - Nothing is planned for the e2e job, `e2e/shard-weights.tsv` or `.husky/**`.

### Verdict: CONFIRM

### Non-blocking notes

- **npm prints its lifecycle banner to stdout.** Probe (npm 10.9.8): `npm --prefix . test -- --a` writes
  `> x@1.0.0 test` / `> <cmd>` to stdout. A `JSON.parse(stdout)` on the frontend listTests output will therefore throw.
  That fails closed, not silently. Still, the "read from the JSON array on stdout" step should either take the line
  that starts with `[` or add `--silent` before `--prefix`. Adding `--silent` adds an argument the wrapper does not
  emit, so if it is used, name that difference in the check.
- **Shard denominator:** the backend job derives its shard count from `strategy.job-total` (ci.yml:246-247).
  `HELIO_JEST_SHARD: ${{ matrix.shard }}/${{ strategy.job-total }}` would make a denominator mismatch impossible by
  construction. The planned literal `/3` plus the check is also sound. Either is fine, but the check's accepted
  template must match whichever is chosen.
- **Decision numbering:** design.md lists the decisions as 1, 2, 3, 7, 8, 4, 5, 6. Reorder them so a cross-reference
  like "Decision 3" stays unambiguous.
- **Spec wording:** "extra arguments still reach only the frontend invocation" is loose. Unsharded extras reach the
  inner `npm`, not jest. The argv in design.md is the precise statement, so the tests should pin to that.
- **Parity selftest fixture:** `scripts/check-precommit-ci-parity.selftest.mjs:21` keeps the old `test` text as a
  synthetic fixture. Leaving it is fine; it does not need to track the real script.
