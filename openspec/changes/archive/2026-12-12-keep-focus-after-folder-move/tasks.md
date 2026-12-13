## Standing Constraints

## 1. Probe and red evidence

- [x] 1.1 Probe (record in `probe.md` in this change dir): enumerate every `MovePicker` render site from the tree
      (expect six, D-Context) and confirm the phone sheet renders none; with the dev servers up, confirm keyboard-only at
      1280 px on one side list and one table that after a pick and after Cancel `document.activeElement` is `body`, and
      where focus is when the picker mounts from an `ActionsMenu` item and from a table button. Verify by the recorded
      observations.
- [x] 1.2 Write the jest tests of design D6 (`MovePicker.test.tsx`, `moveFocus.test.ts`) and the keyboard-only
      Playwright specs of D6 (per surface at 1280 px; the three tables at 390 px). Run them against the unchanged code;
      commit the red output as `.txt` in this change dir before any implementation. Verify: every new focus assertion
      fails with focus on `body` (or on the opener for the open-focus case).

## 2. Shared picker

- [x] 2.1 Add `shared/folders/moveFocus.ts` (D1 order, D2 markers, D3 retries) and wire it into `MovePicker`: required
      `itemId`, widened `onPick`, focus first enabled option on mount, Escape cancels (stop propagation), Cancel/Escape
      restore the opener. Verify: the jest tests from 1.2 pass.
- [x] 2.2 Add the optional `data-move-folder` marker to `FolderHeader`'s toggle. Verify: `FolderHeader` tests pass and
      the toggle's accessible name is unchanged.

## 3. Surface markers (no focus logic per surface)

- [x] 3.1 `FolderedTableBodies` + `SourceListTable`, `PipelineListTable`, `ConnectorRow`/`ConnectorsPage`: scope on
      the table, opener marker on the "Move to" buttons / connector `ActionsMenu` trigger, folder marker on headers,
      `itemId` to the picker. Verify: the table e2e specs at 1280 and 390 px pass.
- [x] 3.2 `ResourceContextList` (sources and pipelines side lists): same markers. Verify: their e2e specs pass.
- [x] 3.3 `DashboardList` / `DashboardListRow` / `DashboardFolderGroup`: same markers (`DashboardFolderGroup` gets an
      explicit prop and forwards `data-move-folder` to its `FolderHeader`); `handleMove` returns its promise to the
      picker. Verify: the dashboards e2e spec, including its collapsed-folder case, passes.

## 4. Verification

- [x] 4.1 Run the D6 mutations (a)-(f) one at a time; each turns its named test red; record in `mutations.txt`.
- [x] 4.2 Re-run HEL-2078's specs (`hel2078-move-picker-pinned`, `hel2078-folder-header-pinned`,
      `hel2078-desktop-unchanged`) and `hel2035-resource-folders*`, `hel1574-shell-rail-folders-and-phone` green.
- [x] 4.3 `npm run lint`, `npm run typecheck`, `npm run format:check`, full frontend jest; no file created or grown past
      ~400 lines.
- [x] 4.4 Note for HEL-2097 (in `probe.md`): anything learned about picker placement or naming at 390 px.
