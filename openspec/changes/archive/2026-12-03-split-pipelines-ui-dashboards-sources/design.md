## Context

Base: `origin/main` 0af9138a6 (3a HEL-1965, 3b HEL-1966 and HEL-1907 merged). Scope rule (sub-wave 3c): every tracked
file over 400 lines (`git ls-files` + `wc -l`) under `frontend/src/features/pipelines/ui/<subfolder>/`,
`frontend/src/features/dashboards/` and `frontend/src/features/sources/`. Measured at 0af9138a6: 29 files, 16,300
lines (the ticket's 16,301 at 64a64faed; `PipelineMobileLayout.test.tsx` lost one line), plus the generated snapshot
`pipelines/ui/outputEditor/__snapshots__/OutputEditorSheet.openingState.test.tsx.snap` (557, excluded). No file
directly in `pipelines/ui/` is over 400 (3b), and no file HEL-1907 added under `sources/` is over 400.

The 29 files (lines at base; `P` = `features/pipelines/ui/`, `D` = `features/dashboards/`, `S` = `features/sources/`):

- Source (10):
  - slices: `D/state/dashboardsSlice.ts` 608 (helpers :65-116, 10 thunks :118-422, one `createSlice` :423-607 with
    `reducers` + `extraReducers` of 15 `addCase`s, no `addMatcher`), `S/state/datasetRowsSlice.ts` 405 (helpers, 6
    thunks :98-247, `createSlice` :248-403).
  - service: `S/services/dataSourceService.ts` 480 (~31 independent async API functions plus wire types; no exported
    function calls another, measured).
  - types/readers: `P/outputEditor/outputConfigTypes.ts` 417 (config interfaces, format tables and guards, the
    `read*Config` readers and their private helpers, insight presets).
  - multi-component: `P/outputEditor/OutputKindFields.tsx` 417 (five exported field-group components
    `ChartKindFields`, `TableKindFields`, `MetricKindFields`, `MarkdownKindFields`, `SimpleMappingFields`, their props
    interfaces and option tables).
  - single-component: `S/ui/DatasetRowGrid.tsx` 1023 (one ~925-line component), `D/ui/DashboardList.tsx` 700 (~640),
    `S/ui/AddSourceModal.tsx` 544 (~480), `P/outputEditor/OutputEditorSheet.tsx` 455 (~370),
    `P/schedule/PipelineScheduleDialog.tsx` 413 (`memo`-wrapped, ~330).
- CSS (4): `D/ui/DashboardList.css` 928 (imported by `DashboardList.tsx` and `shared/chrome/SidebarItemList.tsx`),
  `P/mobile/PipelineMobile.css` 669 (imported by `PipelineMobileLayout.tsx`, `MobilePipelineActions.tsx`,
  `MobilePipelineHeader.tsx`), `P/spine/PipelineSpine.css` 589 (`PipelineSpine.tsx`, `mobile/PipelineMobileLayout.tsx`),
  `P/spine/PipelineSpineHeader.css` 471 (`SpineViewOnly.tsx`, `PipelineSpineHeader.tsx`, `mobile/MobilePipelineHeader.tsx`).
- jest tests (15; `hdr` = lines before the first top-level `describe`, `d` = top-level describes, `m` = `jest.mock`
  calls): `D/state/dashboardsSlice.test.ts` 839 (hdr 42, d 2, m 1), `S/ui/AddSourceModal.test.tsx` 791 (158, 7, 3),
  `P/stepConfigs/AggregateConfig.test.tsx` 723 (16, 1, 0), `D/ui/DashboardList.test.tsx` 693 (46, 1, 2),
  `D/ui/PublicDashboardViewerPage.layout.test.tsx` 570 (190, 3, 4), `P/outputHistory/OutputHistoryModal.test.tsx`
  565 (111, 2, 2), `S/ui/DatasetRowGridPagerAndFocusPaths.test.tsx` 486 (44, 4, 1), `P/mobile/PipelineMobileLayout.test.tsx`
  485 (137, 6, 3), `P/spine/PipelineSpine.test.tsx` 460 (136, 5, 1), `D/tabs/warm/warmListeners.test.ts` 449 (175, 4,
  3), `P/liveOutput/LiveOutputColumn.test.tsx` 446 (114, 2, 4), `P/stepConfigs/WindowConfig.test.tsx` 434 (32, 1, 0),
  `S/ui/DatasetRowGridFocusAndConflict.test.tsx` 426 (46, 5, 1), `P/liveOutput/LiveOutputColumn.parity.test.tsx` 412
  (146, 2, 3), `D/tabs/warm/showDashboardPanels.test.ts` 402 (82, 2, 3).

None of the 15 test files calls `toMatchSnapshot`/`toMatchInlineSnapshot`; the only snapshot user near scope,
`OutputEditorSheet.openingState.test.tsx`, is not split but renders a split component, so its `.snap` must stay
byte-identical (D6). None of the 15 is in `test/networkGuard.ts` `NETWORK_ALLOWLIST`. jest maps `\.css$` to
`src/test/styleMock.js`, so only Vite and the tests that read a stylesheet by path see CSS text.

Prior art, binding as the method: 3a (`openspec/changes/archive/2026-12-03-split-frontend-src-files/`) and 3b
(`openspec/changes/archive/2026-12-03-split-pipelines-state-files/`, design D1-D7, D4a and its round-3/round-6
clarifications) with their proof scripts in the main checkout's parent wave's run `evidence/scratch/` directory and
`.concertino/runs/HEL-1966/evidence/scratch/` (`exports.cjs`, `parity.cjs`, `parity-d4a.cjs`, `split-tests.cjs`,
`reduce-titles.mjs`, `compare-titles.mjs`, `css-digest.mjs`, `linediff.mjs`, `pr-table.mjs`, `sortjson.mjs`,
`prune-imports.mjs`), and `frontend/src/test/readCssWithImports.ts`. This design restates every rule it relies on so
it can be judged alone; where it adds to 3b it says so ("new vs 3b"). `driver-brief.md` (this directory) binds every
sub-agent.

## Goals / Non-Goals

**Goals:**
- Every one of the 29 files at or under 400 lines (`wc -l`, after Prettier); every NEW file at or under 400 lines.
- Zero behaviour and visual change, proven by D6 (which replaces red-first for this pure refactor, C12).
- Every original module path keeps its export surface; no importer outside the split files changes.

**Non-Goals:**
- Changing any test title, describe chain, hook, timeout, body or assertion.
- Fixing a bug or flake found while splitting (raised to the orchestrator as follow-up triage).
- The tidy ticket's non-split items; any over-limit file outside scope (3d/3e); the excluded snapshot. A name-pin edit
  outside scope is line-neutral or shorter and never makes an over-limit file longer.

## Decisions

1. **Scope: the 29 files; the generated snapshot is excluded** (driver ruling: generated data, not source). The PR
   lists it with its count and reason.

2. **Source modules: the original path is the facade; code moves into siblings.**
   - **Facade rule (all 10).** Each original keeps its path and every export (value and type), re-exporting what
     moved. New modules are siblings in the same folder named `<stem><Topic>.ts(x)`; a new name must not equal any
     existing path (checked with `git ls-files` before creating). No new module value-imports its facade (no cycle
     through the facade). Every production importer keeps importing from the original path (zero importer changes,
     D6c); only the facade and its own new siblings import a new sibling path.
   - **Verbatim edits only.** Moved code is byte-identical except: an added `export` on a moved declaration; import
     lines (facade re-export lines `export { ... } from` / `export type { ... } from` count as import lines); comment
     rewordings where a comment cites a moved line number; and the plumbing the component class allows below. Every
     non-import difference is listed in `evidence/allowed-diffs.txt`. No lint-disable comment is added.
   - **Module state.** Module-level state stays in exactly one module. `shared/session/sessionModuleStateAllowlist.ts`
     keys no identifier in these 10 files (measured); any column-0 declaration `sessionResetGuard.test.ts` detects in a
     moved range is reported before moving, never silently added to the allowlist; the guard stays green with no
     allowlist edit.
   - **Slice class: `D/state/dashboardsSlice.ts`, `S/state/datasetRowsSlice.ts`.** The `createSlice` call,
     `initialState`, the `reducers` map, the exported action creators and the reducer stay in the file (so
     `features/commandPalette/state/recentVisitsListeners.ts:17`'s "SEVEN reducers in `dashboardsSlice.ts`" stays
     true). Thunks move verbatim to `dashboardsThunks.ts` / `datasetRowsThunks.ts` (names checked free), EXCEPT a
     thunk whose body references the non-exported slice object (moving it would need the facade exported and
     value-imported, a cycle, or a non-verbatim rewrite). **`dashboardsSlice.ts` ruling (design gate round 1, CR1):**
     `updateDashboardLayout` (:257-349) calls `dashboardsSlice.actions.dashboardUpserted(fresh)` at :284, so it STAYS in
     `dashboardsSlice.ts` together with its private helpers `LayoutSaveState`, `LAYOUT_SAVE_FAILED_MESSAGE`,
     `isBadRequest`, `layoutNamesUnloadedPanel` (:223-256), all verbatim. The other 9 thunks (`fetchDashboards`,
     `createDashboard`, `updateDashboardAppearance`, `deleteDashboard`, `renameDashboard` :118-222;
     `repairDashboardLayout`, `duplicateDashboard`, `exportDashboard`, `importDashboard`, `applyProposal` :351-422,
     about 177 lines) move to `dashboardsThunks.ts`. The four reducer helpers `getMostRecentDashboardId`,
     `keepLocalLayout`, `withKnownFlag`, `upsertDashboardById` (:65-116, 52 lines; `getMostRecentDashboardId` is used by
     `fetchDashboards` :141 and by reducers, the others by reducers only; none references `DashboardsState`) move
     verbatim to one sibling `dashboardsSliceHelpers.ts` that both the facade and `dashboardsThunks.ts` import (it
     imports neither). Estimated result: about 385 lines for `dashboardsSlice.ts` (608 - 177 - 52 + new import lines);
     the executor measures it after Prettier. `extraReducers` stays inline (no builder functions), so the
     `updateDashboardLayout` `addCase` (:527) keeps its position with no cycle; if the measured count still exceeds
     400, the executor stops and escalates rather than inventing another cut. No thunk in `datasetRowsSlice.ts`
     references its slice object (the executor confirms with a grep for `datasetRowsSlice.` in :98-247 before moving;
     any hit stays in the facade under the same rule). `typePrefix` strings and reducer keys are unchanged, so every
     action `type` string is unchanged. Otherwise, if a slice still exceeds 400, `extraReducers` cases move into
     `(builder: ActionReducerMapBuilder<State>) => void` functions in a sibling, called inside the same `extraReducers`
     callback in the original order (`addCase` order preserved end to end; neither slice uses `addMatcher`). The thunks
     module may import `RootState`/`AppDispatch` types and other slices' actions exactly as the base file did; it never
     imports its own facade.
   - **Verbatim class (whole top-level declarations only):** `S/services/dataSourceService.ts` (functions by resource
     group: create/infer/test vs. list/delete/refresh/preview/sample vs. rows/update, each wire type with its users;
     the 87 test files that `jest.mock` this path keep intercepting every function because every production importer
     keeps importing the facade, and no function calls another at base); `P/outputEditor/outputConfigTypes.ts`
     (config interfaces + format tables/guards vs. `read*Config` readers with their private helpers vs. insight
     presets); `P/outputEditor/OutputKindFields.tsx` (whole components with their props interfaces and option tables,
     e.g. `MetricKindFields`/`MarkdownKindFields`/`SimpleMappingFields` + `METRIC_FORMAT_OPTIONS` to
     `OutputKindFieldsMore.tsx` or a better topic name; `ChartKindFields` keeps `CHART_TYPE_OPTIONS` and
     `REFERENCE_MARK_CHART_TYPES`).
   - **Component class (new vs 3b): `S/ui/DatasetRowGrid.tsx`, `D/ui/DashboardList.tsx`, `S/ui/AddSourceModal.tsx`,
     `P/outputEditor/OutputEditorSheet.tsx`, `P/schedule/PipelineScheduleDialog.tsx`.** The exported component stays
     DEFINED in its original file (with its `memo` wrapper, props interface and display name unchanged), because two
     tests `jest.mock` `./outputEditor/OutputEditorSheet` and `./schedule/PipelineScheduleDialog` by path and
     `PipelineDetailDialogs.memo.test.tsx` checks memo behaviour. Three extraction kinds are allowed, nothing else:
     - (K1) Module-level non-component declarations (constants, pure functions, types, e.g. `cellKey`,
       `focusOutsideGrid`, `decomposeInterval`, `CRON_PRESETS`) move verbatim to a sibling.
     - (K2) **Helper hook.** A contiguous range of the component body (hook calls and the declarations between them)
       moves verbatim into `use<Component><Topic>` in a sibling and is called at exactly the point the range ran,
       unconditionally, so the order of React hook calls is unchanged. Its parameters are exactly the identifiers the
       range reads and does not declare, each with the SAME name (destructured `{ a, b }`), and it returns exactly the
       identifiers the rest of the component reads, destructured back under the same names, so the moved body text is
       byte-identical. Dependency arrays are verbatim. The only allowed change inside a moved body: when
       `react-hooks/exhaustive-deps` newly reports a parameter whose identity is PROVEN stable at base (a
       `useState`/`useReducer` setter, a `useRef` object, the store `dispatch`), it may be appended to that
       dependency array, each instance listed in `allowed-diffs.txt` with its proof; adding any other identity is
       forbidden (it would change when the effect or callback re-runs), and such a range stays in the component.
     - (K3) **Presentational subcomponent.** One contiguous JSX element at one position moves verbatim into a function
       component in a sibling that calls NO hooks, receives exactly the identifiers the element reads as props with
       the SAME names, is not `memo`-wrapped, and is rendered as `<Sub a={a} ... />` at the same position. An element
       inside a `.map`/list keeps its `key` expression on the `<Sub key={...}>` element verbatim. Refs pass through as
       props of the same name. Conditional structure (`&&`, ternaries) stays in the parent around `<Sub />`.
     - A K2 range MAY contain `useState`/`useReducer`/`useRef` calls: a custom hook is not a component, the state still
       belongs to the same component fiber, and D6(e2) proves the hook order. A K2 range cannot include a callback that
       closes over an identifier the component declares later (typecheck catches it; choose ranges accordingly).
       Memoised values a test observes (e.g. `PipelineScheduleDialog.rerender.test.tsx` spies on the timezone list's
       `.map` to prove the datalist is built once) keep their `useMemo` in the component or move inside a K2 range
       verbatim, never into a K3 subcomponent.
     - Forbidden: moving `useState`/`useReducer`/`useRef` into a different COMPONENT (a K3 subcomponent), adding or removing `memo`/`useCallback`/
       `useMemo`, changing a `key`, wrapping or unwrapping elements, changing a dependency array except as K2 allows.
       Every K2 and K3 shell (signature, call line, returned object) is a plumbing hunk listed in `allowed-diffs.txt`
       for line-by-line review.
     - Proof: D6(e2) hook-call sequence per component and D6(e3) rendered-DOM identity over every existing test.
   - Alternative considered: moving importers to new paths and dropping facades. Rejected: many importer edits, a
     larger review surface, and it would re-route `jest.mock` interception (87 mocks of `dataSourceService`).

3. **CSS: ordered parts behind the original file, cascade unchanged, importers unchanged** (3a/3b D3, restated).
   - Each of the 4 stylesheets keeps its path and becomes an import-only entry: at most one header comment, then one
     `@import "./<Stem>.<topic>.css";` line per part in source order, and NO rules (a rule after `@import` lines hides
     its prelude from `theme/focusRingTokenGuard.css.test.ts` `extractRules` and `test/cssHoverGating.ts`
     `parseRules`). Parts are siblings `<Stem>.<topic>.css` (names checked free); each starts with a comment or a rule,
     never `@import`. Rules, selectors, declarations and comments move verbatim (stylesheet comments, including stale
     line citations inside them, are NOT reworded). Cut points fall between top-level rules or at-rule blocks
     (`@media`, `@container`, `@supports`), never inside one, and never separate rules a guard groups together
     (`focusRingTokenGuard` groups by `${relFile}::${selectorBase}`: every rule of one selector base, its
     `:focus-visible` and its `@media (hover: hover)` variant stay in one part; the
     `@container spine-column (max-width: 226px)` compact block stays whole in one part). A part's header comment
     carries no token-like literal (`#hex`, `gap:`, `padding:`, `box-shadow:`), since some guards scan raw text.
   - **Guard partition.** `test/cssHoverGating.ts` `PIPELINE_GUARDED_FILES` lists `PipelineMobile.css`,
     `PipelineSpine.css`, `PipelineSpineHeader.css`; it is read file by file by
     `features/pipelines/ui/pipelineHoverGating.css.test.ts` and EXCLUDED by the walk in
     `featureHoverGating.css.test.ts`. Every pipeline part is added to `PIPELINE_GUARDED_FILES` (entries stay listed),
     so each part is checked by exactly the guard that checked its original; the "twelve stylesheets/files" counts in
     `cssHoverGating.ts` and `featureHoverGating.css.test.ts:17` are updated to the new count. `DashboardList.css`
     parts are NOT added (the feature-wide walk picks them up, as it did the original). Proof: each guard's scanned-file
     list printed before/after (every part scanned by exactly one of the three hover guards), and red once each with a
     non-hover selector planted inside a part's `@media (hover: hover)` block (one pipeline part, one DashboardList
     part).
   - **Allowlist / exception pins follow their rule to the part, then red once:**
     - `pipelineHoverGating.css.test.ts` `REVEAL_ALLOWLIST`: the three `file: "spine/PipelineSpine.css"` entries
       (`.spine-row:hover .spine-row__grip`, `.spine-row:hover .spine-row__menu`, the compact container block) take
       their part's path; red: remove the gate exemption by planting the same reveal in a different part.
     - `featureHoverGating.css.test.ts` `REVEAL_ALLOWLIST` (`DashboardList.css`,
       `.dashboard-list__item-row:hover .popover.actions-menu`) takes its part's path; its "entries still exist"
       test proves the path is live; red the same way.
     - `theme/elevationTokenGuard.css.test.ts` `BOX_SHADOW_EXCEPTIONS` (`DashboardList.css`,
       `box-shadow: 0 0 0 3px var(--app-accent-dim);`, count 4; at base :82, :163, :385, :757): replaced by one entry
       per part holding at least one, counts summing to 4, the note text unchanged; red by planting a fifth copy in a
       part.
     - Any other list/baseline keyed on these 4 paths found by the D5 search follows the same rule. `tokenAuditSweep`
       `SWEPT_FILES`/`SPACING_BASELINE` name none of the 4 (measured; 3b's finding does not carry over, re-confirm), so
       no per-part `tokenAuditSweep` titles are added; if the search finds one, D6(a)'s pre-declared-titles rule applies.
   - Proof (D6f): (1) concatenation of the parts in `@import` order is byte-identical to the base file, except at most
     one header comment per part; (2) parser parity: `extractRules` and `parseRules`, called as their guards call them,
     over entry plus parts, yield the same multiset of selector preludes (with ancestor chains for `parseRules`) as the
     base file, shown red once on a scratch "imports followed by a rule" entry; (3) the production build's emitted CSS
     is identical at base and head after stripping asset hash names.

4. **Tests: split by describe group into `<stem>.<topic>.test.ts(x)`; D4 + D4a for all 15 files** (3b D4, plus its
   owner-ruled D4a applied uniformly per the driver brief).
   - **Boundaries.** Top-level `describe` blocks where they suffice. A describe too big for one part is RE-OPENED in
     each part that holds some of its tests, its header byte-identical; inside, cuts fall between nested describes,
     else between `it`/`test` calls, keeping order. The original path keeps the first group, so references by name
     stay valid. Any call rooted at `it`/`test` (`.each`, `.skip`, `.only`, `.todo`) is a test leaf. New names must
     not equal an existing path (e.g. `D/state/` already has `dashboardsSlice.{accessRole,layoutConflict,layoutReject,
     pipelineFed}.test.ts`). Ownership is never parsed from names: `evidence/split-map.txt` lists every head test file
     in scope with its base original (an unsplit file maps to itself) and every new helper module with its one
     original.
   - **Moved once to NEW helper modules** under the feature's `test/` folder (`features/dashboards/test/` new,
     `features/sources/test/` and `features/pipelines/test/` existing), named per original in the folders' convention
     `<OriginalStem>MockFactories.ts` (factory bodies only) and `<OriginalStem>Fixtures.ts(x)` /
     `<OriginalStem>Helpers.ts(x)`; never a pre-existing module, never copied, created only when the file has
     something to move: (i) every FILE-level declaration that is never reassigned anywhere in the file (constants,
     fixtures, pure helpers, types), including those a hook or a `jest.mock` factory reaches, EXCEPT `jest.mocked(...)`
     handles (rule below), when two or more parts use it (one used by one part stays in that part); and (ii) the BODY
     of every `jest.mock` factory of a file that gets split, verbatim, as an exported zero-parameter function whose
     body is `return <the factory's returned expression>;` (a block-body factory is compared statement-for-statement).
     Both verbatim apart from the added `export`/function shell and import lines, each shell listed in
     `allowed-diffs.txt`.
   - **Stays in every part, verbatim and in base order:** each `jest.mock(<path>, ...)` call as one statement
     delegating to the helper, e.g. `jest.mock("../services/dataSourceService", () =>
     require("../test/AddSourceModalMockFactories").dataSourceServiceMock());` (path argument byte-identical to base; a
     factory-less automock stays factory-less; a `jest.mock` line is never omitted from a part); every other `jest.*`
     call; every hook; every mutable binding (a `let`, or any binding reassigned anywhere in the file); every
     describe-scoped declaration (in place, never hoisted); every bare call statement other than
     `describe`/`it`/`test`.
   - **Allowed omission.** A declaration otherwise repeated may be omitted from a part only when ALL hold: it is not a
     hook, `jest.*` call or bare call statement; no repeated hook, bare call or `jest.mock` factory in that part reaches
     it (directly or transitively); and no test in that part uses it. Required (not merely allowed) when repeating it
     would leave it unused (`@typescript-eslint/no-unused-vars` at `--max-warnings=0`). Every omission is listed per
     part and scope in `evidence/serial-check.txt` with its reason.
   - **Mock-handle identity.** A `jest.fn` that a test or hook reconfigures must be the same instance the mocked module
     exports in that test file. `const xMock = jest.mocked(x)` handles stay in each part that uses them, or move to a
     fixtures helper that is NOT a factory module. A factory module imports nothing that resolves to any path the
     original file mocks, directly or transitively (dependency walk in `evidence/mock-identity.txt`; 3b's round-4
     probe showed such an import silently forks handle identity). A base file-level `mock`-prefixed const passed INTO
     a factory is instead created inside the helper's factory and read back via `jest.requireMock(<path>)`, each such
     rewiring listed per handle (expected list measured, not invented).
   - **Shared mutable state / cross-describe leakage.** Checked per file before choosing boundaries; tests that read
     state another test or describe wrote stay in one part (`evidence/serial-check.txt`). If a file's tests only pass
     because of state leaked across describes, those describes are regrouped verbatim into one part (no new setup
     added) and the finding is raised to the orchestrator as follow-up triage.
   - **Header budget.** Before cutting, each file's header declarations are classified and the per-part repeated line
     count recorded in `serial-check.txt`; parts are sized so every part file is at most 400 lines after Prettier. If a
     part cannot fit one test group under 400, stop and escalate (never trim, never add a lint-disable).
   - **Network guard.** None of the 15 files is allowlisted, so every part, like its original, must issue no unmocked
     request; full jest green at head proves it. No `NETWORK_ALLOWLIST` edit.
   - **Helpers are never tests:** names do not match `frontend/jest.config.cjs` `testMatch`/`testRegex` (checked),
     `jest --listTests` at head lists no `test/` helper, they contain no `describe`/`it`/`test`/hook call, and they sit
     under a `test/` directory that `sessionResetGuard` and `modalDialogRegistry.guard` skip;
     `features/pipelines/failClosedRoleGuard.test.ts` scans pipelines helpers and stays green with no edit.
   - **Proof the delegated mocks still intercept (red arms, each in a scratch copy, reverted):** (1) for each original
     file and each distinct mocked path it mocks, delete ONE delegating `jest.mock` line from ONE part: that part goes
     red (record which tests fail; a path whose removal turns nothing red is reported, with the base file shown to be
     equally insensitive to removing that `jest.mock`); (2) make one helper factory return a different value for one
     function: at least one part goes red; (3) re-declare one reconfigured handle as a fresh `jest.fn()`: that part goes
     red or the identity probe fails. Identity probe: for each reconfigured handle, `jest.requireMock(path).fn ===` the
     handle as the part obtains it, in at least one part. Outputs in `evidence/pin-red-mock-delegation.txt` and
     `evidence/mock-identity.txt`. Additionally `jest --listTests` shows the helper is not collected.

