## Evaluation Report — Cycle 2 (evaluation-2.md)

Reviewed HEAD: 99cd0315cb3746885389df22e3a8d417b7bebf46. The live diff base is unchanged at 4799355b8 (origin/main).
The cycle-2 delta (cb1217968..HEAD) touches only these files:
- `frontend/src/app/App.tsx`
- the new `frontend/src/features/ask/usePanelAskState.ts` and its test
- `PanelDetailModal.mobile.css`
- `files-modified.md`

There is no backend change, so the cycle-1 backend results (ask and seam specs, leak rows, RLS) still apply.

### Phase 1: Spec Review — PASS
Issues: none. All cycle-1 Phase 1 findings still hold. The delta adds no new behaviour beyond the stable opener and the
header wrap.

### Phase 2: Code Review — PASS
Cycle-1 CR1 is resolved:
- **The opener is stable.** `usePanelAskState.ts` holds the ask state. `openPanelAsk` and `closeAsk` are both
  `useCallback(..., [])` over the stable `setAsk`. `App.tsx` uses the hook and passes `closeAsk` to `AskDrawer`.
  `App.tsx` is now 389 lines.
- **The new test proves it.** `usePanelAskState.test.tsx` renders a memoized `useOpenPanelAsk` consumer and checks that
  two unrelated shell re-renders leave its render count unchanged.
- **The red is genuine.** The executor's raw red (`evidence/red-stable-opener.txt`) shows the test failing against the
  per-render arrow function: render count expected 1, received 3. That is the right reason.

Gates, run fresh by me in WORKTREE_PATH after `npm ci` in `frontend/`. I read stdout directly, with no pipes on test
runs.
- `npm run lint`: clean.
- `npm run format:check`: clean.
- `npm run typecheck`: clean.
- Full `npm test`:
  - root: 128 suites, 1309 tests passed
  - frontend: 1132 suites, 11643 tests passed (one more suite and two more tests than cycle 1, which are the new test)
- `npm --prefix frontend run build`: succeeds.
- e2e against a KEYLESS backend (`e2e-backend.sh lane-start`, `ANTHROPIC_API_KEY` empty, lane DB `helio_hel2031`, 2
  workers):
  - the three `hel1746-ask-ui-*` specs, `hel1781-ask-shared-dashboard` and both `hel1773-viewer-grantee-dashboard-*`
    specs: 29 passed, 0 failed
  - the detail-modal regression check `hel1584-motion-surfaces-surface-matrix` (all 8 runs) plus
    `hel716-panel-detail-tall-viewport-footer`: 8 passed
- The CSS change is scoped to `.ui-modal.panel-detail-modal--view` inside the phone media block, so neither edit mode
  nor the pipeline sheets are affected. It uses only the `--space-2` token.
- File length: nothing created or grown is past ~400 lines.

### Phase 3: UI Review — PASS
I checked this in the running app through the shared MCP browser on port 7463, at 390 px in both themes. Before each
result I confirmed no stray dialog was open and the page was on port 7463.
- **Long title** ("Quarterly revenue by region across all sales channels"):
  - The header wraps. The title spans the full row (350 px wide, two lines), and the actions move to a trailing second
    row: provenance, "Ask about this panel", Edit, Close.
  - Nothing overflows (`scrollWidth <= clientWidth`), and the header is 111 px tall.
  - The 44 px hit areas on the second row start at the title's bottom edge and do not overlap it.
  - The ask sheet still stacks over the modal. Escape closes only the sheet, and focus returns to "Ask about this
    panel".
- **Short title** ("Total"): one row, header 61 px, the same layout as cycle 1.
- **Focus ring:** the orange ring on the modal title in two screenshots is the pre-existing `Modal` title focus
  (`h2.ui-modal__title`, `tabindex=-1`), shown when the browser treats the last input as keyboard. This change did not
  cause it.
- **Evidence**, persisted under
  `/home/matt/Development/helio/.concertino/runs/HEL-2031/evidence/.concertino/scratch/HEL-2031/`:
  - `eval2-phone-dark-long-title.png`
  - `eval2-phone-dark-short-title.png`
  - `eval2-phone-light-long-title.png`
  - `eval2-phone-light-short-title.png`
- **Cycle-1 desktop and phone items** (⋮ order, focus return to the panel's trigger, phone stacking, `e` confinement,
  toolbar has no ask) are re-covered by the e2e run above, which passed.

### Overall: PASS

### Non-blocking Suggestions
- In `usePanelAskState.test.tsx`, the test named "opens for the requested panel and closes keeping the panel" asserts
  only the open. Either assert `closeAsk` (open becomes false while `panelId` is kept) or rename the test.
- The cycle-1 suggestions still stand:
  - A leak-row variant seeded with an Output panel would let the leak table catch a dropped dashboard gate.
  - Save raw red output, not a summary.

Housekeeping: I stopped the servers I started with `stop-servers.sh`, and no process tied to the worktree remains. I
deleted my throwaway user by exact id with `buildUserDeleteSql`, set the browser theme back to dark, and left it on
about:blank. `git status` shows only the untracked evaluation reports.
