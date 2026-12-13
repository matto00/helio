## Skeptic Report — final gate (round 1, skeptic-final-1.md)

Reviewed HEAD `af78ceab22eb155bbd6b40c816729fe8a315bcca` (merge of origin/main). The review base was resolved live with
`resolve-review-base.sh`: `db6bf22f6` (HEL-2099 on main). Lane DB `helio_hel2097`, dev 7529 and backend 10436, servers
started with `start-servers.sh` (`assert-phase servers` PASS) and stopped with `stop-servers.sh`.

### What I verified (with evidence)

- **Spawn guard.** `assert-cwd.sh` returned `READY ambient=/home/matt/Development/helio branch=bug/move-picker-near-trigger/HEL-2097`.
- **e2e at the merged HEAD, 2 workers, nice 19, lane DB.** I ran these myself:
  - Batch 1: `hel2097-move-picker-{sheet,hit-areas,desktop}`, all six `hel2078-*` files and both `hel2079-*` files.
    Result: **123 passed** (5.3 m).
  - Batch 2: `hel1605-row-delete-confirm`, both `hel2035-*` files, all six `state-surface-contrast-guard-*` files
    (including HEL-2099's `hovered-ancestor`) and `hel1574-shell-rail-rail-and-list`. Result: **79 passed** (6.3 m).
  - The teardown deleted every recorded throwaway user.
- **AC 1 (phone placement).** At 390 px `MovePicker` renders `<BottomSheet fit title="Move <name> to">`
  (`MovePicker.tsx:156-171`). In the running app I saw it on all three tables:
  - sources: "Move Quarterly revenue reconciliation export for the finance team to", a long title that wraps inside the
    sheet;
  - pipelines: "Move Ops pipeline to";
  - connectors: "Move Github conn to".
  
  The sheet's top is at 436 px, its bottom at 844 = innerHeight, and its height is 408 px, below the viewport. Rows are
  44 px. D0 holds: no list surface reaches 390 px, which the passing hel2097 D0 test confirms.
- **AC 2 (desktop unchanged).** `hel2097-move-picker-desktop` (6 tests, light and dark) passed against the recorded
  baseline rects on all six surfaces. At 1280 px, connectors dark, I saw the in-place chip row under the row and no
  dialog: `skeptic-connectors-inplace-dark-1280.png`.
- **AC 3 (red first).** `red-run.txt` was committed in `198f7e1e6`, before the implementation in `ecaba4fd8`.
  `green-run.txt` records mutations M1-M5, D6 and D7.
- **C15 (first-option focus).** The sheet's first-option focus runs in a passive effect (`MovePicker.tsx:91-94`).
  Mutation M1 moved it to a layout effect: `toBeFocused` failed on connectors ("Received: inactive") and passed again
  with the fix. The green half is in my run (the "is a sheet" and "every close path" tests passed). In the live app,
  `document.activeElement` was "Raw" right after the sheet opened.
- **Owner item 1 (hit areas).** `FolderedTableBodies.css:41-78` now has a 44x44 `::after` expander and a tiling gap,
  with `:not(.move-picker__group--sheet)` on every selector. The hit-areas e2e passed (3 tests). `FolderedTablePicker.css.test.ts` guards the CSS.
- **Owner item 2 (deep-link count).** `hel2078-deeplink-pipelines-list.spec.ts:57,111` uses `toHaveLength(1)`. It
  passed at both widths in my run. Its red is the cycle-2 double-fetch mutation.
- **Owner item 3 (no-folder geometry).** The no-folder check in `hel2078-overview-widths.spec.ts` passed in my run. The
  D7 mutations are recorded. `hel1605-row-delete-confirm` (the CI regression) passed.
- **HEL-2079 focus.** Both hel2079 files passed. The close-path e2e covers Escape, Cancel, X, backdrop and swipe, under
  both Full and Off motion. The ordering is the effect keyed on `sheetOpen`; M2 is the red for it.
- **BottomSheet API.** `fit` and `closeRef` are additive and off by default (`BottomSheet.tsx`). `closeRef` routes
  through `requestClose`, so the veto and the animated exit are kept. The three other consumers (RefinementDialog,
  MobileStepSheet, AskDrawer) pass neither prop, so nothing changes for them. The `fit` CSS keeps the same
  `max-height`. DESIGN.md §10 documents the signature, `fit`, `closeRef`, the guards and the new consumer.
- **File lengths.** Every code file created or grown is under 400 lines:
  - MovePicker.tsx 172
  - sheet spec 231
  - desktop spec 103
  - hit-areas spec 79
  - support helper 132
  - overview-widths 201
- **Visual judgment at 390 px.** I seeded a throwaway user `3eb32e32-…` in the shared MCP browser on 7529 and deleted
  it afterwards by exact id and email with `buildUserDeleteSql` (0 rows remain). I took screenshots of the sources
  sheet in light and dark, the pipelines sheet in light and the connectors sheet in dark. I also measured hover states
  in the running app (`(hover: hover)` matched). **Two defects, each reproduced on two tables:**
  1. **Option hover is invisible in light theme.** In light, the sheet surface is `rgb(253,252,250)` (`--app-surface`).
     A hovered option paints `rgb(255,255,255)` (`--app-surface-strong`, from the base
     `.dashboard-list__move-option:hover` in `DashboardList.folders.css:195`). The measured ratio is **1.025**: on
     sources ("Finance") and again on pipelines ("Q1"). DESIGN.md §3's HEL-866 table, marked [mechanical], says a state
     on an `--app-surface` backdrop uses `--app-surface-soft` in light and `--app-surface-strong` in dark. In dark the
     hover is visible: `rgb(38,35,32)` on `rgb(26,24,22)`. Before this change the options never sat on this backdrop.
     The sheet introduced it. No contrast guard covers the sheet, so every guard spec passes anyway.
     Ref: `/home/matt/Development/helio/.concertino/runs/HEL-2097/evidence/.concertino/scratch/HEL-2097/skeptic-sources-sheet-light-390-finance-hover.png`
  2. **Cancel has no hover state at all, in either theme.** `MovePicker.css:350-373` sets `border`, `background` and
     `color` on `.move-picker-sheet .move-picker__group--sheet .dashboard-list__delete-cancel-btn` at specificity
     (0,3,0). That beats the base `.dashboard-list__delete-cancel-btn:hover` at (0,2,0), which sets `--app-border-strong`
     and full text (`DashboardList.rows.css:113`). Measured while hovered:
     - dark: background transparent, colour `rgb(170,164,156)` (muted), border `rgba(242,239,233,0.09)`, all identical
       to rest;
     - light: background transparent, colour `#645e56`, border `rgba(33,29,25,0.11)` (subtle, not strong).
     
     At rest the row matches DESIGN.md §5's Secondary recipe (transparent, hairline, muted text), but §5 requires the
     Secondary hover (`--app-border-strong` + `--app-surface-soft` + full text). The in-place Cancel at desktop still
     has its hover, so the sheet regresses it.
     
     The evaluator's cohesion question is worse than a matter of taste. At rest, muted Cancel text in an identical
     bordered row reads almost the same as the disabled "Unfiled" row directly above it (opacity 0.5). With no hover
     either, nothing marks Cancel as live. Ref:
     `/home/matt/Development/helio/.concertino/runs/HEL-2097/evidence/.concertino/scratch/HEL-2097/skeptic-sources-sheet-dark-390-cancel-hover.png`
  
  Apart from these two defects, the sheet looks right. It uses the shared BottomSheet with the grab handle, the X and
  the opaque surface, so it matches the other §10 consumers. Its rows use tokens only and the 44 px picker-row idiom,
  and the title wraps. The three tables look the same. Other refs:
  - `.../skeptic-sources-sheet-dark-390.png`
  - `.../skeptic-pipelines-sheet-light-390.png`
  - `.../skeptic-connectors-sheet-dark-390.png`
  - `.../skeptic-connectors-inplace-dark-1280.png`
  
  All are under `/home/matt/Development/helio/.concertino/runs/HEL-2097/evidence/.concertino/scratch/HEL-2097/`.
  
  No measurement here depends on mtime ordering. Every value is a computed style read in the live app, and each was
  measured twice.

### Verdict: REFUTE

### Change Requests

1. **Visible option hover in the sheet, both themes** (`frontend/src/shared/folders/MovePicker.css`). Inside
   `@media (hover: hover)`, give `.move-picker-sheet .move-picker__group--sheet .dashboard-list__move-option:hover:not(:disabled)`
   the DESIGN.md §3 rung for an `--app-surface` backdrop:
   - `--app-surface-soft` in light;
   - `--app-surface-strong` in dark, through a `:root[data-theme="dark"]` override (or whichever rung measures
     visibly).
   
   The in-place picker stays as it is. Prove it in a real browser at 390 px in both themes: the hovered option's
   background against the sheet's background must reach the guard's threshold, red against the current CSS (1.025 in
   light). Either add the sheet to the state-surface contrast guard's narrow-390 coverage or add an assertion to
   `hel2097-move-picker-sheet.spec.ts`.
2. **Give the sheet's Cancel the §5 Secondary hover** (`MovePicker.css`). Under `@media (hover: hover)`, add
   `--app-border-strong`, a visible soft fill (the same rung as CR 1) and `--app-text`. Today the sheet rule at
   (0,3,0) masks the base hover. Prove it red-then-green with a computed-style check on the hovered Cancel in the same
   390 px spec, in both themes.
3. **Make Cancel distinguishable from a disabled option at rest.** Today, muted text in a bordered row looks the same
   as the 0.5-opacity "Unfiled" row. Use a recipe a reviewer can tell apart, for example:
   - separate Cancel from the destination list (a `--space-*` gap or divider above it);
   - or use the §5 Ghost recipe (borderless) or full-contrast text.
   
   Show the result in 390 px light and dark screenshots.

### Non-blocking notes

- The known edge stays acceptable: crossing 768 px with the picker open puts focus on the sheet title. It is recorded
  in design.md.
- `evaluation-2.md` is untracked in the worktree (`git status`). The orchestrator should commit it with the next cycle.
