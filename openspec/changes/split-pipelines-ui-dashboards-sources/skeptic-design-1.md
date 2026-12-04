## Skeptic Report — design gate (round 1, skeptic-design-1.md)

Reviewed at HEAD 0af9138a626a05653548bd65d6ca39599180be42 (planning artifacts untracked in the change dir).

### What I verified (with evidence)

- **Spawn guard:** `assert-cwd.sh` printed `READY ambient=/home/matt/Development/helio branch=task/split-pipelines-ui-dashboards-sources/HEL-1967`.
- **Scope, file list and counts.** I ran `git ls-files` over `features/dashboards`, `features/sources` and
  `'features/pipelines/ui/*/**'` through `wc -l`, filtered to files over 400 lines, and excluded `.snap`/`.json`. The
  result is `29 16300`. All 29 paths and line counts match design.md:12-38. The only other file over 400 is the
  excluded snapshot (557). No file directly in `pipelines/ui/` is over 400.
- **Test-file shape spot-check** (5 of 15). The describe and `jest.mock` counts match exactly. The header counts are
  off by one, which is only a counting convention (for example, dashboardsSlice.test 41 against the design's 42).
- **Mock pins on the component modules.** Only two tests `jest.mock` these paths:
  `PipelineDetailDialogs.memo.test.tsx:11,17`, and `PipelineDetailPage.keystrokeRenders.test.tsx:43`, which wraps
  `PipelineScheduleDialog` with `requireActual`. That matches D2's rationale for keeping components defined in their
  original files. `PipelineScheduleDialog` is `memo(function PipelineScheduleDialog...)` (:83). The other four
  components are plain `export function`.
- **dataSourceService.** There are 87 test files with `jest.mock(".../dataSourceService")`, which matches D2. It has
  32 exported functions, no module-level `const`/`let`/`function` declarations, and no exported function that calls
  another (grep loop, zero hits). Seven tests `import * as dataSourceService`, but none uses `jest.spyOn` on it. All
  of them `jest.mock` the path, so the non-configurable getters a re-export compiles to are not a risk.
- **CSS name pins.** I grepped all four basenames across frontend/e2e/scripts/docs/DESIGN/CONTRIBUTING/MISTAKES/
  .github/.husky/package.json. The working pins are exactly the ones D3/D5 name:
  - `cssHoverGating.ts:105-108`;
  - `pipelineHoverGating.css.test.ts:29,34,40`;
  - `featureHoverGating.css.test.ts:37`;
  - `elevationTokenGuard.css.test.ts:81`. The four `box-shadow: 0 0 0 3px var(--app-accent-dim);` lines are at
    DashboardList.css :82, :163, :385 and :757, as the design says;
  - `PipelineMobile.css.test.ts:13`;
  - `MobilePipelineActions.viewer.test.tsx:54`;
  - `DashboardChipRow.css.test.ts:56/70`.

  Every other hit is an import of the entry or a comment without a line number. `e2e/support/hel1735-feature-hover.ts:94`
  is a label string and never reads a file. `readCssWithImports.ts` exists and recurses.
- **Absence claims.**
  - `tokenAuditSweep.css.test.ts`, `reducedMotionScopeGuard.css.test.ts` and `sessionModuleStateAllowlist.ts` name
    none of the four stylesheets (grep exit 1).
  - None of the four stylesheets contains `prefers-reduced-motion` (exit 1).
  - No `BORDER_RADIUS_EXCEPTIONS` entry names them.
  - The only CSS guards that generate titles per file are `reducedMotionScopeGuard` and
    `motionPrimitiveLiterals.test.ts`. The latter runs over a fixed `PRIMITIVE_FILES` list that is not in scope.
- **3a/3b fixes carried over.** I read the Change Requests of all eleven prior design reports. Each is restated here:
  - the allowed-omission rule (3b r1 CR2): D4;
  - pre-declared per-file titles (3b r2): D6(a);
  - `jest.mocked` handle placement and the no-mocked-import rule for factory modules (3b r4 CR1): D4;
  - delegated-factory equivalence, including the exact two arguments (3b r4 CR2, r5): D6(b);
  - red arms 6i-6iii (3b r4 CR3, r5): D6(b);
  - an entry holds `@import` lines only (3a r2): D3;
  - stylesheet comments stay verbatim (3a r1 CR4): D3;
  - `it.each` counts as a test leaf (3a r5): D4.
- **Slice structure.** dashboardsSlice.ts has helpers at :65-116, 10 thunks at :118-422, `createSlice` at :423, and
  15 `addCase`s with no `addMatcher`. All match. That is where the blocking defect below comes from.
- **D6(e3) mechanism.** `node_modules/jest-config/build/index.js` contains `setupFilesAfterEnv` (11 hits) and no
  `setupFilesAfterEach` (0 hits). `src/test/jest.setup.ts` imports `@testing-library/jest-dom`, not
  `@testing-library/react`. So a scratch setup file appended to `setupFilesAfterEnv` registers its `afterEach` before
  RTL's auto-cleanup, and jest-circus runs same-block `afterEach` hooks in declaration order. The capture-before-cleanup
  ordering is achievable, but only through the correctly named option.
- **Non-vacuity target.** `OutputKindFields.tsx` has no test file of its own. `ls outputEditor/` lists only
  `OutputEditorSheet.*.test.tsx`.
- **Line citations into split files.** `grep -E "<name>\.(css|tsx?)(:|#L)[0-9]+"` found:
  - `e2e/hel1003...:141` (named in the design);
  - `docs/contrast-audit.md:212` (named in the design);
  - `DESIGN.md:1988` (`DashboardList.tsx:210`) and `DESIGN.md:1990` (`DashboardList.tsx:321`), which the design does
    not name. Both are already stale at base: :210 is `async function handleDuplicateDashboard`, not the Add button.
- **DatasetRowGrid feasibility under K1-K3.** The component body runs from :98 to :1023. Hooks and handlers fill
  :99-791 as contiguous `useCallback`/`useMemo` ranges (for example :256-377, :380-485 and :486-791), and the JSX is
  :796-1023. Getting it to 400 or under with K2 and K3 is plausible.

### Verdict: REFUTE

### Change Requests

1. **D2 slice class: `updateDashboardLayout` cannot move to `dashboardsThunks.ts` under D2's own rules. Decide what
   happens to it.**
   - `dashboardsSlice.ts:284`, inside `updateDashboardLayout`'s `showServerLayout` closure (thunk :257-349), calls
     `dashboardsSlice.actions.dashboardUpserted(fresh)`.
   - `dashboardsSlice` is the non-exported `createSlice` result at :423. It is defined in the file D2 keeps as the
     facade, after the thunks.
   - D2 says the thunks move verbatim. It also says the thunks module "never imports its own facade", and D2's
     helper-placement sentence (design.md:90-91) implies `updateDashboardLayout` moves with
     `isBadRequest`/`layoutNamesUnloadedPanel`/`LAYOUT_SAVE_FAILED_MESSAGE`.
   - Those rules cannot all hold for this thunk. Both verbatim options break one of them:
     - leave the text as is, which needs `dashboardsSlice` exported from the facade plus a value import of the facade
       (a cycle);
     - rewrite it to `dashboardUpserted(fresh)`, which is not verbatim and still imports the facade.
   - This is the same class of defect as 3b's round-1 CR3 (`EMPTY_OUTPUTS` selectors). Required: state the ruling
     explicitly. For example:
     - (a) `updateDashboardLayout` and its private helpers (`LayoutSaveState`, `LAYOUT_SAVE_FAILED_MESSAGE`,
       `isBadRequest`, `layoutNamesUnloadedPanel`) stay in `dashboardsSlice.ts`.
     - The other 9 thunks move.
     - Give the measured resulting line count. By my arithmetic it is about 430, so this ruling must also say what
       else moves:
       - the reducer-only helpers `keepLocalLayout`/`withKnownFlag`/`upsertDashboardById` to a sibling the facade
         imports;
       - and/or `extraReducers` builder functions that cannot reference `updateDashboardLayout` without importing the
         facade. Its `addCase` (:527) would have to stay inline between two builder calls, in order.
   - Alternatively, (b) list the one non-verbatim edit and the facade cycle as an explicit, justified exception, with
     its proof.
   - Either way, task 2.1 and D6(e2)'s slice parity must reflect the choice.
2. **D6(e3): fix the jest option name and make the non-vacuity rule satisfiable.**
   - design.md:315 says the capture file is added "via the scratch config's `setupFilesAfterEach`". That option does
     not exist: `jest-config` has 0 occurrences of it and accepts `setupFilesAfterEnv`. jest would only warn about an
     unknown option and run with no capture. Required: name `setupFilesAfterEnv`, with the scratch file appended AFTER
     `<rootDir>/src/test/jest.setup.ts`. That ordering is why its `afterEach` runs before RTL's auto-cleanup, so state
     it.
   - design.md:321-322 requires non-empty captures to "cover tests in each of the 6 components' own test files", but
     `OutputKindFields.tsx` has no test file of its own. Required: say which tests cover it, for example the
     `OutputEditorSheet.*.test.tsx` files that render each `*KindFields` group, with one non-empty capture shown per
     exported field-group component.
   - Also state that the head run covers the base run's test-file set mapped through `split-map.txt`. The head run
     must not use a fresh `--findRelatedTests` list.

### Non-blocking notes

- D5's "Known working pins" should list `DESIGN.md:1988` and `:1990` (`DashboardList.tsx:210`/`:321`). They are
  already stale at base: :210 is `handleDuplicateDashboard`, not the Add button. Say whether a citation that is
  already stale gets corrected to the cited element's new `<file>:<line>` or left alone as a historical audit record.
  The executor's grep will hit both, and "updated, with evidence the cited line's text is byte-identical" cannot be
  satisfied for a citation that was already wrong.
- K2 vs the "Forbidden" list is readable two ways. K2 moves "hook calls" generally into a helper hook, while
  "Forbidden: moving `useState`/`useReducer`/`useRef` between components" could be read as excluding state hooks from
  a K2 range. A custom hook is not a component, and D6(e2) proves the order, so I read this as allowed. One clarifying
  clause would stop an executor from forcing worse cuts in DatasetRowGrid, which declares its state hooks at :102-146.
- K2 cannot cover a range whose callbacks close over an identifier declared later in the component, because the
  parameter would be read before it is declared. Typecheck catches this, so it needs no rule. The executor should
  expect it when choosing ranges.
- `PipelineScheduleDialog.rerender.test.tsx` spies on `zones.map` to prove the timezone datalist is built once.
  Under K3's verbatim rule the memoised build stays in the parent. This is worth naming in `allowed-diffs.txt`
  review.
- Scale: 29 files and about 16.3k lines in one PR, with a new probe (e3) on top of 3b's method. The escalation path
  in the Risks section is right. The orchestrator should budget for it.
