## Evaluation Report — Cycle 1 (evaluation-1.md)

Reviewed HEAD `d46c0a51587e4f80d9b67d2b6253ce85ee3965ab` against base `611952caa8d5c34f363613e59bb21d1f56771cde`
(resolved live with resolve-review-base.sh).

Gates I ran myself in the worktree (no CLEAN_WORKTREE):
- `npm run lint`: pass, 0 warnings
- `npm run format:check`: pass
- `npm run typecheck`: pass
- `npm test` (root and frontend jest): 130/130 suites with 1339 tests, and 1185/1185 suites with 12081 tests, all pass
- `npm --prefix frontend run build`: pass
- Playwright (lane DB helio_hel2079, DEV_PORT 7511, 2 workers): `hel2079-move-focus-tables` + `hel2079-move-focus-lists`
  32/32 pass. `hel2078-move-picker-pinned`, `hel2078-folder-header-pinned`, `hel2078-desktop-unchanged`,
  `hel2035-resource-folders`, `hel2035-resource-folders-layout`, `hel1574-shell-rail-folders-and-phone`: 71/71 pass.
  HEL-2078's 390 px picker specs are green.
- A manual keyboard check in the browser on /sources at 1280 px used real Tab navigation, not `focus()`: focus the
  "Move Spare source" button, press Enter, then Tab and Enter on "Finance". Focus landed on "Move Spare source" inside
  the "Folder Finance" rowgroup. No console errors. The evaluator's throwaway user was then deleted by exact id.

### Phase 1: Spec Review — FAIL
- AC coverage: pick, Cancel and Escape focus are implemented in the shared picker. The six surfaces only add `data-*`
  markers, so "one fix in the shared picker" holds. design.md D1 explains the deliberate deviation for a collapsed
  destination (the header toggle instead of the opener). PASS.
- Screen-reader naming: the diff changes no `aria-label`, accessible text or role. The only new attributes are
  `data-move-opener`, `data-move-scope` and `data-move-folder`. PASS.
- Scope: no creep. HEL-2097's placement and naming are untouched. PASS.
- Planning artifacts do not match the implementation. See Change Request 5.
- CONSTRAINTS: empty. Lane constraints (file size, red first): no file was created or grown past 400 lines. The largest
  touched file is `ResourceContextList.tsx`, 326 lines (it was 323).

### Phase 2: Code Review — FAIL
The executor's deviations, judged one by one:
1. Tables scope through `closest("table")` (`moveFocus.ts:13`). Acceptable. `FolderedTableBodies` renders only
   `<tbody>`s, so there is no table element to mark. The data-scope lookup runs first, and no table sits inside a
   `data-move-scope` list. The table e2e at 1280 and 390 px proves it works. design.md still says "the table element"
   gets `data-move-scope` (Change Request 5).
2. `DashboardFolderGroup` forwards `moveFolderId={folder.id}` itself instead of taking a new prop. Acceptable and
   simpler. Mutation (f) shows the dashboards collapsed-folder e2e goes red without it.
3. One animation frame after the move settles before re-resolving (`moveFocus.ts:75`). Acceptable: the rollback
   render has to land first. Jest covers it in both failed-move tests.
4. The last-resort root focus sets `tabindex=-1` and `outline:none`. The tabindex part matches the
   `toastFocusHandOff.ts:37` precedent. The `outline` part is a defect (Change Request 2).
5. e2e opens through `focus()` + Enter on the opener, but options and Cancel are also activated through `focus()` +
   Enter. That is a weaker contract than design D6 ("`focus()` on the starting control only"; "Cancel (Tab to it,
   Enter)"). The `tabTo` helper written for this is never called (Change Request 3). My manual check shows real Tab
   navigation works, so the fix only touches the tests.
6. No e2e for Escape in dashboards layout-edit mode. Acceptable. `useLayoutEditEscape` (a document listener) returns
   early on `event.defaultPrevented`. MovePicker calls `preventDefault()` and `stopPropagation()`, and the jest Escape
   test asserts `preventDefault` (`fireEvent` returns false) and no bubbling.

Findings:
- **Inline style on a DOM node.** `frontend/src/shared/folders/moveFocus.ts:29` sets
  `scope.style.outline = "none"`. DESIGN.md §1 **[mechanical]** allows inline styles only for genuinely dynamic values.
  The style also permanently hides the focus indicator of the list root it just focused. That goes against DESIGN.md
  §8 ("must always be able to see where focus is"; `outline: none` is a defect when nothing replaces it). design.md
  D6 allowed suppression only if the ring was shown to break DESIGN.md, and no such evidence is recorded.
