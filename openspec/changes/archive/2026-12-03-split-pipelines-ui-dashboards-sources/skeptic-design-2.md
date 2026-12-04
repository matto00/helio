## Skeptic Report — design gate (round 2, skeptic-design-2.md)

Reviewed at HEAD 0af9138a626a05653548bd65d6ca39599180be42. The planning artifacts are untracked in the change
directory.

### What I verified (with evidence)

- **Spawn guard.** `assert-cwd.sh` printed `READY ambient=/home/matt/Development/helio
  branch=task/split-pipelines-ui-dashboards-sources/HEL-1967`.

- **Round-1 CR1 (the `updateDashboardLayout` cycle) is genuinely resolved, not reworded.**
  - The ruling is in design.md:86-111. `updateDashboardLayout` and its four private helpers stay in the facade. The
    other 9 thunks move to `dashboardsThunks.ts`. The 4 reducer helpers move to `dashboardsSliceHelpers.ts`.
    `extraReducers` stays inline.
  - I read the whole of `dashboardsSlice.ts`:
    - The only reference to the slice object inside a thunk is `dashboardsSlice.actions.dashboardUpserted(fresh)` at
      :284, inside `updateDashboardLayout`. None of the 9 moved thunks references the slice object or a facade-only
      identifier.
    - `fetchDashboards` uses `getMostRecentDashboardId`, which goes to the helpers module.
    - The helper functions reference only `Dashboard`, never `DashboardsState`.
    - The thunks module needs only `RootState` as a type, as the base file does. So no runtime cycle through the
      facade is needed.
  - **The line count is measured, not estimated.** I built a simulated facade in
    `/home/matt/Development/helio/.concertino/scratch/HEL-1967/skeptic-design-2/dashboardsSlice.sim.ts`:
    - It keeps only the imports the remaining code needs, and adds the helpers import, the 9-thunk import and the
      9-thunk re-export.
    - It keeps base lines :37-58 (state and `initialState`), :222-343 (`updateDashboardLayout` with its helpers and
      JSDoc) and :423-608 (`createSlice` and the exports).
    - `npx prettier --stdin-filepath ... | wc -l` gives **378**, which is at or under 400. The design's "~385" is
      conservative, and its "measure, escalate if over 400" fallback is in place.
  - No test spies on or mocks either slice module, so the facade re-exports carry no interception risk. A grep for
    `jest.(mock|spyOn|requireActual)(...dashboardsSlice|datasetRowsSlice)` across `src` returned 0 hits.
  - `datasetRowsSlice.ts` :98-247 contains no `datasetRowsSlice.` (grep exit 1), so its thunks can all move.
  - tasks.md 2.1 and D6(e2) both carry the ruling: 9 thunks, 4 helpers, the thunk that stays, and parity "wherever
    they now live".

- **Round-1 CR2 (D6(e3)) is resolved.**
  - **Option name.** design.md:339-344 now names `setupFilesAfterEnv`, appended AFTER
    `<rootDir>/src/test/jest.setup.ts`. That matches `jest.config.cjs:8`.
  - **Ordering.** `jest.setup.ts` imports `@testing-library/jest-dom`, `outputFreshness` (whose only import is
    `sessionReset`) and `networkGuard`. None of them imports `@testing-library/react`. So the scratch root-level
    `afterEach` is registered before RTL's auto-cleanup, and jest-circus runs same-block `afterEach` hooks in
    registration order. The stated mechanism holds.
  - **`OutputKindFields` coverage.** It is now required from the `OutputEditorSheet.*.test.tsx` files per exported
    group, and any group no capture shows is reported. That is satisfiable:
    - `OutputKindConfigCard.tsx:19-25` imports all five groups and renders `ChartKindFields`, `TableKindFields` and
      `MetricKindFields` at :97, :147 and :166.
    - `OutputEditorSheet.test.tsx` mocks only `httpClient`, so the real components render.
  - **Head file set.** The set is fixed once at base in `evidence/dom-files-base.txt` and mapped through
    `split-map.txt`. A fresh related-tests list is explicitly forbidden (design.md:345-349).

- **Round-1 non-blocking notes are all addressed.**
  - The stale `DESIGN.md:1988/1990` citations are now listed and ruled "left, follow-up triage" (design.md:279-283).
    I re-confirmed they are stale: `DashboardList.tsx:210` is `async function handleDuplicateDashboard`, and :321 is
    `: []),`.
  - K2 state hooks are explicitly allowed (design.md:143-145).
  - The rule against closing over an identifier declared later is stated.
  - The `PipelineScheduleDialog.rerender` memo rule is stated (design.md:146-148).

- **No new defect introduced by the revisions.**
  - Neither design.md nor tasks.md contains a TODO or TBD.
  - `.openspec.yaml` has `skip_specs: true`, which is consistent with "no spec delta" for a structure-only change.
  - The only other ticket id in design.md is the wave run-evidence path. That is the sub-waves' own parent wave
    ticket, not the forbidden epic id. Both archived sub-waves (3a and 3b) carry the same path in committed files.

### Verdict: CONFIRM

### Non-blocking notes

- design.md:92-97 is off by a few lines in several citations. None of them changes the outcome.

  | What | Design says | Actual |
  | --- | --- | --- |
  | `updateDashboardLayout` | :257-349 | thunk :257-342, its JSDoc :246-256 |
  | The four helpers | :223-256 | :222-244 |
  | `repairDashboardLayout` | starts :351 | JSDoc starts :344 |
  | Helper block | :65-116 | leading comments start at :59 |

  - The executor should move each declaration together with its leading comment or JSDoc. D2 says "whole top-level
    declarations", and the e2 parity check compares the moved text, which includes leading comments.
  - The moved total is therefore about 183 + 59 lines, not 177 + 52, so the facade comes out smaller.
- `recentVisitsListeners.ts:17`'s "SEVEN reducers" counts writers of a field, not entries in `reducers`. Nothing
  that writes there moves out of the facade, so the comment stays as true as it is at base.
- D6(e3) captures: any describe-level `afterEach` that unmounts or cleans up runs before the root-level capture, so
  those tests capture an empty body at both base and head. This does not break identity. The non-vacuity count and
  the per-module minimums already guard against a mostly-empty probe.
