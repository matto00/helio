## Context

`.github/workflows/ci.yml` job `frontend` (timeout 20 min) runs ~75 steps sequentially, including `npm test`
(root `package.json`: `jest && npm --prefix frontend test`). Root and frontend jest are on jest 30.2 / 30.3, whose
CLI `--shard=<i>/<n>` is applied before `--listTests` (`@jest/core` runJest: shard at build/index.js:3376, listTests
at :3386). Jest reads `shard` from argv only (`jest-config` normalize: `if (argv.shard)`), so a config-file or env
route does not exist; the shard must arrive as a CLI argument. `check:precommit-ci-parity` requires the hook's
`npm test` to appear, by name or by an underlying `node <path>`, in a job in `ci-complete.needs`.

### Measurements (GitHub API step times, 11 passing runs, 2026-12-10/11)

| Run | job | npm test | cred-leak selftest | lint | typecheck |
| -- | --: | --: | --: | --: | --: |
| 48719937266 PR (slowest) | 1176 s | 491 s | 427 s | 76 s | 25 s |
| 48689844371 PR | 1169 s | 490 s | - | 75 s | 25 s |
| 48683549612 main | 1152 s | 469 s | - | 78 s | 25 s |
| 48680040065 PR (fastest) | 864 s | 336 s | 333 s | 52 s | 17 s |
| 8 others | 879-1003 s | 352-400 s | - | 54-72 s | 17-20 s |

jest-timing artifact of 48719937266: root jest 129 files / ~54 s wall, frontend jest 1154 files / ~435 s wall,
peak load1 6.6, min MemAvailable 7.5 GB (no memory pressure). Format check 27-40 s; every other step < 10 s.
Both cancelled attempts (48723777012, 48741413898 attempt 1) ran out at 20:00-20:18 inside `npm test`.

Projection: `frontend` without jest = 1176 - 491 - ~4 s timing steps ~= 681 s (11.4 min, 43% headroom at 20 min).
Each jest leg at 3 shards ~= 491/3 + ~60 s setup ~= 225 s (3.8 min).

## Goals / Non-Goals

**Goals:** every CI job at least 25% under its timeout at the slowest measured load; exact-once jest partition with a
failable proof; local `npm test` and HEL-1442 caps unchanged; parity and needs guards pass.

**Non-Goals:** speeding up `check:no-credential-leak:selftest`; weighted jest shards; any `.husky/**`, e2e job or
`e2e/shard-weights.tsv` change; any test, worker, retry or timeout change.

## Decisions

1. **New `frontend-jest` job, matrix `shard: [1, 2, 3]`, `fail-fast: false`, `timeout-minutes: 10`.** Steps:
   checkout, setup-node (same cache config), `npm ci`, `npm --prefix frontend ci`, `npm --prefix helio-mcp ci` (root
   jest covers `helio-mcp/src`), sampler start, `npm test` with `HELIO_JEST_SHARD: ${{ matrix.shard }}/${{ strategy.job-total }}` and
   `HELIO_JEST_TIMING_DIR`, sampler stop, timing summary, upload `jest-timing-shard-${{ matrix.shard }}-${{
   github.run_attempt }}`. Timeout 10: projected 3.8 min, so 2.6x, matching the file's existing "~2.5x" convention.
   3 legs (not 2): 2 legs would be ~5.5 min each, still fine, but 3 keeps a slow-runner leg far from the limit at the
   cost of one more runner-minute of setup; not 4+ because setup (~60 s) starts to dominate. Alternative rejected:
   raising `frontend`'s timeout to 30 min — it costs no CI parallelism but leaves the critical path at ~20 min and the
   growth trend intact.
2. **Shard plumbing: `test` becomes `node scripts/run-jest-suites.cjs`** (CommonJS: root jest cannot load `.mjs`
   without `--experimental-vm-modules`, skeptic-design-1 probe; paths from `__dirname`, like the HEL-1601 scripts).
   It spawns (no shell, `stdio: inherit`) root `jest` via `node_modules/.bin/jest`, then `npm`, stops on the first
   non-zero exit and exits with it; a signal-killed child (`status === null`) exits 1, never 0. Exact argv:
   - unsharded (`HELIO_JEST_SHARD` unset or empty): `jest` with no args, then `npm --prefix frontend test ...extra`
     with no `--`, byte-identical to today (extra args become npm config flags and never reach jest, CLAUDE.md:22).
   - sharded (`HELIO_JEST_SHARD=i/n`): `jest --shard=i/n`, then `npm --prefix frontend test -- --shard=i/n`. Extra
     args are rejected (exit non-zero before any spawn, naming `HELIO_JEST_SHARD`): CI never passes any, and
     silently changing where they land would be a second behaviour.
   Pure exports `parseShardEnv(value)` (strict `^\d+/\d+$`, 1 <= i <= n, else throw naming `HELIO_JEST_SHARD`) and
   `buildJestCommands(env, extraArgs)` returning `[{cmd, args}, {cmd, args}]`, pinned by root jest unit tests in
   `scripts/run-jest-suites.test.js`. CI keeps the literal `npm test`, so parity coverage is by name, unchanged.
   Alternative rejected: separate `test:shard` script, which needs a parity special case and can drift.
