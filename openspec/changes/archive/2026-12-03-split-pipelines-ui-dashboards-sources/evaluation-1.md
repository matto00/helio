## Evaluation Report — Cycle 1 (evaluation-1.md)

Reviewed HEAD `a00754d768969451082c7437ea6253898b752c4f` against base `0af9138a6` (resolved live with
`resolve-review-base.sh`). Every gate and probe below was re-run by the evaluator, not taken from the executor's report.
Evaluator scratch output: `/home/matt/Development/helio/.concertino/scratch/HEL-1967/eval1/`.

### Independent evidence (evaluator runs)

- Gates: `npm run lint` 0, `npm run format:check` 0, `npm run typecheck` 0, `npm --prefix frontend run build` 0. Every
  pre-commit `check:*` gate exits 0 (ci-complete-needs, cloud-run-cpu, dependabot, eslint-ts-rules, helio-mcp-types,
  no-credential-leak, openspec, repo-integrity, schemas, spec-structure, test-temp-dir-hygiene, tokens). Root
  `node_modules` was missing from the worktree; the evaluator installed it with `npm ci --ignore-scripts`.
- Full frontend jest (3 workers, `--ci`): head 1061 suites, 11344 passed. A base run in a detached scratch worktree
  gave 1044 suites, 11344 passed. The two title multisets (`ancestors > title | status`) are identical: 11340 distinct
  titles on each side, 0 differences. No flake seen in either run (item 10 not reproduced).
- Snapshot `OutputEditorSheet.openingState.test.tsx.snap`: `git diff --exit-code` shows it unchanged.
- Built CSS: all 12 emitted stylesheets are byte-identical at base and head once asset hashes are stripped.
- CSS parts: joining the parts in `@import` order reproduces the base file exactly, apart from one blank line at each
  cut. The 4 entries contain only a comment and `@import` lines, with no rules.
- Export surfaces (TypeScript checker, all 10 modules, names plus `typeToString`): identical at base and head, apart
  from the order of members in 3 unions (`testConnection` config, `MetricFormat`, `isMetricFormat`). The types are the
  same. No production importer outside the split set changed. No new sibling value-imports its facade.
- Line counts: no file in scope is over 400 except the excluded snapshot (557). Every new file is under 400 (largest
  397). `elevationTokenGuard.css.test.ts` stays at 467 (base 467, line-neutral).
- eslint-disable count in `frontend/src`: 59 at base and 59 at head. No disable line was added, moved or removed.
- Epic id: absent from every commit message and from every non-openspec line added. See CR2 for the openspec files.
- Hook dependency arrays (TypeScript AST, every `useCallback`/`useEffect`/`useMemo` in base vs head component plus
  siblings): all 30 DatasetRowGrid bodies match byte-for-byte after whitespace normalisation. 24 arrays gained entries,
  none lost one, and no order changed. Every added identity is a `useState` setter or `useRef` object from
  `useDatasetRowGridState`, so all are stable. DashboardList, AddSourceModal, OutputEditorSheet and
  PipelineScheduleDialog have 0 changed arrays. K3 subcomponents call no hooks and none is wrapped in `memo`.
- D4a parity (`parity-d4a.cjs`): GREEN on all 15 originals. The evaluator also ran the three red arms the executor
  skipped, in a scratch copy, and each turned RED: arm 3 (delete the re-opened `describe("DashboardList")`
  `beforeEach` in `DashboardList.filter.test.tsx`) reported "missing hook leaf". Arm 5 (delete the file-level
  `beforeEach` in `warmListeners.laterTables.test.ts`) reported "missing hook leaf". Arm 6ii (change the arrow body of
  the `dashboardService` delegating call) reported "missing jest leaf" plus BAD. Output: `eval1/red-arms.txt`.
- Mock-identity probe (the executor substituted reasoning for it): `jest.requireMock(path).fn === handle` is true for
  all 16 handles across 4 parts (DatasetRowGridFocusAndConflict.pessimisticEdits, DashboardList.filter,
  AddSourceModal.restApi, OutputHistoryModal.chartOutputs). Red arm: re-declaring `fetchSourceRowsMock` as a fresh
  `jest.fn()` fails the probe. Factory modules import nothing.
