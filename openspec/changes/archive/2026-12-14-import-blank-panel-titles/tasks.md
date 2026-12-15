## Standing Constraints

- [C1] Red first: tasks 3.1 and 3.2 are written, run red on unchanged code, and the raw runner output is committed as
  `.txt` evidence BEFORE any 1.x or 2.x implementation edit.
  (Met for the red run and its evidence; the pre-commit hook refused a red-only commit, see `evidence/red-commit-refused.txt`.)

### Backend

- [x] 1.1 Normalize each imported panel title once with `RequestValidation.normalizePanelTitle` (design D1)
- [x] 1.2 Use the normalized title at both `DashboardSnapshotImport` (validation build) and the repository write
- [x] 1.3 Panel duplicate computes its copy base from the normalized title (design D5)
- [x] 1.4 Patch-set update inverses (`PatchSetApplyRollback:329`, `PatchSetUndoInverse:65`) normalize the prior title
  (design D6)

### Frontend

- [x] 2.1 Add `features/panels/panelDisplayTitle.ts` with `UNTITLED_PANEL_TITLE` and `panelDisplayTitle` (design D3)
- [x] 2.2 Switch every display site listed in design D4 to the helper; editable inputs keep the raw value
- [x] 2.3 Move the `GroupStep` and `GroupEditor` "Untitled panel" literals onto the helper
- [x] 2.4 Re-run the D4 grep; record any extra site found (and its handling) in design.md Planner Notes

### Tests

- [x] 3.1 Backend spec: import a snapshot with titles `""`, `"   "` and `"  Revenue  "`; assert stored/listed titles
  `"Untitled Panel"`, `"Untitled Panel"`, `"Revenue"` (red on current code)
- [x] 3.2 Jest: render a grid panel card with title `"  "`; assert actions button named `"Untitled panel panel
  actions"` and heading `"Untitled panel"`; also render a group member list (`GroupRenderer`) with a blank member
  title and assert `"Untitled panel"` (red on current code)
- [x] 3.3 Jest unit test for `panelDisplayTitle` (null, undefined, blank, padded, normal)
- [x] 3.4 Mutation check: revert 1.1, 1.3, each 1.4 site separately, and 2.2, one at a time; the matching test goes
  red each time; record in evidence
- [x] 3.5 Backend specs, each red-first on current code (seed the stored blank via SQL or the repository):
  (a) duplicate a stored-blank panel -> `"Untitled Panel (copy)"`, and a stored `" (copy)"` panel ->
  `"Untitled Panel (copy)"` (3.4 also applies the normalize-first ordering mutation and shows this case red); (b) undo a patch set that updated a stored-blank
  panel succeeds; (c) a patch-set apply whose later edit fails rolls back an earlier update of a stored-blank panel
  (reuse `PatchSetApplyServiceSpec`'s rollback-failure setup)
- [x] 3.6 Run the affected backend spec files and frontend jest files in full, plus lint, typecheck, format
