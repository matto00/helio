## Skeptic Report — final gate (round 1, skeptic-final-1.md)

Reviewed HEAD `6209f7f3d0fede613a9a9e360d9919dc25d93b1d`. The base was resolved live with `resolve-review-base.sh` (origin/main):
`a599a03f36cdb33d48123d53dce8887e3db6c7c9`. After `git fetch`, origin/main is still at that commit. Spawn-cwd guard: `READY`.
I did not trust any of the lane's evidence .txt files or the evaluator's PASS. Every result below comes from a command I ran myself. The scratch transcripts are under
`/home/matt/Development/helio/.concertino/scratch/HEL-2086/`.

### What I verified (with evidence)

- **Precondition: no root node_modules.** I ran `ls -d node_modules` in the worktree before and after every run. Each time it printed `No such file or directory`. I did no install of any kind.
- **The diff (`git diff a599a03f3...HEAD -- scripts/`).** The only code changes are in `scripts/run-jest-suites.cjs`, `scripts/run-jest-suites.test.js` and the new `scripts/run-jest-suites.nested.test.js`.
  - The diff touches none of `.github`, `scripts/lib` (the HEL-1442 caps), `jest.config.cjs`, `frontend`, `package.json` or `.husky`.
  - It does not touch the e2e job owned by HEL-2087.
- **AC2: jest is resolved from `__dirname`, never cwd.** `scripts/run-jest-suites.cjs:19-21` reads `require.resolve("jest/bin/jest", { paths: [ROOT] })`.
  - `ROOT` is `path.resolve(__dirname, "..")`.
  - The wrapper runs jest as `process.execPath <resolved>` with `cwd: ROOT`.
  - The upstream `jest@30.2.0` package.json exports `"./bin/jest": "./bin/jest.js"`, so the subpath is legal.
  - In this worktree it resolves to `/home/matt/Development/helio/node_modules/jest/bin/jest.js`. That is the same jest the old `.bin` walk-up found.
- **AC1: the real pre-commit hook passes in this worktree.** I ran `git hook run pre-commit` with `core.hooksPath=.husky/_`, the TMPDIR from the brief and `nice -n 19`. It exited **0**.
  - The full hook ran, including lint, typecheck, format:check, check:openspec and check:test-temp-dir-hygiene.
  - Its `npm test` step ran `node scripts/run-jest-suites.cjs`.
  - Root suite: `Test Suites: 130 passed, 130 total / Tests: 1339 passed`. This includes `PASS scripts/run-jest-suites.nested.test.js`.
  - Frontend suite: `Test Suites: 1171 passed, 1171 total / Tests: 11949 passed`.
  - The output contains no ENOENT, apart from a deliberate fake-spawn-error test, covered in the notes below.
  - The hook's `npm test` step is the plain `npm test`, so this also shows `npm test` itself works with no install step.
  - Transcript: `skeptic-precommit.txt`.
- **Targeted tests run directly** (not through test-gate-in-isolation.sh, per CON-289). I ran root jest on `scripts/run-jest-suites` with `--maxWorkers=3` and `nice -n 19`: 2 suites, 30 tests passed, exit 0.
- **AC3: the red-first test is failable by mutation.** I ran three mutations in a detached `git worktree add --detach` checkout under scratch, then removed it.
  - **M1: the base (pre-fix) wrapper**, from `git show a599a03f3:scripts/run-jest-suites.cjs`. The nested test fails 2 of 3. The received stderr is `failed to run …/with/wt/node_modules/.bin/jest: spawnSync …/node_modules/.bin/jest ENOENT`. That is the exact ticket symptom. Exit 1.
  - **M2: `paths: [process.cwd()]`**, which breaks the never-cwd property. The nested test fails 2 of 3. Exit 1.
  - **M3: the `--shard` argument dropped from the root jest command.** 2 tests fail across the unit and nested suites. Exit 1.
  - After each mutation the file was restored and `git status` was clean.
- **AC4: shard behaviour is unchanged.**
  - The sharded command is still `[jest, "--shard=i/n"]`. The frontend command is byte-identical. This is pinned by the unit tests and by mutation M3.
  - I ran each check below with `npm run -s`. Each exited 0, with the result shown:

    | Check | Result |
    | --- | --- |
    | `check:jest-shards` | "every jest suite runs in exactly one shard" |
    | `check:jest-shards:selftest` | passed |
    | `check:precommit-ci-parity` | OK |
    | `check:precommit-ci-parity:selftest` | 14/14 |
    | `check:ci-complete-needs` | OK |
    | `check:ci-complete-needs:selftest` | all passed |

  - `check-jest-shards.mjs:114-122` builds its commands from the wrapper's own `buildJestCommands`. So this run executed the newly resolved jest with `--listTests` in this nested worktree, not a stale path.
- **Spec delta.** `specs/ci-frontend-jest-sharding/spec.md` matches the implemented behaviour: resolution from the repo root, a non-zero exit naming jest when nothing resolves, and unchanged shard arguments.

### Verdict: CONFIRM

### Non-blocking notes
- `run-jest-suites.nested.test.js` deliberately throws in `beforeAll` when `os.tmpdir()` sits below any directory with `node_modules/jest`. An example is a TMPDIR inside the helio checkout. The message is clear and CI's `/tmp` is fine, but a local run with such a TMPDIR fails that suite rather than skipping it.
- A pre-existing test (a fake spawn error) logs `failed to run <node execPath>: ENOENT` to the console during the root run. This is expected noise: the message now names the node binary instead of the `.bin/jest` path.
- No UI changes, so no visual review was needed. No servers were started and no DB was touched.