- D6(e3) rendered-DOM identity, re-run by the evaluator on the executor's fixed file set (130 base / 136 head),
  capturing three hashes per test (fully normalised, without useId normalisation, raw). Results:
  - Base ran twice: 18 nondeterministic captures. Head compared on the rest: 1096 captures, 1056 non-empty, 0 missing,
    0 extra.
  - Fully normalised: 6 differ, all in unsplit `PipelineDetailPage.*` files. Re-run 5x base and 4x head: 0 of 314 keys
    have disjoint hash sets, so this is run-to-run noise.
  - Without useId normalisation: the only extra differences are the 13 tests that moved into new part files
    (AddSourceModal REST/CSV-lock, PipelineMobileLayout floating-run/river). This is expected, because the useId
    counter restarts per jest file. Unsplit files show no useId drift.
  - Non-vacuity: OutputEditorSheet.* captures contain each OutputKindFields group (chart 91, table 22, metric 38,
    markdown 9, simple mapping 15).
  - Verdict: D6(e3) holds and is non-vacuous.
- Visual (D6g):
  - The executor's script was re-run against the running app (lane DB, servers on 7399/10306, started with
    `DATABASE_URL` exported in the same command). Compared with the executor's base shots, 32 of 54 are identical. The
    rest are the same header-logo and pipeline-header noise that also appears between two head runs, plus the
    relative "Updated" column on the sources and Add source shots.
  - The base `dashboards-desktop-light` 155k-pixel difference does not reproduce, so it was a first-load frame.
  - `dashboard-phone-light` / `dashboards-phone-dark`: base lacks the "not refreshed yet" line in 2 of 4 phone shots.
    Head shows it 4/4 in both head runs.
  - A timing probe at head shows the line appears 300-550 ms after the chips render, because it waits for the
    pipelines and outputs fetch. So the difference is a load race in the base run. "Cold Vite compile" (the executor's
    attribution) does not explain it: `dashboards-phone-dark` was not the first phone load.
  - Extra head-only coverage: the seeded sources are `dataset`, so the base/head-identical `dataset-grid*` shots do
    cover DatasetRowGrid. Output history modal (desktop and phone, both themes) and the phone Preview tab (live output
    column) render with no page errors. The only failed requests were the pre-login `/api/auth/me` 401, the no-schedule
    404 and the evaluator's own 429s.
- e2e:
  - `hel1744-insight-panel-author-and-public-viewer.spec.ts` IS in the touched-screen selection: it references
    `output-editor-sheet__group--card`. It was run against a keyless backend (C1 exception: `stop-servers.sh`, then
    `e2e-backend.sh lane-start` with an empty key, then `start-servers.sh` reusing it). Result: 4 passed.
  - Spot re-run of hel1003, hel1080, hel1277 and the three hel1735 specs: 22 passed.
  - All servers were stopped with `stop-servers.sh`. Scratch worktrees were removed.

### Phase 1: Spec Review — FAIL
Issues:
- Every ticket AC is met: all 29 files at or under 400, exports kept, gates green, test count equal and titles kept,
  visual check in both themes.
- Driver-brief naming rule broken by committed files (CR2).
- `tasks.md` 4.3/4.4 are ticked `[x]` ("red on arms 1-5 and 6i-6iii", mock-identity probe), but the executor never ran
  arms 3, 5, 6ii or the identity probe. The evaluator has now run them and they hold, but the ticked boxes were false
  when committed (CR3).
