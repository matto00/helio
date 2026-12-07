## Evaluation Report — Cycle 1 (evaluation-1.md)

Reviewed HEAD `ba1ac262687964a7b4bfb3362254631f09232de3` (commits 7e8b748ec, ba1ac2626) against base
`2d8b6844bcb2fdda0af50d27427071d083bc1ed4` (resolved live via resolve-review-base.sh).

### Phase 1: Spec Review — PASS

- AC1 (duplicate fails; merged tree with a shared version fails): one tree rule (D1). On the PR merge ref, "branch adds
  a version base has" and "two files in the merged tree share one" are the same condition. Verified live:
  `node scripts/check-migration-versions.mjs --ref 3a4d75ab3` exits 1 and names both V153 files and V154;
  `--ref origin/main` and the working tree exit 0.
- AC2: per the owner ruling `tree-check-only`, it is documented as NOT closed for human merges (design.md D4, Risks,
  proposal Non-goals, ci.yml comment, script header). The D4 reasoning is accurate: ruleset 14964282 has
  `strict_required_status_checks_policy: false`, a PR run's merge ref is fixed when the run is triggered, and the
  `push: main` run detects the clash after the fact. I did not FAIL on this. One wording point is listed under
  Suggestions: two code comments put CON-287 in the present tense.
- AC3: the V153 reproduction is red. The embedded list in the selftest matches `git ls-tree -r 3a4d75ab3` exactly
  (I diffed it: LIST-MATCHES). The mutation evidence is real; I re-ran it myself (see Phase 2).
- AC4: the message names the clashing files and `Rename ... to the next free version: V154.`
- tasks.md: all items checked and match the diff. No scope creep: scripts/, package.json, ci.yml and openspec only.
  `openspec validate --strict` passes.
- CONSTRAINTS C1-C6 are all honored:
  - C1: gap documented, CON-287 cited, no settings change.
  - C2: `--ref` and `--root` work stand-alone.
  - C3: the red-first commit 7e8b748ec holds the selftest and `red-selftest.txt` before the implementation commit,
    and the mutation is recorded.
  - C4: no `.husky/**` change. The files are 140 and 260 lines.
  - C5: listing is recursive; `ls-tree` paths are reduced to basenames; zero migrations fails closed, and so does a
    git error.
  - C6: the mutation reaches the CLI subprocess and `--ref` cases.

### Phase 2: Code Review — PASS

I ran every gate fresh in WORKTREE_PATH. `CLEAN_WORKTREE` was unset. The files under `frontend/**` and `backend/**`
were not changed, so I ran the gates that cover the changed files:

- `npm run check:migration-versions:selftest`: 20/20 PASS, exit 0. TMPDIR was set to the scratchpad; no `hel1996-*`
  directory was left behind.
- `npm run check:migration-versions`: OK, exit 0.
- `npm run lint`: exit 0. Direct `eslint --max-warnings 0` on both new files: exit 0.
- `npm run format:check`: clean. Prettier on the new files, ci.yml and the change dir: clean.
- `check:ci-complete-needs`: OK.
- `check:precommit-ci-parity`: OK.

**GIT_* isolation (design Risks).** Every child git call goes through `cleanEnv()`, which deletes
`GIT_DIR/GIT_INDEX_FILE/GIT_WORK_TREE/GIT_PREFIX`. This covers the script's `listNames` and the selftest's `git()` and
`cli()`. I verified it by behaviour: I ran the selftest with `GIT_DIR=/nonexistent GIT_INDEX_FILE=/nonexistent/idx
GIT_WORK_TREE=/nonexistent` and it still passed 20/20 (exit 0).

**CI depth-1 SKIP of the real `--ref 3a4d75ab3` case: acceptable, not a vacuous pass.** I reproduced CI's checkout as
a `git clone --depth 1` of the branch in scratch. The unmutated selftest prints the SKIP and passes. I then mutated the
script in that shallow clone; the worktree was never touched, and the clone was deleted afterwards. Every mutation
still went red with the real case skipped:

| Mutation | What it changes | Result in the shallow clone |
| --- | --- | --- |
| M1 | `--ref` listing keeps full paths (basename dropped, the C5 vacuous-pass hazard) | 2 FAIL, including the `--ref` duplicate case |
| M2 | findClashes disabled (the executor's mutation) | 8 FAIL, including the CLI subdirectory case and the CLI `--ref` duplicate case |
| M3 | `run` ignores the ref | 2 FAIL |
| M4 | CLI `--ref` argument parsing dropped | 3 FAIL |
| M5 | Empty-listing fail-closed removed | 2 FAIL (default and `--ref` modes) |

So the throwaway-repo `--ref` cases prove the `--ref` CLI path red in CI on their own. The real-commit case adds
local-only corroboration. The skip is logged as `SKIP`, not as a PASS line.

Code quality: the pure functions are small, BigInt parsing is correct, there are no magic values, and no dead code.
The git call uses `execFileSync` with no shell, and an argument is validated as present. The git error path is
surfaced and fails closed.

### Phase 3: UI Review — N/A

Only scripts, CI and openspec changed. No servers or database were started.

### Overall: PASS

### Change Requests

none

### Non-blocking Suggestions

- **AC2 wording accuracy.** `.github/workflows/ci.yml:149` ("lane merges are covered by CON-287 (the auditor re-runs
  this script ...)") and `scripts/check-migration-versions.mjs:15` ("lane merges are covered by CON-287") use the
  present tense. CON-287 is an open ticket. design.md D4 states it correctly: "Until CON-287 ships, the lane-brief
  `git ls-tree origin/main` step stays." Suggest "will be covered by CON-287 (open); until then the lane-brief
  ls-tree step remains", so no reader drops the manual step early. The PR body should use the same wording.
- `formatFailure` prints basenames only. For a duplicate inside a subdirectory (the recursive case), printing the
  path relative to the migration directory would make the rename target unambiguous.
- `cleanEnv()` is duplicated in the script and the selftest (`check-migration-versions.mjs:76`,
  `.selftest.mjs:87`). The selftest could import it as an export.
- The `catch {}` at `selftest.mjs:252` wraps the whole real-commit block, not just `git cat-file`. Any unexpected
  throw there would read as SKIP. Narrowing the try to the `cat-file` probe would make the SKIP mean exactly "commit
  absent".
- A `--ref` value beginning with `-` is passed to `git ls-tree` as an option. This is an internal tool, so the risk
  is low, but `git rev-parse --verify --end-of-options <ref>` first, or rejecting a leading `-`, would close it.
