## Evaluation Report — Cycle 1 (evaluation-1.md)

Reviewed HEAD: 51766dcf5ce4eeac6864a18eeb4c09461726fd0f (base 81089422211e354ac793f48009a24556dcf70da6, resolved live).
Commits: 53830fa61 (evidence + red, precedes the fix), 51766dcf5 (fix).

### Phase 1: Spec Review — PASS
Issues: none blocking.

- AC1 (probe-confirmed cause): `ci-trace-evidence.txt` (CI trace: grid mounts at processed width 1440 with lg geometry,
  re-lays out to md, cell reads one round trip each) plus `probe-log-*.txt` (per-frame atomic samples). The probe
  corroborates the mechanism: transitions start (t=2930, 6 running) BEFORE the processed-width var commits 1408
  (t=3228) and interpolation continues after it (t=3349..3476+), so the old `>= 1100` wait plus cell-by-cell reads can
  straddle the move. The decisive point: an atomic read keeps md.x - (out.x + out.width) at +12.00..12.01 in every
  frame of the transition, so a negative gap such as CI's (md.x 729.23, a non-settled interpolated value, left of
  out's right edge) can only come from a non-atomic read. That makes the cause well-supported even though the race did
  not reproduce locally on its own.
- AC2 (deterministic, not weakened): every original assertion is unchanged character for character (`< 2`, `- 2`
  tolerances, same five md and two lg comparisons). Determinism proven by the executor and re-proven by me (below).
- AC3 (flake list): task 2.7, the PR body, is the orchestrator's and correctly left unchecked.
- AC4 (product defect): settled gap 12.00 in both themes, throttled and unthrottled; no overlap at rest, no escalation
  needed.
- Red (C12): forced-straddle mutation on the ORIGINAL cell-by-cell reads fails both themes on
  `md.x > out.x + out.width - 2` (received 726, needed > 761.47: `out` read mid-transition). Genuine: it reproduces the
  failing shape (md left of out's right edge) via the trace-evidenced mechanism, committed in 53830fa61 before the fix.
  Overlap mutation (md cell moved to x=2 in the served md layout) run against the FIXED spec still fails (md.y - out.y
  = 384), so the fixed assertions still catch wrong geometry.
- Constraints: C1 honored (`settledCellBoxes` reads every requested rect in one `page.evaluate`, requires two
  consecutive identical snapshots with zero running grid-item CSSTransitions in both, bounded with a named-snapshot
  error; tolerances untouched). C2 honored (`e2e/hel1587-public-viewer-layout.spec.ts:242-247` polls for
  `w >= 1100 && w < 1440` before the width read, the content waits, the settle, the assertions and the md screenshot).
- Scope: test-only (`e2e/` + change dir). The added `maybeThrottleCpu(page)` hook is an env-gated no-op unless
  `HEL1651_CPU_THROTTLE` is set (existing HEL-1651 helper), used for the throttled determinism proof; acceptable.

### Phase 2: Code Review — PASS
Issues: none blocking.

Gates (own fresh runs, `WORKTREE_PATH`, after `cd frontend && npm ci`; changed files match neither `frontend/**` nor
`backend/**`, so the configured gate set does not trigger; ran the e2e-relevant equivalents on the touched files):
- `eslint --max-warnings=0` on both touched e2e files: exit 0.
- `prettier --check` on both e2e files and the change dir: exit 0.
- `tsc --noEmit -p e2e/tsconfig.json`: exit 0.
- Full spec `e2e/hel1587-public-viewer-layout.spec.ts`, `--workers=2 --repeat-each=20` (40 tests, both themes), lane DB
  `helio_hel1908`, empty `ANTHROPIC_API_KEY`: unthrottled 40 passed (1.3m); `HEL1651_CPU_THROTTLE=6` 40 passed (2.4m).

Code: helper is small, typed (generic key map, no `any`), the per-cell `cellBox` helper it replaces was removed (no dead
code), comments explain why rather than restate. No duplication of `settleTransitions` semantics (that helper is not
atomic across cells, as the design notes).

### Phase 3: UI Review — N/A
No trigger path changed (`frontend/**`, `ApiRoutes.scala`, `schemas/**`, `openspec/specs/**`). The e2e spec itself was
re-run end to end above.

### Overall: PASS

### Change Requests
none

### Non-blocking Suggestions
- `e2e/hel1587-public-viewer-layout.spec.ts:242-247`: the `.poll(...).toBe(true)` loses the observed width on timeout;
  returning the width and asserting the range (or adding a poll `message` naming the width) would make a future CI
  failure self-describing.
- The red does not include a run of the forced-straddle scenario through `settledCellBoxes` (showing the helper passes
  where the cell-by-cell read fails), nor a helper-with-checks-removed mutation. The probe's atomic-gap data covers the
  argument, so this is evidence polish only.