- **A misnamed test leaves a branch untested.** `MovePicker.test.tsx:271-279`, "falls back to the list root (never
  body) when no opener or header can be found", renders with no markers, opens the picker, and only asserts focus is
  not on body. That is the open-focus behaviour. It never cancels or picks, and its own comment says "Cancel must
  still not leave focus on body", which it does not test. With no markers `scopeOf` returns null, so no fallback runs
  at all. The after-pick root fallback (`moveFocus.ts:65-68`, the frames-exhausted branch) is exercised by no test:
  deleting it keeps every jest and e2e test green. Only `focusOpenerOrRoot`'s root branch is covered
  (`moveFocus.test.ts`).
- **Dead code.** `e2e/support/moveFocus.ts:36-43`: `tabTo` is exported and called nowhere (grep across `e2e/`).
- **Red evidence gap.** In every table pick test (`hel2079-move-focus-tables.spec.ts:91-106`) the open-focus assertion
  fails before the post-pick assertion runs, as `red-run-e2e.txt` says openly. Mutation (a) was run against jest only
  (`mutations.txt`). So the table post-pick `toBeFocused` assertion, which is the only proof of the `closest("table")`
  scope path after a pick, has never been shown to fail. Lane C12 requires red first with mutations.
- The red-run claims are otherwise honest. `probe.md` says plainly that Playwright's "inactive" does not prove `body`.
  The 32-failure count matches the spec inventory (17 table tests + 15 list tests). The mutations map to their named
  branches (a)-(f) as recorded. The (b) wording "findOpener searches document" matches the scope-isolation tests that
  went red.
- Otherwise clean: no `any`, the selectors are escaped with `CSS.escape`, the promise has no rejection path (both
  `move` and `handleMove` resolve on failure, per design D3), and the code is small and readable.

### Phase 3: UI Review — PASS
- Happy path, collapsed destination, failed move (inline error shown, focus on the original opener), Cancel and
  Escape: all green on all six surfaces at 1280 px, and the three tables at 390 px.
- HEL-2078's 390 px pinned picker and header specs are green, and the 44x44 floor measurements are unchanged.
- No console errors in the manual flow. The change adds only attributes and focus calls, with no layout or CSS change,
  so it cannot change layout at 1440/1100/768. Those widths were not run separately.
- Accessible names are unchanged (Phase 1).

### Overall: FAIL

### Change Requests
1. `frontend/src/shared/folders/MovePicker.test.tsx:271-279`: rewrite the misnamed test so it exercises the after-pick
   last resort. Keep `data-move-scope` on the section, drop the opener and folder markers, pick "Finance", run
   `frames()`, and assert `document.activeElement` is the scope `<section>` (with `tabindex="-1"`), not body. Then
   show it goes red when the frames-exhausted branch at `moveFocus.ts:65-68` is removed, and record that in
   `mutations.txt` as an extra mutation (g). If you want to keep a "no markers at all" case, give it an honest name
   (focus on open) or delete it, because the open-focus test already covers that.
2. `frontend/src/shared/folders/moveFocus.ts:29`: delete `scope.style.outline = "none"`. The last-resort focus should
   show the normal `:focus-visible` ring, as the `toastFocusHandOff.ts` precedent does. If a ring around the whole
   list is judged wrong in either theme, use a CSS class rule in the folder list stylesheet (no inline style), record
   the reason in design.md, and keep focus visible in some way.
3. `e2e/hel2079-move-focus-{tables,lists}.spec.ts` `chooseByKeyboard`: reach options and Cancel with the keyboard from
   the picker's auto-focused first option, using the existing `tabTo(page, name)` helper (Tab), instead of
   `locator.focus()`. Then `focus()` is used only on the starting control, as D6 states, and `tabTo` is no longer dead
   code. If you keep `focus()`, delete `tabTo` and record in design.md D6 why option-level `focus()` still counts as
   keyboard-only.
4. Run mutation (a) (MovePicker.pick does not call `focusAfterPick`) against
   `e2e/hel2079-move-focus-tables.spec.ts -g "a pick leaves focus"` at both widths. Record in `mutations.txt` that the
   table post-pick `toBeFocused` assertion goes red, so the table scope path has real red evidence.
5. Planning artifacts: update design.md to match what shipped. In D2, the tables are scoped by their enclosing
   `<table>` through `closest("table")`, not a `data-move-scope` marker, and `DashboardFolderGroup` passes
   `moveFolderId={folder.id}` itself, with no new prop. In D3, the settle re-run waits one frame. In D6, add the outline
   outcome of CR 2, and the `focus()` decision if CR 3 keeps it. Update the `files-modified.md` entry if anything
   changes.

### Non-blocking Suggestions
- `moveFocus.ts:28`: the scope keeps `tabindex="-1"` after the fallback, so a mouse click on blank list space will focus
  the list. That is harmless (it is not in the tab order), but you could remove the attribute on `blur` if it ever
  matters.
- Note for HEL-2097 (already in probe.md): the dashboards picker still has the generic "Move to" group name.
