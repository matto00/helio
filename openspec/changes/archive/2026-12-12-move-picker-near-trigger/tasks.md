## Standing Constraints

- [C15] Sheet-mode first-option focus is proven red-then-green in e2e (jsdom cannot prove it); a jest case may not be cited as that proof.

## 1. Red first (running app, both themes, 390 and 1280 px)

- [x] 1.1 Start servers on the lane DB; confirm which of the six picker surfaces (dashboards list, sources and pipelines side lists, sources, pipelines and connectors tables) can open the picker at 390 px (design D0 expects only the three tables); record each reachable surface's picker and trigger geometry, whether a dialog opens and whether the item is named, light and dark, 390 and 1280 (screenshots + numbers in `red-probe.md`), and the 1280 px picker-vs-row baseline on all six surfaces.
- [x] 1.2 Write the new jest cases (sheet mode renders a dialog named "Move <name> to"; desktop renders no dialog; dashboards label) and `e2e/hel2097-move-picker-sheet.spec.ts` (D8 incl. D5a; all five close paths — Escape (also from the header X), Cancel, X, backdrop tap, swipe-down — on connectors under Full motion plus one under Off; post-move focus), the D6 deep-link assertion and the D7 no-folder geometry checks; run full spec files against the unchanged code and commit the red output as `.txt` in the change dir before any implementation.

## 2. Implementation

- [x] 2.0 `BottomSheet`: additive default-off content-height option (+ CSS-text test), and, if needed, an additive way to request its animated close from content (D2, D3); other consumers unchanged.
- [x] 2.1 `MovePicker`: add required `itemName`; at `useIsPhoneShell()` render the group inside `BottomSheet` titled "Move <name> to" (D2), keeping today's markup above phone width.
- [x] 2.2 Focus (D3): sheet-mode first-option focus in a passive effect after `showModal()` (not `autoFocus`); record the red e2e against the layout-effect-only mutation. Every close path (Escape, Cancel, X, backdrop, swipe) and a pick record the first outcome; `onClosed` sets MovePicker's own sheet `open` false, and a passive effect keyed on that closed state calls `onCancel`/`onPick` and starts the HEL-2079 focus chains (scope captured before the close); record the red of the "rAF from `onClosed`" mutation on connectors under Full; no `titleKey`.
- [x] 2.3 Pass `itemName` from the three JSX call sites (`FolderedTableBodies`, `ResourceContextList`, `DashboardListRow`); dashboards also passes `label="Move <name> to folder"` (D4).
- [x] 2.4 Sheet styles in `MovePicker.css` (bottom-anchored, tokens only, full-width 44 px rows); no empty extra-row band under the item's row in sheet mode (D2).
- [x] 2.5 Hit areas (D5, table picker only, selectors under `.folder-table__pin .dashboard-list__move`): replace D11 painted boxes with a sized `::after` expander plus tiling gap under the touch gate (centred 44x44, no strip) if the per-table bisection on BOTH axes at 1024 px coarse, with a short "Q1" option, keeps >= 44 px; otherwise keep D11 and record the measurement in design.md.
- [x] 2.6 Exclude the sheet from every compact touch rule (D5a); mutation removing the exclusion turns the D5a check red.
- [x] 2.7 Update DESIGN.md §10 for the `BottomSheet` change (D6a): signature, content-height guidance, request-close mechanism if added, guard, consumers list.

## 3. Verification

- [x] 3.1 Green: jest (`MovePicker`, `moveFocus`, call-site tests), the new hel2097 spec, all `hel2078-*` and `hel2079-*` specs, `hel1605-row-delete-confirm`, `hel2035-*`; mutations for D3 (open focus; rAF-from-`onClosed`), D5 (expander removed; gap removed on the "Q1" x-axis), D5a, D6 and D7 (drop `--foldered` from the 640 px rule) recorded.
- [x] 3.2 Running-app check after the fix: every reachable surface, light and dark, 390 and 1280 px, screenshots; desktop geometry equals the red baseline.
- [x] 3.3 Lint, typecheck, format; no file created or grown past ~400 lines.