5. **Name pins are searched before each file moves, and repointed, never blinded** (3a/3b D5).
   - Before moving any file, grep its basename and path (and identifiers a guard keys on) across `frontend/`,
     `scripts/`, `e2e/`, `.github/`, `package.json`, `.husky/`, `DESIGN.md`, `CONTRIBUTING.md`, `MISTAKES.md`, `docs/`;
     record each hit and its handling in `evidence/name-pins.txt`, including `jest.mock(` of each original path.
   - **Known working pins (planning search; the executor's search may find more):**
     - Text reads of a split stylesheet by path, repointed to `readCssWithImports(...)` with the same assertion, each
       red once by planting the guarded violation in a MOVED part: `P/mobile/PipelineMobile.css.test.ts:13`
       (`read("PipelineMobile.css")`), `P/mobile/MobilePipelineActions.viewer.test.tsx:54`,
       `D/ui/DashboardChipRow.css.test.ts:70` (`body("DashboardList.css", ...)`).
     - `test/cssHoverGating.ts` `PIPELINE_GUARDED_FILES`, the two `REVEAL_ALLOWLIST`s and `elevationTokenGuard`
       `BOX_SHADOW_EXCEPTIONS` (D3).
     - Whole-tree CSS guards (`focusRingTokenGuard`, `motionTokenGuard`, `reducedMotionScopeGuard`,
       `themeParityGuard`, `tokenContrastGuard`, `accentText*Guard`, and any other walk): confirmed to scan the parts
       (walk) or the entry via `readCssWithImports`, with no part tripping a guard the original did not.
       `reducedMotionScopeGuard` generates one title per file containing a reduced-motion block; none of the 4 has one
       (measured), so no title changes; re-confirm.
     - Line-number citations: `e2e/hel1003-actions-menu-keyboard-reach.spec.ts:141` (`DashboardList.css:244`) and
       `docs/contrast-audit.md:212` (`DashboardList.css:445`) are updated to `<part>:<new line>` (line-neutral), with
       evidence the cited line's text is byte-identical. `DESIGN.md:1988` (`DashboardList.tsx:210`) and `DESIGN.md:1990`
       (`DashboardList.tsx:321`) are ALREADY stale at base (:210 is `handleDuplicateDashboard`, not the create control):
       they are left exactly as they are (fixing a stale citation is not structure-only work), listed in
       `name-pins.txt` as "stale at base, left", and raised to the orchestrator as one follow-up triage item. Any other
       citation found stale at base gets the same handling. Comments naming a file without a line number stay (the
       entry/facade still imports/exports everything). Historical records (`openspec/changes/archive/**`,
       `docs/superpowers/**`) are left alone.
     - `features/pipelines/failClosedRoleGuard.test.ts` scans new pipelines siblings and helpers: stays green, no edit.

6. **Evidence (replaces red-first, C12).** Base evidence is captured and committed BEFORE any source edit. Proof scripts
   are copied from the 3a/3b scratch folders into `/home/matt/Development/helio/.concertino/scratch/HEL-1967/` and
   adapted there (originals untouched; any hardcoded worktree `ROOT` repointed to this lane). Outputs are committed as
   `.txt` under `openspec/changes/split-pipelines-ui-dashboards-sources/evidence/`. Base-side files are read with
   `git show 0af9138a6:<path>` or from a `git worktree add --detach` checkout under scratch, removed when done.
   - (a) **jest title inventory.** Full frontend suite `--ci --json` (3 workers, `nice -n 19`) at base and head, each
     entry reduced to `ancestorTitles > title | status`, file dropped. Multisets equal
     (`evidence/jest-titles-compare.txt`), totals per status equal, head count >= base count; also equal per ORIGINAL
     file via `split-map.txt`. Base must be fully green (any base failure reported before splitting). Any guard found
     to generate titles per file in scope has its computed added set declared in `jest-titles-compare.txt` BEFORE the
     head run; the compare fails on any other added, missing or renamed title.
   - (b) **Declaration-level parity for the 15 test files** (3b's `parity-d4a.cjs`): flatten base and head (original
     plus parts plus helpers) through `describe` callbacks, loops and `if` blocks to leaf statements, key by enclosing
     header text, compare multisets of (scope chain, whitespace-normalised leaf). Setup leaves duplicated across parts
     count once if every copy is byte-identical; test leaves are never deduplicated. `expect(` counts per original
     equal. A delegating `jest.mock` statement plus its helper function equals the base call ONLY when: the first
     argument is byte-identical; the call has exactly two arguments (a third only if base had it, byte-identical); the
     second normalises to exactly `() => require("<rel path>").<name>()` with `<rel path>` a helper `split-map.txt`
     maps to this original; the function has no parameters and one `return <expr>;` whose expression (the base's
     parenthesised `({...})` unwrapped) is whitespace-normalised byte-identical to the base factory's returned
     expression, compared as SOURCE TEXT including comments; the factory module's import lines are listed in
     `allowed-diffs.txt` and import no mocked path. **Per-part, per-scope setup check:** for each part and scope it
     opens, the ordered setup leaves (every `jest.*` call, hook, bare call, and declaration directly in that scope)
     are a subsequence of the base scope's order and equal it except listed allowed omissions; a moved declaration
     counts as present when imported from a helper mapped to the same original. Red arms (scratch copies, each output
     names the check that fired): (1) drop an `expect` inside a moved helper; (2) delete a delegating `jest.mock` from
     one part while another keeps it; (3) delete a re-opened describe's `beforeEach` from one part; (4) delete a needed
     declaration a part neither repeats nor imports; (5) delete a file-level hook pair from one part; (6i) add a
     statement before a helper factory's `return`; (6ii) change a delegating call's arrow body; (6iii) delete one
     returned key no test references from a helper factory (must fire the returned-expression check).
   - (c) **Export surface.** For each of the 10 source modules, the TypeScript checker's export list of the original
     path (name, value or type-only) is equal at base and head, plus `checker.typeToString` of each export's type
     (components' props types, thunks' types, so nothing widens silently) (`evidence/exports-compare.txt`). It lists
     every non-test importer of each original path; importer files changed: zero.
   - (d) **Gates.** `npm run typecheck`, `npm run lint` (zero warnings), `npm run format:check`, full frontend jest,
     `npm run build`, every root `npm run check:*` the pre-commit hook runs, all green at head.
     `OutputEditorSheet.openingState.test.tsx.snap` byte-identical (`git diff --exit-code` on it), with jest run as
     `--ci` so no snapshot is written.
   - (e) **Runtime identity (scratch probe, scratch jest config with `rootDir` = the worktree's `frontend/`, nothing
     written into the worktree), at base before any edit and at head, outputs equal:** both slices' action `type`
     strings and `reducer(undefined, {type: "@@INIT"})`; every thunk's `typePrefix`; `Object.keys` of every source
     module SORTED; `outputConfigTypes`' exported tables/presets serialised and each `read*Config` applied to a fixed
     set of inputs (empty object, the repo's existing output-config fixtures if any, a malformed value).
   - (e2) **Source-module parity.** Verbatim class: the multiset of top-level declarations across the facade plus its
     new modules equals base, apart from D2's allowed differences. Slices: `reducers` entries and each `addCase(` text
     from `addCase(` onward, in order, equal to base; every thunk and helper declaration byte-identical to base in
     whichever module D2's slice ruling places it (for `dashboardsSlice.ts`: `updateDashboardLayout` and its four
     helpers in the facade, 9 thunks in `dashboardsThunks.ts`, 4 reducer helpers in `dashboardsSliceHelpers.ts`). Component class: every moved body byte-identical apart from listed
     plumbing; and the sequence of React hook calls (`use*(` names in execution order) per component equal at base and
     head, where the head sequence expands each K2 helper-hook call into its body's own sequence and every K3
     subcomponent contributes no hook (checked).
   - (e3) **Rendered-DOM identity (new vs 3b).** A scratch jest setup file, appended to the scratch config's
     `setupFilesAfterEnv` AFTER `<rootDir>/src/test/jest.setup.ts` (nothing written into the worktree), registers an
     `afterEach` that records `document.body.innerHTML`. Because `jest.setup.ts` does not import
     `@testing-library/react`, this `afterEach` is registered before RTL's auto-cleanup (registered when a test file
     imports RTL), and jest-circus runs same-block `afterEach` hooks in declaration order, so the capture runs before
     cleanup unmounts. Each capture is keyed by (original file via `split-map.txt`, ancestor titles, title,
     occurrence). The test-file set is fixed ONCE at base: every file `jest --findRelatedTests --listTests` lists for
     the 6 component modules (`DatasetRowGrid.tsx`, `DashboardList.tsx`, `AddSourceModal.tsx`, `OutputEditorSheet.tsx`,
     `PipelineScheduleDialog.tsx`, `OutputKindFields.tsx`), saved to `evidence/dom-files-base.txt`; the head run covers
     exactly that set mapped through `split-map.txt` (each split original replaced by all its parts), never a fresh
     related-tests list. Run twice at base; every test whose capture differs between the two base runs is listed as
     nondeterministic and excluded (the list and its size reported); then at head, every remaining capture equal.
     Non-vacuity: the count of non-empty captures is reported, with at least one non-empty deterministic capture from
     each of the 5 single-component modules' own test files and, for `OutputKindFields.tsx` (no test file of its own),
     at least one from the `outputEditor/OutputEditorSheet.*.test.tsx` files per exported field group it renders
     (`ChartKindFields`, `TableKindFields`, `MetricKindFields`, `MarkdownKindFields`, `SimpleMappingFields`, each
     identified by a class name or label it alone renders; a group no capture shows is reported); red once by changing one class name inside a K3
     subcomponent (or, if none exists, inside a moved K2 range's returned value) in a scratch copy and showing the
     probe reports a diff. If the capture-before-cleanup ordering cannot be achieved, stop and report rather than
     weaken the probe.
   - (f) **CSS identity** per D3 (concatenation, parser parity, built CSS `evidence/css-build-compare.txt`; build at base
     before any edit and at head, hash-stripped). Any difference stops the work.
   - (g) **Visual spot-check, both themes, against the RUNNING app** (lane DB `helio_hel1967`, `start-servers.sh` with
     `DATABASE_URL` exported in the same command, ports 7399/10306), by a scratch Playwright script (not the shared MCP
     browser): the dashboards list/sidebar (rows, rename, actions menu, shared badge), a dashboard, the sources page
     with the Add source modal (each source type tab, the preview step) and a dataset source's row grid (editing a
     cell, the pager), the pipeline editor (spine, header, a focused step with aggregate and window configs, the output
     editor sheet for a chart and a table output, the schedule dialog, output history, live output column), at desktop
     width and 390x844 (the mobile pipeline layout), light and dark. The script runs once in this lane's worktree at
     base (before any source edit, with the data it seeds kept in the lane DB) and once at head against the same data;
     screenshots compared pixel-for-pixel (differences explained, e.g. a timestamp, or the work stops). Screenshots and notes in
     scratch; the evaluator repeats the comparison.
   - (h) **e2e covering the touched screens.** Every `e2e/*.spec.ts` whose text references the touched screens or
     their selectors (dashboard list/sidebar, sources page, add-source modal, dataset grid, pipeline spine/header,
     mobile pipeline, output editor sheet, schedule dialog, output history, live output; exact grep and list in
     `evidence/e2e-selection.txt`), Playwright 2 workers total, lane DB exported in the same command, the backend
     restarted keyless first if insight/ask specs are selected. Failures compared by title with C11; an unlisted
     failure is investigated, never retried into green silently. CI runs the full suite.