- D5 handling of two citations that were already stale at base (CR4).
- Judgments on the executor's self-reported deviations:
  1. `appendDatasetRow` stays in the facade, and `datasetRowsShared.ts` is added. **Accepted.** The thunk dispatches
     action creators that the slice object exports, so moving it would need a value import of the facade. That cycle is
     exactly what D2's slice ruling forbids. A shared module that both sides import mirrors `dashboardsSliceHelpers.ts`.
  2. OutputEditorSheet props interface kept in the component file. **Accepted**: D2 already requires the props
     interface to stay. `useOutputSheetActions` is a valid K2 hook: verbatim range, no hooks inside, called at the same
     point.
  3. DatasetRowGrid dependency arrays. **Accepted.** Every appended identity is proven stable (see above), and no
     disable comment was added. Three appends (`handleRefresh`/`handlePrev`/`handleNext` gain
     `setBannerError`/`nextButtonRef`/`prevButtonRef`) sit in callbacks that stayed in the component. That is outside
     the literal K2 clause ("inside a moved body"), but it follows from moving the state into a K2 hook, the identities
     are stable, and they are listed in `allowed-diffs.txt`. Behaviour is unchanged.
  4. Six `jest.mock` factories left inline and two types kept in parts. **Accepted on substance.**
     - The inline factories close over test-file state (`overlays`, `captured`, `sampleState`, `sampleStateCalls`,
       `mockBodyRenders`, `mockContainerWidth`/`mockWidthListeners`). Moving them would need the D4 `requireMock`
       rewiring, which is not verbatim, while the verbatim copies satisfy D6(b).
     - The types stay because `failClosedRoleGuard` would otherwise flag them. "Never silence a guard" governs here.
     - The record is incomplete, though: `serial-check.txt:5` points at an uncommitted `split-run5.log` (CR3).
  5. `elevationTokenGuard` `Object.entries({controls: 2, rows: 1, folders: 1}).map(...)`. **Accepted.**
     - It produces the three per-part pins the design asks for, with the note text unchanged.
     - Counts verified by grep: 2, 1 and 1.
     - The guard's titles are not generated per entry, so no titles changed.
     - The red arm was re-run after the rewrite.
     - The design's own "line-neutral or shorter in an over-limit out-of-scope file" rule forces a compact form, because
       three literal entries would add about 12 lines under Prettier.
     - Cost: the part paths are now built from a template, so grepping for `DashboardList.rows.css` will not find this
       pin. The guard's exact-count test still fails loudly on any path change, so nothing is blinded. See the
       suggestion below.
  6. Missing red arms and identity probe. Run by the evaluator; all behave as the design requires (CR3 asks for them
     to be recorded).
  7. DOM identity. Satisfied and non-vacuous per the evaluator's re-run. The normalisations are sound: the useId
     counter restarts in a moved file, the probe div is a leftover from an earlier test in the same file,
     `data-indicator` is an animation state, and the paths are absolute. Unsplit files were also checked without
     useId normalisation and show no drift. The executor's committed `dom-compare.txt` does not list the 24 differing
     captures or how each was resolved (CR3).
  8. Visual. Repeated by the evaluator; see above. The difference is a load race. The executor's "cold compile"
     attribution is inaccurate but harmless.
  9. hel1744 spec: in selection; run keyless; 4 passed.
  10. Hook jest flake: not reproduced in the evaluator's base and head full-suite runs.
  11. Files created with `sed` range extraction and `cat` redirects. **Process finding**: this breaks the brief's C2
      "separate Write/Edit calls" rule. The resulting files are faithful: D4a parity GREEN, every hook body byte-equal,
      DOM and CSS identity hold. The one visible artifact of the method is CR1.

### Phase 2: Code Review — FAIL
Issues:
- **No dead code:** six new hook modules carry a stylesheet side-effect import that was copied in with the import block.
  A hook renders nothing, and each owning component already imports the stylesheet first, so these imports do nothing
  and mislead about ownership:
  - `frontend/src/features/sources/ui/useDatasetRowGridState.ts:3`
  - `frontend/src/features/sources/ui/useDatasetRowGridDerived.ts:3`
  - `frontend/src/features/sources/ui/useDatasetRowGridEditing.tsx:3`
  - `frontend/src/features/sources/ui/useDatasetRowGridActions.ts:3` (all `import "./DatasetRowGrid.css";`)
  - `frontend/src/features/dashboards/ui/useDashboardListState.ts:10` (`import "./DashboardList.css";`)
  - `frontend/src/features/pipelines/ui/outputEditor/useOutputSheetActions.ts:7` (`import "./OutputEditorSheet.css";`)

  Built CSS is unaffected (verified identical), so this is a cleanliness defect, not a behaviour change.
- Everything else passes: DRY (factories and fixtures shared per D4a), modular K1/K2/K3 cuts, no type escape hatches
  added, no new lint-disable, verbatim moves (AST body match), tests meaningful (titles and expect counts equal per
  original). The refactor is behaviour-preserving.
- Minor: `files-modified.md` omits `frontend/src/test/cssHoverGating.ts` and `frontend/src/featureHoverGating.css.test.ts`,
  both of which are edited.

### Phase 3: UI Review — PASS
Issues: none blocking.
- Happy paths render: dashboards list and dashboard, sources and Add source (all type buttons), dataset row grid
  (edit, add row), pipeline editor (spine, header, steps, output sheets, schedule), output history modal, and the
  phone layout with its Preview tab. Both themes, at 1280x800 and 390x844, against the running app.
- No page errors. The only failed requests are the expected pre-login 401 and the no-schedule 404.
- e2e: hel1744 (keyless) 4/4 passed; spot specs 22/22 passed. The executor's 91-spec run reported 0 failures.
- Subjective visual judgment is left to the skeptic.

### Overall: FAIL

