# Self-test and script faults (tasks 4.1-4.3, 5.2-5.3)

Every red run is saved whole in the file named, with the mutation appended (`red-*.txt`). Each mutation was applied as a
patch and reversed. `guard-sha256-before.txt` still verifies after the last one: the credential guard and its module
folder are byte-identical.

## D1: baseline scans removed, each with the scan that proves the same tree state just before it

| Removed scan | Scan just before it (asserts exit 0, same tree) | Neighbour case shown red | Mutation |
| --- | --- | --- | --- |
| hel956 `driftBaseline` | `mcpEmailGreen` | `red-cred-drift.txt` | `coverage.mjs:108` reports no unclassified directory |
| hel956 `vacuityBaseline` | `driftGreen` | `red-cred-vacuity.txt` | `run.mjs:68` no surface is vacuous |
| hel993 `lockedDirBaseline` | `unreadableGreen` (same not-root block) | `red-cred-unlistable.txt` | `collect.mjs:43` listing errors ignored |
| hel993 `allUnreadableBaseline` | `lockedDirGreen` (same not-root block) | `red-cred-access-order.txt` | `run.mjs:85` access errors printed after vacuity |
| hel993 `credentialPropBaseline` | `importGraphGreen` | `red-cred-credential-prop.txt` | `constants.mjs:104` regex matches nothing |
| hel993 `bfsBaseline` | `credentialPropGreen` | `red-cred-bfs-read.txt` | `checks.mjs:191` walk read error dropped |
| hel846 `vendorBaseline` (docs/ only) | openspec/ `vendorGreen` | `red-cred-docs-vendor.txt` | `checks.mjs:98` docs/ exempted |
| hel846 `entropyBaseline` | docs/ `vendorGreen` | `red-cred-entropy.txt` | `constants.mjs:151` needs 60 characters |

Kept on purpose: `importGraphBaseline` (as root the block before it is skipped, so the scan before it is not the same
one), and every baseline that follows a mutated-copy run.

## D1: the forced-skip probe

- `process.env.CI` branch removed: `red-cred-no-ci-branch.txt`.
- Skipped-cases summary branch removed: `red-cred-no-skip-branch.txt`.

## D2: dev-data timer

- Root cause probe (`probe-spawn-timeout.txt`): a failed `spawn` with `timeout` emits `error` and `close`, never `exit`,
  and the process lives for exactly the limit.
- Fix removed: `red-dev-data-no-clear.txt` ("the process took 90117 ms to end").
- Limit still kills a stuck psql (once, limit shortened to 2 s, stand-in `psql` that sleeps 60 s):
  `stuck-psql-still-killed.txt`.

## D4: needed-script and leg guard

- `lib/ci-sbt-diag.sh` dropped from `COVERED`: `red-needed-uncovered.txt`.
- Unreadable file list answers "skip": `red-needed-unreadable-skips.txt`.
- Leg guard: `check-ci-backend-selftest-leg.selftest.mjs` mutates the real `ci.yml` in memory (condition, job, step,
  checkout depth, max-parallel); each case asserts its own message.

## D7: commit-hook scope

- Rename detection on: `red-scope-renames.txt`. Merge check removed: `red-scope-merge.txt`.
- Any extension: `red-scope-any-extension.txt` (includes the real hook skipping jest for a `.mjs` file).
- Any path: `red-scope-any-path.txt`. Empty list accepted: `red-scope-empty.txt`.
- `check:no-credential-leak` moved behind the exit in the real hook: `red-parity-real-hook.txt`.
- Parity guard turned into an allow-list after evaluation-1 (skips without the word `exit` passed it):
  `red-parity-allow-list.txt` is the new cases against the guard before that fix, `parity-probe-after.txt` the
  evaluator's probe after it.

## 5.1: which hook checks read files under openspec/changes/

Method and counts: `hook-openspec-trace.txt` (strace of every `npm run` line of the hook and of root jest), plus
`jest-static-openspec.txt` for the frontend suite (its tests are under `frontend/src/**` and name `openspec` only in
comments).

- Read report files: `check:openspec`, `check:no-credential-leak`, and `check:no-credential-leak:selftest`, which reads
  them only through that same guard (always run).
- List directories there but read no file: `format:check`, root jest.
- Read nothing there: all the others, `check:spec-structure` and `check:repo-integrity` included. The design keeps those
  two before the exit; that is harmless, but they are not there because they read reports.

Limit of the method: it follows opens and directory listings, not bare existence checks (`stat`).
