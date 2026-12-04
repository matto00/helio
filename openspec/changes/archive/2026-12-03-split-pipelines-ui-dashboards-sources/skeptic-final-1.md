## Skeptic Report — final gate (round 1, skeptic-final-1.md)

Reviewed HEAD `83f068389a6a35c1519d030dd567108f8f32b644`. Base `0af9138a626a05653548bd65d6ca39599180be42`,
resolved live with `resolve-review-base.sh` (exit 0). Spawn-cwd guard: `READY`. Every check below is my own fresh run.
The evaluator's reports were treated as claims to verify. Scratch is in
`/home/matt/Development/helio/.concertino/scratch/HEL-1967/skeptic/`.

### What I verified (with evidence)

- **AC: line counts.** `git ls-files` + `wc -l` over `features/dashboards`, `features/sources` and the
  `pipelines/ui/*/` subfolders finds one file over 400: the excluded snapshot
  `OutputEditorSheet.openingState.test.tsx.snap` (557). Every added or modified file is at or under 400 (largest 397,
  `PipelineMobileLayout.test.tsx`), with one exception: the out-of-scope `theme/elevationTokenGuard.css.test.ts` at 467.
  It was 467 at base, so the change there is line-neutral.
- **Behaviour preservation of module splits (verbatim check).** I wrote a script that takes each base file and checks
  that every non-import line appears in the head file plus its new siblings once whitespace is ignored
  (`skeptic/verbatim.py`). Results:
  - `dashboardsSlice.ts`: 0 lines missing.
  - `datasetRowsSlice.ts`: 0 missing.
  - `dataSourceService.ts`: 0 missing.
  - `OutputKindFields.tsx`: 0 missing.
  - `AddSourceModal.tsx`: 0 missing.
  - `DashboardList.tsx`: 0 missing.
  - `outputConfigTypes.ts`: 2 missing, both type-import specifiers that moved to `outputConfigShapes.ts:12`.
  - `PipelineScheduleDialog.tsx`: 1 missing, the `decomposeInterval` signature, now exported from the Shared module and
    re-wrapped by Prettier.
  - `OutputEditorSheet.tsx`: 1 missing, a JSX line Prettier collapsed in `OutputSheetTopFields.tsx:69`.
  - `DatasetRowGrid.tsx`: 24 missing. All are hook dependency arrays that gained only `useState` setters or `useRef`
    objects (stable identities), plus the conflict banner, now `DatasetRowGridConflict`. I compared that component
    against base `DatasetRowGrid.tsx:943-1000`: the markup is identical, and `key={conflict.rowId}` is kept at the call
    site (`DatasetRowGrid.tsx:293-300`). No dependency array lost an entry. Example: `moveActiveCellDown` went from
    `[rows]` to `[rows, setActiveCell]`.
- **The `dataSourceService` facade under jest.mock.** Production code imports `dataSourceServiceCreate`, `dataSourceServiceRows`,
  `datasetRowsThunks`, `dashboardsThunks` and the other new siblings only through their facades. The thunks import from
  `../services/dataSourceService` and `../services/dashboardService`, so a `jest.mock` of the original path still
  intercepts them. The one direct sibling import is a type-only `datasetRowsShared` import. The mock factories return
  the same `jest.fn()` shape as before. Example: `DatasetRowGridFocusAndConflictMockFactories.tsx` matches the base
  inline factory at `DatasetRowGridFocusAndConflict.test.tsx:13-19`.
- **CSS cascade.** For all four split stylesheets (DashboardList, PipelineMobile, PipelineSpine, PipelineSpineHeader),
  the entry file holds only a comment and `@import` lines. Joining the parts in import order gives the base file
  exactly, ignoring blank lines (`diff` empty, 4 of 4).