### Change Requests
1. **Remove the six stray stylesheet side-effect imports** from the new hook modules:
   - `useDatasetRowGridState.ts:3`, `useDatasetRowGridDerived.ts:3`, `useDatasetRowGridEditing.tsx:3`,
     `useDatasetRowGridActions.ts:3`
   - `useDashboardListState.ts:10`
   - `useOutputSheetActions.ts:7`

   The owning components (`DatasetRowGrid.tsx:3`, `DashboardList.tsx`, `OutputEditorSheet.tsx`) keep their own
   imports. Afterwards, re-run `npm --prefix frontend run build` and the hash-stripped CSS compare (`css-build-compare.txt`)
   to show it is still identical, plus lint and typecheck.
2. **The parent epic's id is written in committed files this branch adds**, against the driver brief ("No committed file
   in this change writes the parent's id"). It appears as part of the inventory run-directory path
   `.concertino/runs/<parent id>/evidence/...` in:
   - `openspec/changes/split-pipelines-ui-dashboards-sources/design.md` (Context, prior-art paragraph)
   - `driver-brief.md` (Scope and method)
   - `ticket.md` (Agent notes, twice)

   These are orchestrator-authored planning artifacts, so the orchestrator owns the fix: reword each to e.g. "the parent
   wave's inventory run directory in the main checkout" before archive and merge.

   Note: the merged 3b archive carries the same path, which is a precedent but not a waiver. The SHA in
   `evidence/dom-base.txt` that happens to contain those digits is a hash, not a mention.
3. **Make the committed evidence match `tasks.md`**, or untick 4.3/4.4 until it does:
   - Add the three parity red arms 3, 5 and 6ii to `evidence/parity-d4a-red-arms.txt`. Either run your own, or record
     the evaluator's runs from `/home/matt/Development/helio/.concertino/scratch/HEL-1967/eval1/red-arms.txt`, naming
     the target file and lines of each mutation.
   - Add a real identity probe with its red arm to `evidence/mock-identity.txt`: per handle,
     `jest.requireMock(path).fn === handle`.
   - In `serial-check.txt:5`, replace "as listed in split-run5.log" (an uncommitted scratch file) with the explicit list
     of the six inline factories and the reason for each:
     - `react-grid-layout`, in the three PublicDashboardViewerPage.layout parts
     - `ChartRenderer`, in both OutputHistoryModal parts
     - `./LiveOutputBody` and `../../hooks/useLiveSampleState`, in both LiveOutputColumn parts
     - `ChartRenderer`, in both LiveOutputColumn.parity parts
   - In `dom-compare.txt`, list the 24 captures that differed on the first head pass and how each was resolved (the
     run counts and overlapping hash sets).
   - In `css-parser-parity.txt` (currently only "9 passed"), say what the check compares and record its required red
     arm (D6f(2): a scratch entry with imports followed by a rule).
4. **Two citations were already stale at base and were treated as live** (D5: "Any other citation found stale at base
   gets the same handling"):
   - `e2e/hel1003-actions-menu-keyboard-reach.spec.ts:141` cites `DashboardList.css:244` for `:focus-within`. Base line
     244 is `.dashboard-list__item-row .dashboard-list__button {`; the `:focus-within` rule is at base :278.
   - `docs/contrast-audit.md:212` cites `DashboardList.css:445` as a `background: var(--app-*-surface)` pairing. Base
     :445 is `font-weight` inside `.dashboard-list__delete-confirm-btn`, which has `background: transparent`.

   Keeping the line-neutral repoint is fine, since a bare `DashboardList.css:N` now names an import-only entry.
   However, `name-pins.txt:128,139` must record both as "stale at base", and both must be raised to the orchestrator as
   follow-up triage together with the `DESIGN.md:1988/1990` item.

### Non-blocking Suggestions
- `elevationTokenGuard.css.test.ts:80`: the templated part paths cannot be grepped. Add a one-line note in
  `name-pins.txt` (it already lists the pin) so a future splitter grepping `DashboardList.controls.css` knows this pin
  exists. A code change is not needed, because the exact-count test fails loudly.
- `visual-notes.txt`: replace the "cold Vite compile" explanation with the measured one. The "not refreshed yet" line
  waits for the pipelines/outputs fetch and appears about 0.3-0.55 s after the chips render, so the base run's 700 ms
  waits sometimes missed it.
- `files-modified.md`: add `frontend/src/test/cssHoverGating.ts` and `frontend/src/featureHoverGating.css.test.ts`.
- Process: the brief's C2 "separate Write/Edit calls" rule was not followed (sed range extraction and `cat` redirects).
  The output is faithful, but CR1 is exactly the kind of artifact that rule exists to prevent.
