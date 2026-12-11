## Skeptic Report — final gate (round 1, skeptic-final-1.md)

Reviewed HEAD `8fc87742f1160b5877957313498dfbe0f8966aec`. Base resolved live via `resolve-review-base.sh`:
`e7acd522a12a0f1c58f791158a48349b845ef7ae` (origin/main). There are 3 commits: red-first, the implementation, and the
leading-zero/exec-bit fix. Scope: CI config and node scripts only. There is no UI change, so I used no browser, started
no servers and touched no DB.

### What I verified (with evidence)

- **Spawn-cwd guard:** `READY ambient=/home/matt/Development/helio branch=task/shard-frontend-jest-ci/HEL-2076`.
- **Diff read in full** (`git diff e7acd522a...HEAD` for ci.yml, package.json, CLAUDE.md, CONTRIBUTING.md and the
  parity comment; full reads of `scripts/run-jest-suites.cjs` and `scripts/check-jest-shards.mjs`).
  - `npm test` and its sampler, summary and upload steps moved from `frontend` into a new `frontend-jest` job. That job
    is a matrix `[1,2,3]` with `fail-fast: false` and `timeout-minutes: 10`.
  - The `frontend` job keeps every other step in order (landing-build is relocated, not removed). It gains
    `check:jest-shards:selftest` and `check:jest-shards`.
- **AC1 (measure where time goes):** measurements.md has step times for 11 passing runs from the GitHub API. Slowest:
  job 1176 s, of which `npm test` is 491 s. It also has the jest-timing artifact split for run 48719937266 (root ~54 s,
  frontend ~435 s).
- **AC2 (>=25% headroom):** the design is verifiable now, and the measured PR CI numbers are owed at Delivery (see note).
  - Projections: `frontend` ~681 s of 1200 s (57%); each leg ~225 s of 600 s.
  - Partition re-run by me: `npm run check:jest-shards` gives root 129 = 43/43/43 and frontend 1164 = 388/388/388, exit 0.
  - A real leg run by me, `HELIO_JEST_SHARD=3/3 nice -n 19 npm test` (local caps in force), exited 0:
    - root jest ran 43 suites / 470 tests;
    - then `jest --config jest.config.cjs --passWithNoTests --shard=3/3` ran 388 suites / 4200 tests.
  - The `ENOENT` line in that output comes from the wrapper's own spawn-error unit test, captured inside the passing
    root suite.
- **AC3 (ci-complete and parity):** re-run by me, all exit 0:
  - `check:ci-complete-needs`: 8 jobs; needs include `frontend-jest`.
  - Its selftest.
  - `check:precommit-ci-parity`: 32/32 hook scripts covered, `test` included via frontend-jest's `npm test`.
  - Its selftest: 14/14.
  - ci-complete's results step uses `needs.*.result`, so a failed or cancelled leg fails ci-complete. GitHub reports a
    matrix job's aggregate result as failure if any leg fails.
- **AC4 (HEL-1442 caps unchanged):** `scripts/lib/jest-local-caps.cjs` and both jest configs are not in the diff.
  - With `HELIO_JEST_SHARD` unset, the wrapper builds root `jest []` and then `npm --prefix frontend test ...extras`.
    That is the same argv as the old `jest && npm --prefix frontend test`, apart from the absolute jest path.
    `.husky/pre-commit` line 35 still runs plain `npm test`.
- **Exact-once proof is failable:**
  - `check:jest-shards:selftest` has 19 ok cases, covering dropped, duplicated, extra and empty files, denominator
    mismatch, a `[1,3]` matrix, a matrix starting at 0, a single leg, a missing `--shard` and a wrong shard value.
  - red-run.txt records 17 selftest failures and 23 wrapper-test failures against stubs.
  - The evaluator's end-to-end mutations M1/M2 are in evaluation-1.md.
  - Wrapper unit tests re-run by me: 26/26 pass, including the `01/3`, `1/03` and `00/3` rejections.
- **CI-only failure modes I probed:**
  - **Dependencies:** each leg runs root, frontend and helio-mcp `npm ci`. Root jest collects only `helio-mcp/src/**`
    plus the new `scripts/run-jest-suites.test.js`, so helio-mcp deps are needed and present.
  - **No hidden coupling to old `frontend` steps:** no root, helio-mcp or frontend test spawns `openspec`, `sbt`, `java`,
    `git`, `npm` or `npx` (grep: zero hits). `binSymlinkLaunch.test.ts` builds its own `dist` into a temp dir rather
    than relying on `check:helio-mcp-pack`. This worktree has no `helio-mcp/dist`, so the local leg run had the same
    no-dist condition as CI.
  - **Artifacts:** `jest-timing-shard-<shard>-<run_attempt>` is unique per leg and attempt. No other workflow or script
    references the old `jest-timing-<attempt>` name; CONTRIBUTING.md is updated.
  - **Sampler:** the 540 s self-stop is below the 600 s leg limit. The job is cancelled anyway at timeout, and the
    sampler is stopped by its recorded PID.
  - **Sequencer:** neither jest config sets a `testSequencer`, so jest's built-in hash shard applies. The listTests
    partition confirms it.
  - **Template:** `${{ strategy.job-total }}` is a valid step-env context, and `check:jest-shards` pins the template.
  - **`check:jest-shards` cost in `frontend`:** 2.5 s locally with a warm haste cache. It will be somewhat more cold in
    CI, but negligible against the 1200 s limit.
- **Format/lint:** prettier passes on all changed scripts, ci.yml and package.json; eslint `--max-warnings=0` passes on
  the 4 new scripts. `check:repo-integrity` exits 0. The new files are 81-144 lines.

### Verdict: CONFIRM

### Non-blocking notes

- **AC2 evidence is owed at Delivery.** The measurements.md post-change table must show `frontend` and each of the 3
  `frontend-jest` legs at most 0.75x their timeout (<=900 s and <=450 s) on real PR CI. The auditor should treat an
  empty table as the AC unmet.
- **ci.yml grows from 974 to 1007 lines.** CONTRIBUTING's "a PR that grows an over-limit file splits it" names source
  files. A single workflow file has been treated as config by every recent merge (HEL-1996, HEL-2028 also grew it), and
  `check:ci-complete-needs` assumes a single file. I am not treating this as a defect. Flagging it in case the owner
  reads the rule otherwise.
- **Uneven legs.** Jest's shard split is by file count, not duration, so leg times may differ. The per-leg artifacts
  will show it. If one leg nears 450 s, a duration-weighted split like `e2e-shard.mjs` is the follow-up shape.