- **No guard blinded.**
  - `PIPELINE_GUARDED_FILES` now lists all six new pipeline parts. Both hover guards read each listed file with a plain
    `readFileSync`, so the parts are scanned and the empty entries add nothing.
  - The feature-wide guard walks every file not in that list, so the DashboardList parts are covered with no list
    edit.
  - The reveal allowlists were repointed to the parts that actually hold those selectors.
  - The elevation pins `{controls: 2, rows: 1, folders: 1}` sum to the base count of 4 and keep the exact-count check.
  - `PipelineMobile.css.test.ts`, `MobilePipelineActions.viewer.test.tsx` and `DashboardChipRow.css.test.ts` now read
    through `readCssWithImports`, so they still see the rules.
- **Test-split fidelity.** For every modified test file, I compared the multiset of `it`/`test` titles at base with the
  same file plus its new parts at head: all 21 match. `LiveOutputColumn` matches once its four files are taken
  together, since my glob attributed one parity part to the wrong parent. The `expect(` count over all touched test
  files and fixture/factory modules is 934 at base and 934 at head.
- **Gates (fresh).**
  - `npm run typecheck`: exit 0.
  - `npm run lint`: exit 0.
  - `npm run format:check`: exit 0.
  - Jest, 3 workers, `nice -n 19`, over every touched area (`features/dashboards`, `features/sources`,
    `features/pipelines/ui`, `elevationTokenGuard`, the hover guards, `shared/chrome`): 366 suites and 3228 tests
    passed, exit 0.
  - I did not re-run the full suite. The evaluator's 11344 = 11344 title-multiset equality is consistent with my
    per-file title and expect checks.
- **Exports importable from original paths.** Every original module keeps its public names as re-exports. Examples:
  `dataSourceService.ts:14-43`, `datasetRowsSlice.ts:21-29`, and the `outputConfigTypes.ts` re-exports. Typecheck is
  green, and no importer outside the split set changed.
- **Visual parity, both themes (my own run).**
  - Setup: servers started with `start-servers.sh` and `DATABASE_URL`/`DB_USER` exported in the same command;
    `assert-phase servers` returned `PASS`. I ran a scratch Playwright script: the executor's `shots.mjs`, copied and
    redirected to my own output directory, so no MCP browser was used.
  - Result: 54 shots at 1280x800 and 390x844, light and dark. 32 are pixel-identical to the executor's base shots. The
    per-step success/fail notes match base exactly (`NOTES-SAME`), and there were 0 page errors.
  - I checked the 22 that differ:
    - The relative "Updated" column ("3 hours ago" vs "15 seconds ago") on the sources and Add source shots.
    - The phone "not refreshed yet" line. Base itself shows it in `dashboards-phone-light`, so it is a load race in the
      base run (`skeptic/dashboards-phone-dark-pair.png`).
    - Under 25 px of noise on the pipeline/output/schedule desktop shots.
  - Coverage is real: I looked at the head shots of the output editor sheet (chart kind fields, dark), the schedule
    dialog (light) and the pipeline editor (dark).
  - Design judgment: with this little pixel drift there is no new UI to judge against DESIGN.md. Token use, components
    and spacing are untouched, as a pure refactor should leave them.
  - Servers were stopped with `stop-servers.sh` (`STOPPED ports=7399,10306`).
- **Naming rule.** The parent epic id appears in 0 commit messages and 0 added lines of the branch diff. The branch name
  is correct.
- **Debugging law:** not applicable (no bug fix).

### Verdict: CONFIRM

### Non-blocking notes
- The elevation pin is now built from a template (`DashboardList.${part}.css`), so a grep for `DashboardList.rows.css`
  will not find it. The exact-count check still fails loudly on any rename. The evaluator's cycle-1 note already
  accepts this.
- `ticket.md:33` has a stray opening backtick (the evaluator's suggestion). Fix it at archive if convenient.
- Phone pipeline sub-steps in the shot script (aggregate, output, schedule, history) fail to click at both base and
  head. So phone-width coverage of OutputEditorSheet and PipelineScheduleDialog rests on jest/DOM identity and e2e, not
  on screenshots.
