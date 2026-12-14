## Standing Constraints

- [C1] Measure before any CSS change; a decision the measurement overturns is recorded in measurements.md with its DESIGN.md citation, never patched with a magic offset.
- [C2] The Unfiled fix is scoped to the overview tables (under .folder-table__pin); the dashboards side list and the phone sheet are not changed.

## 1. Frontend

- [x] 1.1 Measure on unchanged code (three tables; 1280/390; light/dark; Comfortable/Compact): folder header row, pin, toggle, actions trigger, Unfiled header row and static title, first item row; record "before" in `measurements.md` with the box that sets the Unfiled header's height
- [x] 1.2 Confirm design Decisions 2 and 3 against the measurements; record each decision and its DESIGN.md basis in `measurements.md`
- [x] 1.3 Under the touch gate, set the HEADER pin's vertical padding to 0 in `FolderedTableBodies.css` (selector `.folder-table__header-row .folder-table__pin`, never bare `.folder-table__pin`; extra-row insets unchanged); re-measure
- [x] 1.4 Give the overview Unfiled header the folder header's height (scoped rule, measured cause); re-measure
- [x] 1.5 Record "after" measurements in `measurements.md` (all combos, plus one rename/delete header state at 390 px)

## 2. Tests

- [x] 2.1 Extend `e2e/hel2107-folder-header-heights.spec.ts` (390 header = 44, toggle >= 44, 1280 header baselines, Unfiled = folder); run it red on unchanged CSS and commit the red run as `.txt` before task 1.3
- [x] 2.2 Mutation checks (gate rule removed; rule ungated; selector unscoped to bare `.folder-table__pin`; Unfiled rule removed), each alone; record in `measurements.md`
- [x] 2.2a Add the extra-row guard: a `FolderedTableBodies.css.test.ts` assertion that the gated rule does not match `.folder-table__pin--extra` (and that `findRuleBody` still returns the base rule), plus a 390 px e2e inset check on one extra row against its pre-change value
- [x] 2.3 Update any CSS unit test or neighbour geometry spec that pinned the old 390 px header, with a HEL-2127 comment
- [x] 2.4 Run the extended spec and the neighbour geometry specs (design Risks list) full files green
- [x] 2.5 Run lint, typecheck, format check, check:tokens and the frontend jest suite green