3. **Exact-once proof `check:jest-shards`** (`scripts/check-jest-shards.mjs`). It reads ci.yml with js-yaml (like
   `check-ci-complete-needs.mjs`): the `frontend-jest` matrix `shard` list and the `npm test` step's
   `HELIO_JEST_SHARD` template, and fails closed unless the job, the matrix and the template exist, the matrix is
   exactly `[1..N]` (N >= 2) and the template is `${{ matrix.shard }}/N` with the same N. It then builds, for each
   i, the wrapper's own `buildJestCommands({HELIO_JEST_SHARD: "i/N"}, [])` and runs each command with
   `--listTests --json` appended (root jest directly; frontend as `npm --prefix frontend test -- --shard=i/N
   --listTests --json`), plus the unsharded lists, with `CI=true` set (CI's resolution). npm prints its lifecycle
   banner to stdout, so the frontend JSON is taken from the one stdout line that starts with `[` (no `--silent`,
   which would add an argument the wrapper does not emit). The accepted template is the literal
   `${{ matrix.shard }}/N` (N = matrix length) or exactly `${{ matrix.shard }}/${{ strategy.job-total }}`; CI uses the
   latter, so a denominator mismatch is impossible by construction and the check still rejects any other form. Paths are made repo-relative and passed to a pure `assertExactOnce(full, shards)` that returns errors
   for a missing file, a file in two shards (naming both), an extra file and an empty shard when full is non-empty;
   plus a check that every built command carries `--shard=i/N` (catches a wrapper that shards one suite only). The
   selftest (`check-jest-shards.selftest.mjs`, node, like `check:e2e-shard:selftest`) feeds each mutation and asserts
   it is reported: dropped file, duplicated file, extra file, empty shard, denominator mismatch, non-contiguous matrix
   (`[1, 3]`), missing matrix, and a command list missing `--shard` on one suite; plus one clean case that passes.
   Both run in `frontend` (not the hook).
4. **`ci-complete.needs` gains `frontend-jest`.** `check:ci-complete-needs` then passes (fail-closed on omission).
5. **Timing capture moves to each leg** (Decision 1). `scripts/jest-timing-report.cjs` is unchanged; CONTRIBUTING.md
   documents downloading the three per-leg artifacts. Sampler bound: 540 s (< 600 s leg timeout).
6. **`frontend` timeout stays 20 min**, comment updated to the post-change measured time; lowering it is not needed.
7. **Assumption for review:** the legs skip the steps `frontend` runs before `npm test` today (lint, typecheck, pack,
   build). No jest test depends on those outputs (`binSymlinkLaunch.test.ts` builds its own temp tree); the PR CI
   run is the proof, and the evaluator checks it.
8. **Docs:** `CLAUDE.md:22` (one-line edit; HEL-2074 edits a different line) and the example in
   `scripts/check-precommit-ci-parity.mjs:23` name the wrapper and keep the argument behaviour accurate.

## Gate-Chain Implications Checklist

The `test` script `.husky/pre-commit` runs now names `scripts/run-jest-suites.cjs`.

- **What does it execute?** `node_modules/.bin/jest` (root) then `npm --prefix frontend test [args]` — the same two
  commands as before, as child processes, no shell string.
- **What environment does it inherit, and from where?** The hook's `process.env` unchanged (passed through to both
  children); it reads only `HELIO_JEST_SHARD`, which no local path sets.
- **Does it write anything outside its own sandbox?** No; it writes nothing itself (jest's own cache/timing writes
  are unchanged).
- **Does it behave differently from a linked worktree than from a main checkout?** No; it resolves paths from its own
  file location (`__dirname`), not cwd, exactly as `jest`'s rootDir does today.
- **What happens on its first run?** Same as `npm test` today; with `HELIO_JEST_SHARD` unset it adds no argument.
  An isolation transcript via `scripts/concertino/test-gate-in-isolation.sh` is required evidence.

## Risks / Trade-offs

- Jest's built-in shard balances by file count, not duration; a leg can be up to ~1.5x the mean. Mitigated by the
  10-minute leg limit (2.6x); measured per leg on PR CI.
- One more required job: three more runners per CI run (~3 runner-min). Accepted for the critical-path cut.
- `npm ci` per leg uses the existing npm cache; no new Actions cache key (HEL-1299 budget unchanged).

## Planner Notes

- Self-approved: 3 legs, 10-min leg timeout, keeping `frontend` at 20 min, CI-only exact-once check.
- `check:no-credential-leak:selftest` (333-427 s) is now the `frontend` job's largest step; a follow-up candidate.