7. **Line counts and order of work.** `evidence/line-counts-before.txt` / `-after.txt` (every tracked file in
   `features/dashboards`, `features/sources`, `features/pipelines/ui/*/`, plus the touched guards) and the PR body's
   before/after table (file, before, after, resulting parts). Work in committed groups (source modules; CSS; tests in
   batches) so a resumed executor continues from the last commit. The pre-commit hook runs on every commit (never
   `-n`).

## Risks / Trade-offs

- [A component extraction changes render output, hook order, effect timing or `useId` values] -> D2 component-class
  limits (K1-K3 only, same names, verbatim deps), D6(e2) hook sequence, D6(e3) DOM identity over every related test,
  the unchanged `.snap`, D6(g)/(h).
- [A moved `dataSourceService` function escapes a test's `jest.mock`] -> D2 facade rule (production importers keep the
  facade; no internal calls at base) plus full jest (the network guard fails any unmocked request).
- [CSS cascade or guard coverage changes when a rule moves] -> D3 cut rule, guard partition and allowlist re-pins with
  red proofs, D6(f) built-CSS identity.
- [A guard reads a moved stylesheet by path and silently passes on shorter text] -> D5 repoint with proof red.
- [A split test part loses a mock or hook and passes for the wrong reason] -> D4/D4a, D6(b) parity and per-part setup
  check, the mock-delegation red arms.
- [Hidden cross-describe dependence] -> D4 leakage rule: regroup verbatim, raise follow-up triage.
- [Scale: 29 files in one PR] -> committed groups (D7); if review or gating cannot fit one run, the executor escalates
  with a proposed split by folder rather than shipping a partial PR.
