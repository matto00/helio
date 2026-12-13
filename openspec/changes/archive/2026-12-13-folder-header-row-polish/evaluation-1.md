## Evaluation Report — Cycle 1 (evaluation-1.md)

Reviewed HEAD 02178edd6cdb14132b9cff5f43ce30ff80a58f05 (base 138367ac5, resolved live). Commits d48cbfda0 (guard +
red run) and 02178edd6 (fix).

### Phase 1: Spec Review — FAIL

- AC1 (one header height, 3 tables, 1280/390, both themes, both densities): met. Fresh measurements on the final code
  match measurements.md exactly: 1280 Comfortable 45/44.5/44.5, Compact 37/36.5/36.5; 390 Comfortable 61/60.5/60.5,
  Compact 53/52.5/52.5 (sources/pipelines/connectors), light and dark identical. Item rows match the main baseline.
- AC2 (Unfiled title in line): met. Light and dark: rows left 13/13, height 44/44, chevron 26 / Unfiled text 26;
  folder-count right edges also align now (364/364).
- AC3 (before/after measured in the running app and recorded): met, red run committed before the fix.
- Constraint C1 (headers follow `--density-row-pad-y`): honored (`FolderedTableBodies.css:24`).
- Scope: CSS + one guard + one baseline update in `hel2078-desktop-unchanged` (the design's named risk); no creep.
- Issues (planning/evidence artifacts do not reflect the final implementation):
  1. `measurements.md` "Mutation checks", first bullet, is not an honest record of the final code. It says restoring
     the sources `--folder-pin-pad-y: var(--density-row-pad-y)` override makes the four Comfortable tests fail with
     `pipelines=36.5`. On the final code nothing reads `--folder-pin-pad-y` (grep of `frontend/src` and `e2e`: only the
     comment and the jest `not.toMatch`), so that mutation is a no-op and the guard stays green. Even against the
     intermediate rule `var(--folder-pin-pad-y, var(--density-row-pad-y))` it would leave pipelines at density
     (44.5), not 36.5. A pipelines header of 36.5 only occurs with main's `var(--space-1)` default, so the quoted output
     came from a different mutation (effectively main's CSS) than the one described.
  2. `design.md` Decision 2 still says the shared default becomes `var(--folder-pin-pad-y, var(--density-row-pad-y))`
     (an override hook kept); the implementation is `var(--density-row-pad-y)` with the hook removed. The
     `measurements.md` "Cause" line also still quotes the pre-fix rule without saying so.
  3. `measurements.md` "Side effects" says the neighbour full files passed after the fix; per the executor's own handoff
     they were last run before the final pin simplification. They do pass on the final code (my run below), but the
     record should name the commit it was run on.

### Phase 2: Code Review — FAIL

Gates (run by me in WORKTREE_PATH on 02178edd6, after `cd frontend && nice -n 19 npm ci`):
- `npm run lint`: exit 0. `npm run format:check`: exit 0. `npm run typecheck`: exit 0.
- `npm test` (lane DB exported): root 133 suites / 1373 tests passed; frontend 1195 suites / 12179 tests passed.
- `npm --prefix frontend run build`: exit 0.
- Playwright, 2 workers, lane DB, dev 7539: `hel2107-folder-header-heights`, `hel2078-overview-widths`,
  `hel2106-empty-folder-width`, `hel2078-folder-header-pinned`, `hel2078-phone-sheet-folders`,
  `hel2035-resource-folders-layout`, `hel2078-move-picker-pinned`, `hel2078-desktop-unchanged`: 85 passed, 0 failed,
  0 flaky (6.5 min). Log: `/home/matt/Development/helio/.concertino/scratch/HEL-2107/eval1-e2e.txt`.

The CSS change is minimal, token-only, and correct; the Unfiled fix matches the toggle's box model rather than a
magic offset. Issues:
1. Dead code in the guard, `e2e/hel2107-folder-header-heights.spec.ts:38,41`: `const other = await seedSource(...)`
   followed by `void other;`. The value is never used; await the call without binding it (as line 151 already does).
2. Dead selector branch, `e2e/hel2107-folder-header-heights.spec.ts:64`: `main tbody.folder-table__body` matches
   nothing (no element has that class; `FolderedTableBodies.tsx` labels folder bodies `aria-label="Folder <name>"`),
   and the measurement at line 70 uses only the aria-label selector. Use the same single selector in both places.
3. Guard sensitivity, stated for honesty (not itself a defect): on the final code the e2e guard catches a
   table-specific vertical padding diverging (proved by the red run on main) and the Unfiled border removal; it cannot
   catch a uniform change of the shared pin padding (e.g. back to `--space-1` on all three), which only the jest CSS
   test pins. measurements.md says this for the rejected alternative; it should say it plainly once the first bullet
   is corrected (Change Request 1).

### Phase 3: UI Review — PASS

Running app on 7539 (lane DB, own throwaway user, deleted afterwards by exact id). Port 7539 and no open dialog
confirmed before every measurement.
- 1280 light: sources, pipelines, connectors; 1280 dark: pipelines. 390 dark: all three tables; phone sheet at 390 in
  light and dark. Headers read as one row type across the three tables; the pipelines/connectors headers gaining 4 px
  per side in Comfortable matches the sources table and the density standard. No layout breakage, no horizontal
  document overflow at 390, HEL-2106's 840 px sources phone table unchanged (guarded by hel2106/hel2078 specs, green).
- No console errors across the session.
- Screenshots (scratch, not load-bearing for any claim above beyond appearance):
  `/home/matt/Development/helio/.concertino/scratch/HEL-2107/eval1-{sources,pipelines,connectors}-1280-light.png`,
  `eval1-pipelines-1280-dark.png`, `eval1-{sources,pipelines,connectors}-390-dark.png`,
  `eval1-sheet-390-{light,dark}.png`. The height claims rest on `getBoundingClientRect` numbers, not on screenshots.

### Overall: FAIL

### Change Requests

1. `openspec/changes/folder-header-row-polish/measurements.md`, "Mutation checks": replace the first bullet with a
   mutation that actually exercises the final code, run it, and quote its real output. For example: restore main's
   pin rule (`padding: var(--folder-pin-pad-y, var(--space-1)) ...` plus the sources `--folder-pin-pad-y` override) and
   record the four Comfortable failures; or add a pipelines-only vertical padding to `.folder-table__pin` and record the
   failure. State that restoring the sources override alone is now a no-op (nothing reads `--folder-pin-pad-y`), and
   that a uniform shared-padding change is caught only by `FolderedTableBodies.css.test.ts`.
2. `openspec/changes/folder-header-row-polish/design.md` Decision 2 and `measurements.md` "Cause"/"Decision": say the
   final rule is `padding: var(--density-row-pad-y) var(--folder-pin-pad-x, var(--space-3))` with the
   `--folder-pin-pad-y` hook removed (and why), and mark the quoted `var(--folder-pin-pad-y, var(--space-1))` as the
   pre-fix rule.
3. `measurements.md` "Side effects": name the commit the neighbour specs were run on (they pass on 02178edd6: 85/85 in
   this evaluation, including `hel2078-desktop-unchanged`).
4. `e2e/hel2107-folder-header-heights.spec.ts:38,41`: drop the unused `other` binding and `void other;`.
5. `e2e/hel2107-folder-header-heights.spec.ts:64`: drop the non-matching `main tbody.folder-table__body` alternative so
   the visibility wait and the measurement use the same selector.

### Non-blocking Suggestions

- Within each table the Unfiled group header is 2 px shorter than a folder header at 1280 (43 vs 45 sources, 42.5 vs
  44.5 pipelines/connectors), because it has no 28 px actions trigger. It is the same on all three tables and on main;
  out of this ticket's AC, noted only so it is not mistaken for a regression later.
- The lane DB holds no leftover `hel2107-*` / `@example.test` users as of this evaluation (count 0).
