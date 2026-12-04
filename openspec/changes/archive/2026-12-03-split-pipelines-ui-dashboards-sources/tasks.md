## Standing Constraints

- [C1] Read `openspec/changes/split-pipelines-ui-dashboards-sources/driver-brief.md` before starting; every constraint in
  it binds (no .env reads incl. `.concertino.env`, quoted heredocs, separate Write/Edit calls, no pkill/pgrep, jest 3 /
  Playwright 2 workers total + nice -n 19, Bash timeout 600000, scratch only in the main checkout's
  `.concertino/scratch/HEL-1967/`, no repo tree copies, lane DB `helio_hel1967` exported in the same command for any
  server/Playwright/DB run, no deploy/release/sync, no session link, never the parent epic's id anywhere, commit prefix
  `HEL-1967`).
- [C2] Structure only: code and tests move verbatim (design D2-D4). A bug found while splitting, or a test file that
  depends on cross-describe leakage, is reported to the orchestrator for follow-up triage, never fixed inline.
- [C3] Base evidence (design D6: jest titles, export surfaces, runtime probe, DOM captures, built CSS, base screenshots,
  line counts, name pins) is captured and committed BEFORE any source edit. This replaces red-first for this refactor.
- [C4] Name-pinned reads and lists are repointed with proof red (D3/D5); a guard is never blinded. If a split cannot
  satisfy a guard, stop and escalate.
- [C5] Production importers keep importing from the original paths; components stay defined in their original files
  and are split only by D2's K1/K2/K3 extractions.
- [C6] Test files follow D4 + D4a (3b's owner ruling "shared helpers, mock calls stay"): never-reassigned file-level
  declarations and `jest.mock` factory bodies move once to helpers under the feature's `test/` folder; every part keeps
  its own delegating `jest.mock` statements in base order, its hooks, mutable bindings and describe-scoped declarations.

## 1. Base evidence

- [x] 1.1 `cd frontend && nice -n 19 npm ci` (and root `npm ci` if root `node_modules` is missing or stale).
- [x] 1.2 Line counts -> `evidence/line-counts-before.txt`.
- [x] 1.3 Full frontend jest `--ci --json` at base (D6a) -> `evidence/jest-titles-base.txt`; base fully green.
- [x] 1.4 Export surfaces + importer lists of the 10 source modules (D6c) -> `evidence/exports-base.txt`; runtime probe
      (D6e) -> `evidence/runtime-base.txt`; DOM capture twice at base (D6e3) -> `evidence/dom-base.txt` +
      nondeterministic list; `npm run build` hash-stripped CSS (D6f) -> `evidence/css-build-base.txt`.
- [x] 1.5 Name-pin search for all 29 files incl. `jest.mock(` of each original path (D5) -> `evidence/name-pins.txt`;
      shared-state, leakage and header classification per test file (D4) -> `evidence/serial-check.txt`; e2e selection
      (D6h) -> `evidence/e2e-selection.txt`.
- [x] 1.6 Base screenshots (D6g) with the scratch Playwright script against servers started from this worktree at base
      (lane DB), then stop the servers.
- [x] 1.7 Commit the base evidence.

## 2. Source modules (design D2)

- [x] 2.1 Slices (D2 slice class): `dashboardsSlice.ts` (9 thunks to `dashboardsThunks.ts`, 4 reducer helpers to
      `dashboardsSliceHelpers.ts`, `updateDashboardLayout` + its helpers stay, `extraReducers` inline; measure, escalate
      if over 400); `datasetRowsSlice.ts` (thunks to `datasetRowsThunks.ts` after the slice-object grep). Slice parity
      (D6e2) checks thunk bodies verbatim wherever they now live, plus reducers/addCase order.
- [x] 2.2 Verbatim class: `dataSourceService.ts`, `outputConfigTypes.ts`, `OutputKindFields.tsx`.
- [x] 2.3 Component class (K1/K2/K3 only): `PipelineScheduleDialog.tsx`, `OutputEditorSheet.tsx`, `AddSourceModal.tsx`,
      `DashboardList.tsx`, `DatasetRowGrid.tsx`.
- [x] 2.4 Export-surface compare, runtime probe compare, source parity + hook sequences + `allowed-diffs.txt`
      (D6c/e/e2); DOM capture compare with its red arm (D6e3); snapshot file unchanged; gates; commit.

## 3. Stylesheets (design D3)

- [x] 3.1 Split the 4 stylesheets into ordered parts behind import-only entries.
- [x] 3.2 `PIPELINE_GUARDED_FILES` + counts; both `REVEAL_ALLOWLIST`s; `elevationTokenGuard` `BOX_SHADOW_EXCEPTIONS`;
      repoint `PipelineMobile.css.test.ts`, `MobilePipelineActions.viewer.test.tsx`, `DashboardChipRow.css.test.ts` via
      `readCssWithImports`; line-citation updates; one proof-red each; hover-guard partition shown before/after.
- [x] 3.3 Concatenation check, parser parity (red once), built-CSS compare (D6f); gates; commit.

## 4. Test files (design D4/D4a)

- [x] 4.1 Mock-delegation probe on the first file (ts-jest hoisting + `require`-only factory accepted) ->
      `evidence/mock-delegation-probe.txt`.
- [x] 4.2 Split the 15 test files in batches (dashboards, sources, pipelines ui), committing after each batch with an
      updated `evidence/split-map.txt`; helpers not collected (`jest --listTests`); every part and helper at or under 400.
- [x] 4.3 Mock-identity probe and the three mock-delegation red arms (`evidence/pin-red-mock-delegation.txt`,
      `evidence/mock-identity.txt`).
- [x] 4.4 Declaration-level parity (D6b) green on all 15, red on arms 1-5 and 6i-6iii.

## 5. Final evidence

- [x] 5.1 Full jest `--ci --json` at head; title compare (D6a) -> `evidence/jest-titles-compare.txt`.
- [x] 5.2 Full gate set (D6d) green.
- [x] 5.3 Head screenshots and pixel compare against base, both themes, desktop and 390x844 (D6g) ->
      `evidence/visual-notes.txt`.
- [x] 5.4 Selected e2e specs (D6h), Playwright 2 workers, lane DB; failures compared by title with C11.
- [x] 5.5 `evidence/line-counts-after.txt`; no in-scope file over 400 except the excluded snapshot; every new file at or
      under 400; before/after table -> `evidence/pr-table.txt`.
- [x] 5.6 Stop every server you started (stop-servers.sh, exact PIDs); remove any detached scratch worktree.
