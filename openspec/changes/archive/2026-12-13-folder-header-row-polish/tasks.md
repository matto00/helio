## Standing Constraints

- [C1] Folder header rows follow --density-row-pad-y (DESIGN.md Density, HEL-1572) unless measurement shows the height is set by something other than pin padding; any overturn is recorded in measurements.md with its DESIGN.md citation

## 1. Frontend

### Frontend

- [x] 1.1 Measure header row heights (all three tables; 1280/390; light/dark; both densities) and the phone-sheet Unfiled title vs folder chevron in the running app; record "before" in `measurements.md` with the box that sets the height
- [x] 1.2 Confirm design Decision 2 (headers follow `--density-row-pad-y`) against the measured cause; record the decision with the DESIGN.md density paragraph (and control-height token if overturned) in `measurements.md`
- [x] 1.3 Make the shared pin padding default `--density-row-pad-y` and drop the sources `--folder-pin-pad-y` override (or the measured alternative); verify by re-measuring
- [x] 1.4 Fix the Unfiled title box model in `MobileNavSheetFolders.css`; verify by re-measuring
- [x] 1.5 Record "after" measurements in `measurements.md`

## 2. Tests

### Tests

- [x] 2.1 Write `e2e/hel2107-folder-header-heights.spec.ts` (8 width x density x theme combos, item-row baseline, sources phone-sheet Unfiled); run it red on unchanged CSS (expected red: Comfortable headers, Unfiled) and commit the red run as `.txt` before task 1.3
- [x] 2.2 Mutation check: revert each CSS fix in turn and confirm the matching assertion fails; record in `measurements.md`
- [x] 2.3 Run the new spec green, plus `hel2078-overview-widths`, `hel2078-folder-header-pinned`, `hel2078-phone-sheet-folders`, `hel2106-empty-folder-width`, `hel2035-resource-folders-layout` full files green
- [x] 2.4 Run lint, typecheck, format check and the frontend jest suite green
