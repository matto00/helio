## Evaluation Report — Cycle 2 (evaluation-2.md)

Reviewed HEAD `74b2c3a32cd666abe0e5f2ee9e43fad6909969cb` against base `611952caa8d5c34f363613e59bb21d1f56771cde`,
resolved live. The diff since cycle 1 is commit 74b2c3a32.

What I ran myself:
- **Static gates:** `npm run lint` (0 warnings), `npm run format:check` and `npm run typecheck` all pass.
- **`npm test`:** root 1339/1339 and frontend 12082/12082 pass. The frontend count is one more than cycle 1 because of
  the new root-fallback test.
- **Build:** `npm --prefix frontend run build` passes.
- **Mutation (g), re-run independently.** In a throwaway detached worktree at 74b2c3a32 (removed afterwards; no
  stragglers in `git worktree list`), I deleted the frames-exhausted list-root branch of `focusAfterPick`. Jest on
  `src/shared/folders`: 1 failed. The failing test is exactly "after a pick, falls back to the list root (never body)
  when no opener or header can be found". The new test genuinely guards that branch.
- **Combined Playwright run, the executor's 103-test set** (lane DB helio_hel2079, port 7511, 2 workers): both HEL-2079
  specs, the three HEL-2078 specs, both HEL-2035 specs and `hel1574-shell-rail-folders-and-phone`. Result: 103/103
  passed in 4.6 min, with no flaky tests.
- **The claimed non-reproducible failure.** The test is `hel2078-folder-header-pinned`, "connectors overview at 390 px,
  dark › folder header controls meet the 44 px touch floor".
  - It passed inside my combined run.
  - I re-ran its describe block (`-g "connectors overview at 390 px, dark"`) with `--repeat-each=5`: 15/15 passed.
  - The only change this ticket makes on that path is a `data-move-folder` attribute on the header toggle. That is not
    a layout, timing or focus change, and the test never opens the picker.
  - My judgement: an environmental timeout under combined load (one 1.0 min timeout, 0 of 21 failures in my runs), not
    a regression from this change. It is not on the lane's known-flake or NOT-flake lists. I note it here and do not
    count it against the change.

### Cycle 1 change requests
1. **Root-fallback test: resolved.** `MovePicker.test.tsx` now has a `scopeOnly` harness mode: scope marker only, no
   opener or folder markers. The test picks, advances frames, and asserts the `scope 1` region holds focus with
   `tabindex="-1"`. The old open-focus case is renamed honestly ("with no markers at all the picker still takes focus
   on open"). Mutation (g) is recorded and I reproduced it.
2. **Inline outline: resolved.** `moveFocus.ts` no longer sets `scope.style.outline`, so the root shows the normal
   `:focus-visible` ring. This matches the `toastFocusHandOff.ts` precedent and DESIGN.md's focus-visibility rule.
3. **Keyboard-only e2e: resolved.** Both specs' `chooseByKeyboard` now wait for the option to be visible and reach it
   with `tabTo` (Tab from the picker's auto-focused first option), then press Enter. `focus()` remains only on the
   starting controls (the opener, and the folder toggle or board used for setup). `tabTo` is no longer dead code. The
   Tab path passes at 1280 and 390 px.
4. **Table post-pick red evidence: resolved as recorded.** `mutations.txt` records mutation (a) against the table
   e2e: 6 of 6 failed at the post-pick `toBeFocused`, at 1280 and 390 px. I did not re-run this e2e mutation; I
   re-verified mutation (g). The record is specific and consistent with the code: without `focusAfterPick`, the
   focused option unmounts and focus falls to body.
5. **Planning artifacts: resolved.** design.md "As shipped" amends D2 (table scope through `closest("table")`, and
   `DashboardFolderGroup` passing `folder.id` with no new prop), D3 (the one-frame settle wait, with the reason), and
   D6 (no inline outline; Tab-driven e2e; mutations (g) and (a)-e2e). `files-modified.md` has a cycle 2 entry.

### Phase 1: Spec Review — PASS
- All three ACs are met through the one shared picker: focus after a move, focus after Cancel or Escape, and
  keyboard-only red-first tests on every surface.
- design.md D1 states and justifies the deviation for a collapsed destination (focus goes to the folder's header).
- tasks.md is complete. There is no scope creep, and HEL-2097's scope is untouched.
- Planning artifacts now match the code.
- `workflow-state.md` CONSTRAINTS is empty.
- Lane constraints:
  - No file was created or grown past 400 lines; the largest touched is `MovePicker.test.tsx` at about 293 lines.
  - Red evidence is committed.
  - Mutations (a)-(g) are recorded.

### Phase 2: Code Review — PASS
- The cycle 2 diff is small and correct.
- No [mechanical] violations under CONTRIBUTING.md or DESIGN.md: no inline style, no dead exports in the e2e helper, and
  no `any`.
- The tests exercise every branch of the D1 chain (opener, header, rollback, settle without stealing focus, scope
  isolation, root fallback) and the Escape, Cancel and open paths. Each named mutation turns its test red.

### Phase 3: UI Review — PASS
- All six surfaces pass pick, Escape and Cancel at 1280 px, keyboard-only with Tab-driven option selection.
- The collapsed destination is covered on all three header paths, and a failed move on one table and one side list.
- The three tables pass at 390 px.
- HEL-2078's 390 px pinned picker and header specs are green, including the 44x44 floor.
- Accessible names are unchanged; the change adds `data-*` attributes only.
- No console errors (cycle 1 manual check; the cycle 2 change is test-only plus the removal of one inline style).
- Layout is unchanged at 1440/1100/768 because there is no CSS change.

### Overall: PASS

### Non-blocking Suggestions
- `moveFocus.ts:28`: after the last-resort fallback the list root keeps `tabindex="-1"`, so a click on blank list
  space focuses the list. This is harmless and the same as the toast precedent.
- Follow-up candidate for the orchestrator, not filed: `hel2078-folder-header-pinned` "connectors overview at 390 px,
  dark" timed out once in the executor's combined run. It did not fail in 21 runs of mine. Watch for recurrence in CI
  before treating it as a flake.
