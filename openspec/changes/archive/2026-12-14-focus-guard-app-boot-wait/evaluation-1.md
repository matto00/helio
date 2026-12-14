## Evaluation Report — Cycle 1 (evaluation-1.md)

Reviewed HEAD 9c40dd08def98ffe6baa5e1e706e0942bf39aaa7 against live-resolved base dabd60aa3ecd51ddced41e162b4e6c66f1321f74
(commits 4a0af121d, 9c40dd08d). All evidence below is from the evaluator's own runs; executor claims were re-checked, not trusted.

### Phase 1: Spec Review — PASS
- AC1: all three per-view navigations in `e2e/focus-presence-guard.spec.ts` (169, 271, 277) use `gotoAndAwaitAppBoot`,
  imported from `./support/appBootWait`; the `data-theme` assertion (278) stays on the default window. No other behavior change.
- AC2: `scripts/check-e2e-guard-boot-wait.mjs` + `.selftest.mjs` match design D2/D3 (path scope, nearest-navigation rule,
  explicit-`timeout:` rule, reviewed-marker escape, EXEMPT helper, scanned-count output). Red by mutation independently
  confirmed (see Phase 2).
- AC3: both guard sets green; runtime not grown beyond noise (see Phase 2).
- Tasks 1.1-4.2 all checked and match the diff. No scope creep (test/CI only; no product code, schema or API). Wiring in
  `package.json`, `.husky/pre-commit` and `ci.yml` `frontend` job, adjacent to `check:e2e-user-cleanup`, as designed.
- `workflow-state.md` CONSTRAINTS is empty; nothing to honor beyond the lane brief.

### Phase 2: Code Review — PASS
Gates (evaluator's own fresh runs in WORKTREE_PATH; no `frontend/**`/`backend/**` changes, so the gates run are the ones the
changed files touch):
- `npm run check:e2e-guard-boot-wait`: clean (26 guard files, 6 data-theme waits scanned), exit 0.
- `npm run check:e2e-guard-boot-wait:selftest`: 16/16 PASS, exit 0.
- `npm run check:precommit-ci-parity`: OK (both new scripts listed as ci-complete-covered).
- `npm run format:check`, `npm run lint` (eslint . --max-warnings=0), `npm run check:e2e-types`: all exit 0.

Mutation / red proofs (scratch detached worktree under `.concertino/scratch/HEL-2124/`, removed afterwards):
- Check at parent commit 4a0af121d (unmodified spec): exit 1, `e2e/focus-presence-guard.spec.ts:276: waits on data-theme
  after a plain goto at line 275`. Red confirmed.
- Mutating `e2e/hel2111-contrast-guard-boot-wait.spec.ts:36` from the helper back to `page.goto(`: red naming `:37` after
  line 36. The check generalises beyond the one fixture.
- Selftest can fail: with `checkSource` stubbed to `return []`, the selftest exits 1 with 6 FAIL lines (5 red fixture cases
  plus the mutated-real-spec case).
- Helper not flagged: `e2e/support/appBootWait.ts` is outside the path scope and also EXEMPT; its only `data-theme`
  mentions are in comments, so it is clean on content as well. Selftest case (i) passes on its real file.

File sizes: `e2e/focus-presence-guard.spec.ts` 399 lines (<= 400, as design D1 requires); new
`check-e2e-guard-boot-wait.mjs` 149 and `.selftest.mjs` 108. No file crosses ~400.

Runtime (AC3), evaluator's own measurement: fresh lane servers (7556/10463, lane DB helio_hel2124), 2 workers, nice 19,
the pre-fix spec run from a detached checkout of 4a0af121d against the same servers, interleaved runs:
- before-then-after pairs, wall ms: 65354/70547, 71318/74112, 72412/73843 (machine load was rising through the batch)
- after-then-before pairs, to control for order: 65730/68990, 69968/69463; summed per-test duration (JSON reporter)
  119091/124985 and 126824/124786 ms
- all 12 tests passed in every run (7 before, 7 after, including two untimed pairs at 1.1m/1.0m and 1.0m/1.0m)
- medians across timed runs: before 69.5 s, after 70.5 s; per-side spread about 7 s. The +1 s delta is inside the spread,
  and when the order is reversed "after" is as fast or faster. That matches the executor's +1 s (62 to 63 s). No growth
  beyond noise.
- Contrast guards: `state-surface-contrast-guard-*.spec.ts` (8 files) + `hel2111-contrast-guard-boot-wait.spec.ts`:
  46 passed, 0 failed (5.6m), rc 0.

Executor's grep-piped Playwright evidence: still trustworthy for what it claims. The pass counts (12/12, 46/46) and
timings are reproduced by the evaluator's own unpiped runs with the exit code captured directly. Piping does hide the exit
code, so the executor's `.txt` files are not evidence on their own; this report is.

Code quality: small, readable, reuses `stripComments` from the sibling check, keeps the sibling's CLI and escape shape,
and has no dead code or TODOs. `checkSource`/`scanSource`/`checkTree` are split sensibly. No type, security or
error-handling concerns for a read-only static script (an ENOENT on `e2e/` is handled explicitly and other errors are
rethrown).

### Phase 3: UI Review — N/A
No changes under `frontend/**`, `ApiRoutes.scala`, `schemas/**` or `openspec/specs/**`. The e2e behavior was exercised
under Phase 2.

### Overall: PASS

### Non-blocking Suggestions
- `evidence-check-red.txt` says the stubbed-`checkSource` selftest reported "8 FAIL lines ... and the two real-tree
  cases", which reads as if the stub caused all 8. The two real-tree cases do not go through `checkSource` (the CLI uses
  `scanSource`), and at that commit they were already failing because of the real 276 violation. The stub accounts for 6.
  The conclusion holds; only the attribution is imprecise.
- Selftest case (i) ("the real helper file under its real path") cannot fail if `EXEMPT` is removed, because the path
  lacks "guard" and the file has no code-level data-theme wait. If EXEMPT is meant to be pinned, add a case that feeds
  the helper content under a guard-scoped path, or the real path with a fixture plain-goto + data-theme appended.
- The `[data-theme` selector rule also matches CSS text inside a string (e.g. an injected style tag) in a guard file.
  The real tree has no such case today; the reviewed marker covers it if one appears.
