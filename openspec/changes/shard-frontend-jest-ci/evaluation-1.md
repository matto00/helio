## Evaluation Report — Cycle 1 (evaluation-1.md)

Reviewed HEAD `db3534a448e8732b9306167a0abcd63349d45fd5` (commits 5dc60e079 red, db3534a44 green) against base
`e7acd522a12a0f1c58f791158a48349b845ef7ae` (resolved live via resolve-review-base.sh).

### Phase 1: Spec Review — FAIL

- ACs: measurement done (design.md / measurements.md); jest moved to a 3-leg `frontend-jest` matrix; `ci-complete`
  needs and parity still pass; HEL-1442 caps unchanged (no diff under `scripts/lib/`, `jest.config.js`,
  `frontend/jest.config.cjs`, `.husky/`). The 25% headroom AC rests on a projection (681 s of 1200 s; ~225 s per leg of
  600 s). The PR CI times are planned for Delivery (measurements.md has an empty table for them). That is acceptable at
  this gate, but Delivery must fill it in.
- Red first: 5dc60e079 holds red-run.txt plus empty stubs (`run-jest-suites.cjs` +2 lines, `check-jest-shards.mjs`
  +4 lines). Between red and green, the test and selftest diff is Prettier reflow only. No assertion was weakened.
- Scope: no e2e job, `e2e/shard-weights.tsv` or `.husky/**` edits.
- **Issue (task 4.4 / design "Gate-Chain Implications": "An isolation transcript ... is required evidence"):** the
  transcript at `.concertino/runs/HEL-2076/evidence/.concertino/gate-chain-isolation-evidence/scripts__run-jest-suites.cjs.md`
  records `Exit code of the target script's own run: 126` and the output
  `test-gate-in-isolation.sh: line 155: .../scripts/run-jest-suites.cjs: Permission denied`. The wrapper never ran.
  The helper's `run_target` maps only `*.mjs|*.js` to `node` and `*.sh` to `bash`, and executes anything else
  directly. `scripts/run-jest-suites.cjs` is committed as mode 100644, so it cannot be executed directly. The
  transcript's "Verdict: PASS" therefore says only that a command which never started corrupted nothing, which is
  not evidence about the gate-chain change. Task 4.4 is marked `[x]` regardless.

### Phase 2: Code Review — PASS

Gates I ran myself in WORKTREE_PATH (nice -n 19, local caps = 3 jest workers):
- `npm run lint`: exit 0. `npm run format:check`: exit 0. `npm run typecheck`: exit 0.
  `npm --prefix frontend run build`: exit 0.
- `npm test` unsharded: root 129 suites / 1332 tests; frontend 1164 suites / 11843 tests. All pass, exit 0.
- `HELIO_JEST_SHARD=1/3|2/3|3/3 npm test`: root tests 447 + 418 + 467 = 1332 (43 suites each); frontend tests
  3849 + 3794 + 4200 = 11843 (388 suites each). All pass. The sums match the unsharded run exactly, which
  independently confirms exact-once coverage.
- `HELIO_JEST_SHARD=4/3 npm test`: exit 2, names the variable, spawns nothing.
- `check:jest-shards`: exit 0 (root 43/43/43, frontend 388/388/388). `check:jest-shards:selftest`: exit 0.
- `check:ci-complete-needs` and its selftest pass, and needs now include `frontend-jest`.
  `check:precommit-ci-parity` and its selftest pass (14/14). `check:openspec` and `check:spec-structure` pass.
- Wrapper unit tests (`scripts/run-jest-suites.test.js`): 23/23 pass.

My own mutations against the real check. Each copied `check-jest-shards.mjs` + `run-jest-suites.cjs` into scratch,
pointed ROOT at the worktree, and ran it on the real repo:
- M1: the wrapper's sharded root command gains an extra `--testPathIgnorePatterns`. Result: exit 1, root files
  reported "in no shard".
- M2: the check lists only shards 1..n-1. Result: exit 1, files reported "in no shard".
- Control (unmutated copies, same harness): exit 0.
- Against the real ci.yml text, `parseCiPlan` rejects a template of `/4` and a matrix of `[1, 2, 4]`.

The proof can genuinely fail.

Unsharded argv compared with the old `jest && npm --prefix frontend test`:
- `buildJestCommands({}, [])` gives `jest []`, then `npm ["--prefix","frontend","test"]`.
- With extras, they are appended to the npm command with no `--`. This matches npm's old behaviour of appending
  extras to the script string, where they land on the inner npm.
- Only argv0 differs: jest now resolves to the absolute `node_modules/.bin/jest` instead of through PATH. It is the
  same binary.
- The order is unchanged, and the wrapper stops on the first failure. A signal maps to 1 and a spawn error to 1.

ci.yml step lists, diffed with js-yaml against main: `frontend` keeps all 66 non-jest steps (landing-build steps
unchanged in order) and adds `check:jest-shards:selftest` and `check:jest-shards`. `npm test` and the
sampler/summary/upload steps moved to `frontend-jest`, with the per-leg artifact name and a 540 s sampler bound.

File length: the new files are 81, 113, 144 and 128 lines. `CONTRIBUTING.md` grew from 403 to 404 lines and
`ci.yml` from 974 to 1007; neither is a source file under the ~250/~400 budget. No mechanical violations found.

### Phase 3: UI Review — N/A
No `frontend/**`, ApiRoutes, `schemas/**` or `openspec/specs/**` source change (CI config + node scripts only).
Per the orchestrator's instruction, no browser was used and no dev servers were started.

### Overall: FAIL

### Change Requests
1. **Make the gate-chain isolation transcript real** (`scripts/run-jest-suites.cjs`, task 4.4). The current
   transcript is exit 126, "Permission denied": the target never ran. Do one of the following:
   (a) Commit `scripts/run-jest-suites.cjs` as executable (git mode 100755; it already has a
   `#!/usr/bin/env node` shebang) and re-run
   `scripts/concertino/test-gate-in-isolation.sh HEL-2076 scripts/run-jest-suites.cjs test` with the lane's TMPDIR.
   The new transcript must show the wrapper actually executing (a non-126 exit and jest output), then be persisted
   via persist-evidence.sh, replacing the vacuous one.
   (b) If executing the full suites under the fixture is not wanted, rewrite the transcript's note and task 4.4 to
   say plainly that the helper cannot invoke a `.cjs` target (its `run_target` handles only `.mjs`/`.js`/`.sh`), so
   no isolation run happened. Give the argument for why the wrapper is safe without one (it spawns the same two
   commands the hook ran before and writes nothing itself). Raise the helper's missing `.cjs` case as a Concertino
   follow-up through the orchestrator.
   Either way, do not keep a "PASS" transcript of a run that never started.

### Non-blocking Suggestions
- `parseShardEnv("01/3")` is accepted as shard 1/3. This is harmless, since CI only produces `${{ matrix.shard }}`,
  but the `^\d+/\d+$` regex is looser than the doc comment implies.
- At Delivery, fill in the measurements.md post-change table for `frontend` and each leg. The headroom AC is
  otherwise unevidenced.
