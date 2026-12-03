## Evaluation Report — Cycle 1 (evaluation-1.md)

Reviewed: HEL-1965 (sub-wave 3a), branch `task/split-panels-files-over-400/HEL-1965`, HEAD
`7faf6dd8a06b38fc7031f0f9a908be0859564daf`, base `64a64faed9bda0b88a4309e060c816e04a363a05` (resolve-review-base.sh).
I re-ran every proof myself. Scratch output is in the main checkout's `.concertino/scratch/HEL-1947/eval1/`. Base and
head were checked out with `git worktree add --detach` and both worktrees were removed afterwards.

### Phase 1: Spec Review — PASS
Issues: none.

- AC (HEL-1965 / HEL-1947):
  - Every tracked file under `frontend/src/features/panels/` is now at or under 400 lines, except the excluded JSON
    fixture `ui/chartUnchangedPath.main.snapshot.json` (4051 lines). Checked with
    `git ls-files frontend/src/features/panels | xargs wc -l`.
  - Every new file is at or under 400 lines. The largest is `PanelDetailModal.keepEditing.test.tsx` at 370.
  - Before/after counts are in `evidence/line-counts-{before,after}.txt` and `evidence/pr-table.txt`.
  - HEL-1885: the compact pass moved into `ui/chartCompactPass.ts`. HEL-795, HEL-1695 and the PanelList half of
    HEL-1673: `PanelList.tsx` went from 589 to 354 lines.
  - The outputsService comment pointer fix is at `outputsService.ts:18` and `outputsService.test.ts:2`.
- No AC was reinterpreted. All tasks 1.1 to 5.6 are checked, and they match the commits.
- Scope: the only files touched outside `features/panels/` are:
  - the two outputsService comments;
  - the line citation at `SourcesPage.tsx:145`, which is line-neutral;
  - a new 12-line test helper, `src/test/readCssWithImports.ts`;
  - the D5 repoint in `theme/motionTokenGuard.css.test.ts`, which went from 214 to 215 lines and is not over the limit.

  No over-limit out-of-scope file grew. `focusRingTokenGuard.css.test.ts` is untouched.
- CONSTRAINTS C1-C9: all honored.
  - Commit messages all start with `HEL-1965 `.
  - The parent epic's id (the number in HEL-1947's title prefix) appears in no commit message, no added diff line and
    no changed file. I grepped all three.
  - `crossFilterTrigger.sourceScan.test.ts` was not edited. `setCrossFilter` appears only in `panelsSlice.ts` and
    `PanelInspectView.tsx` among non-test files.
  - The `--dashboard-grid-background-override` inline style stays in `PanelList.tsx`.

### Phase 2: Code Review — PASS
Issues: none blocking.

**Gates, re-run fresh in WORKTREE_PATH:** all green.
- `npm run lint`, `npm run format:check` and `npm run typecheck`: exit 0.
- Full frontend jest (3 workers): 995 suites and 11231 tests passed.
- Root jest: 122 suites and 1213 tests passed.
- `npm --prefix frontend run build`: exit 0.
- Every `check:*` script in `.husky/pre-commit` (28 of them, including `check:tokens`, `check:e2e-types`,
  `check:helio-mcp-types` and `check:openspec`): exit 0.

**D6a, jest title multiset.**
- I ran the base suite myself in a detached base worktree: 11231 tests, all passed.
- Comparing base and head with `ancestorTitles > title | status`: 0 differences globally and 0 per original file
  (grouped through `evidence/split-map.txt`).
- No head test file under `features/panels/` is missing from the map. The count is the same, 11231 = 11231.
- Script: `eval1/titles.mjs`.

**D6b, declaration parity plus the per-part, per-scope setup check.**
- I re-ran the executor's `parity.cjs` at head. All 18 split groups are OK. The only reds are the four intended D5 CSS
  repoints (`PanelGrid.css.test.ts`, `panelCardStyle.tones.test.ts`, `PanelContent.metricSecondaryText.css.test.ts`,
  `PanelContent.truncationNoteStyle.test.ts`), which matches `decl-parity-report.txt`.
- I then planted my own deletions, different from the executor's arms, in a detached head copy. Each one went red:
  - the file-level `beforeEach` deleted from `PanelCard.crossFilterServer.eqRejected.test.tsx`: "missing hook leaf";
  - a file-level `jest.mock` deleted from the same part: "missing jest leaf";
  - the re-opened describe's `beforeEach` deleted from `FormPanelView.compactCounterStale.test.tsx`: "missing hook
    leaf" at describe scope;
  - the `let allRows` declaration dropped from the eqRejected part: "neither repeated nor imported but referenced";
  - `ownDashboardsInThisFile(...)` deleted from `PanelDetailModal.imageEditorUpload.test.tsx`: "missing call leaf".
- The 15 new `features/panels/test/` helpers are clean:
  - no `jest.*` calls, hooks or mutable `let` exports;
  - no helper imports another helper or a pre-existing helper module;
  - module-level values such as `CAPTURED = Date.now() - ...` are not time-sensitive across the move, because the base
    file had no module-level fake timers.

**D6c, export surface.** I re-ran `exports.cjs` against the base worktree and against head.
- The export lists of all six original paths (name plus value/type) are identical.
- Importer lists only gained new internal modules and test helpers. No existing importer changed.

**D6e, runtime probe.** I re-ran the probe at base and head under the scratch jest config.
- After key-sorting, the results are identical: action types, thunk `typePrefix`es, `CROSS_FILTER_EQ_REJECTED`,
  every factory for every `PanelKind`, and the `@@INIT` state.
- The raw files differ only in the order the thunk exports are listed (see the first suggestion below).

**D6e2, source parity.**
- I ran a trimmed-line multiset diff for each of the six modules (base file against facade plus new modules).
- Every base line is present at head, except the lines `allowed-diffs.txt` names.
- I checked every added line against `allowed-diffs.txt`, hunk by hunk:
  - **`buildChartOption`:**
    - Range: the moved range runs from the F-026 comment through the end of `if (effectiveCompact && !isPie)`.
    - Parameters: `built, effectiveCompact, overlayApplied, isPie, measuredPieLegendOverlap, chartType` are exactly the
      locals the range reads and does not declare. `legendOpt` is declared inside the range.
    - Call site: the call sits after `applyReferenceMarks` and before `applyValueAxisSplitCap`, the same point as at
      base.
    - Constants: `COMPACT_LEGEND_*` are re-exported.
  - **`panelsSlice`:**
    - The `addCase` sequence across `addPanelLifecycleCases` and then `addPanelPageCases` is identical to base, in
      order.
    - The slice has no `addMatcher`.
    - `setCrossFilter` stays in `panelsSlice.ts`.
  - **`usePanelData`:**
    - `useRefreshQueue` is base lines 135-202 verbatim. My diff shows only the `prevFetchKeyRef` rename, the
      `startRefresh` deps `[]` -> `[prevFetchKeyRef, setErrorForKey, setRefreshToken]` (all stable), and the
      returned object.
    - It is called at the same point, before `useConsumeRestoreMarkerOnUnmount`, so hook order is unchanged.
    - `subscribeWait`'s deps gained `inFlightRef`, a stable ref.
  - **`PanelList`:**
    - Base hook order is identical. `derivePanelListGates` is pure, with no hooks, and is base 118-214 verbatim plus
      parameters and a return.
    - `usePanelListZoom` is base 216-276 verbatim.
    - `PanelListZoomWidget` and `PanelListEmptyStates` change only their props.
- No new module value-imports its own facade.

**D3 / D6f, CSS.**
- Both entries are import-only: one header comment, then the `@import` lines.
- Concatenating the parts equals the base file byte for byte, except for the one blank line between rules at each
  cut, which Prettier forbids at a part's edge (disclosed in `css-build-compare.txt`).
- Parser parity: `extractRules` in the probe is a verbatim copy of `focusRingTokenGuard.css.test.ts:471-480`.
- Built CSS, from my own `npm run build` at base and head: all 12 emitted `.css` files have identical names including
  content hashes, and are byte-identical. No `@import` survives into dist.
- Dev mode: the Vite dev server serves `PanelContent.css` and `PanelGrid.css` with the parts inlined. After removing
  comments and whitespace they equal the base files.

**D5, name pins.**
- I re-did the proof-reds myself in a detached head copy, planting a violation in a MOVED part each time:
  - a literal `180ms` in `PanelGrid.cardChrome.css`;
  - `.panel-content__metric-unit` renamed in `PanelContent.layout.css`;
  - `--tone-success` renamed in the layout part;
  - a standalone nowrap `.chart-panel__truncation-note` rule appended to `PanelContent.compact.css`.
- All five repointed readers failed: motionTokenGuard (2 tests), `PanelGrid.css.test`, metricSecondaryText,
  `panelCardStyle.tones` and truncationNoteStyle (6 failed of 34).
- `SourcesPage.tsx`'s citation `PanelList.tsx:152-156` now points at the unmount-cleanup effect.

**Standards.** CONTRIBUTING [mechanical] checks:
- No inline FQNs.
- Every file is within ~400 lines. The facades are 200-247 lines and also hold code that stayed.
- The only lint-disable is in a test file and is justified (third suggestion).

DESIGN.md [mechanical] checks: no token, spacing or component change, since the built CSS is byte-identical. DRY,
types, error handling and dead code: no new escape hatches, and the unused imports were removed from
`buildChartOption.ts`.

### Phase 3: UI Review — PASS
Issues: none.

Setup:
- Servers: `start-servers.sh` with `DATABASE_URL=jdbc:postgresql://localhost:5432/helio_hel1947` and `DB_USER`
  exported in the same command, on ports 7379/10286.
- Before each UI result I checked that no dialog was open and that the page was on port 7379.
- Seeded data: one dashboard with a bar chart, a compact (h=3) bar chart, a table, a metric (450 = sum, correct), a
  markdown panel, a text panel and a form panel, plus an empty dashboard and a share token.

Checks:
- **Happy path:** every panel renders in light and dark at desktop (1440x900, and 1100) and at 390x844 on the mobile
  stack. The compact chart is in compact mode (small axis labels, legend hidden), as expected.
- **Detail modal:** opens through "Customize". I closed it with Cancel; nothing was saved.
- **Public share view:** renders in light at 390x844 and dark at 1440.
- **Empty state:** "No panels yet" renders through `PanelListEmptyStates` on the empty dashboard.
- **Zoom widget** (the extracted `PanelListZoomWidget` / `usePanelListZoom`):
  - At 1100: zoom in gives 110%, zoom out returns to 100%, and Reset is enabled only when the level is not 100%.
  - It has `aria-label`s and is focusable.
  - It is hidden on the phone shell, by design.
- **Console:** no console errors on any tested navigation. The only errors were the 400s from my own seeding calls.
  - The public view at 390x844 logged 4 ECharts "Can't get DOM width or height" warnings. I attribute them to existing
    behaviour, not this change: `ChartPanel`, `PublicPanelGrid` and the grid JS are untouched, the CSS is
    byte-identical, and buildChartOption's unchanged-path suite passes. A base-side reproduction was not run.
- **Layout:** no horizontal overflow at 768, 1100 or 390.
- **Base comparison:** this rests on content checks, not screenshot diffs: the byte-identical built CSS, the base-equal
  dev-served CSS, the verbatim DOM producers (D6e2) and the identical jest inventory.
- **e2e (D6h):**
  - I re-derived the selection rule at base: 57 specs, the same list as `evidence/e2e-selection.txt`. The executor's
    six chunk files together cover exactly that list.
  - Logs: 32, 33, 30 (+1 skipped), 49 and 34 passed. Chunk 03 had 37 passed and 8 failed, all three of them
    keyless-backend specs (hel1743, hel1744, hel1746) whose titles say "keyless".
  - After restarting with `ANTHROPIC_API_KEY` empty per the brief's exception, the re-run passed 9/9
    (`e2e-03b.log`).
  - The failure was investigated and disclosed in `visual-e2e-notes.txt`, not silently retried.

Teardown:
- I deleted my eval user by exact id through `buildUserDeleteSql`, run with psql against the lane DB. 0 rows remain
  for the user and both dashboards.
- `stop-servers.sh` reported `STOPPED ports=7379,10286`. Both ports answer 000.

Persisted evidence (`persist-evidence.sh`), under `/home/matt/Development/helio/.concertino/runs/HEL-1947/evidence/.concertino/scratch/HEL-1947/eval1/`:
`ui-light-desktop.png`, `ui-dark-desktop.png`, `ui-light-phone.png`, `ui-dark-phone.png`, `ui-public-light-phone.png`,
`ui-public-dark-desktop.png`, `ui-light-desktop-form.png`, `ui-light-desktop-modal.png`, `ui-dark-empty.png`,
`parity-head.txt`.

### Overall: PASS

### Change Requests
None.

### Non-blocking Suggestions
- **Runtime evidence, `evidence/runtime-base.txt` vs `runtime-head.txt`.** D6(e) says the two committed files are
  "equal", but they are not byte-equal. Lines 21-68 differ: the head facade re-exports
  `updatePanel{Text,Markdown,Image,Divider,Form,OutputControls}`, `updatePanelsBatch` and `fetchPanelPage` in a
  different module-key order. The content is identical once keys are sorted (`sortjson.mjs`: RUNTIME_IDENTICAL), and I
  confirmed that independently. Nothing in the evidence says so. Add a one-line note, or commit a key-sorted
  comparison file, so a reader who diffs the two files does not see an unexplained difference.
- **`evidence/pin-red-planted.txt`.** The section for plant 1 (`180ms` in `PanelGrid.cardChrome.css`) records no
  output: its header runs straight into plant 2's output, which has no header of its own. The claim is true, because I
  reproduced it (motionTokenGuard and PanelGrid.css.test fail). The file should still show the output it claims.
- **`ui/PanelContent.chartAnnotation.test.tsx:27`.** This line carries
  `// eslint-disable-next-line @typescript-eslint/no-unused-vars -- ...` above the repeated `let capturedChartProps`.
  The D4 R-rule forces the repetition (the repeated `jest.mock` factory assigns it), and the disable has a reason. It
  is still the PR's only new lint-disable, so mention it in the PR body.
- **`allowed-diffs.txt` (PanelDetailModal).** The order-dependence note calls the hidden inter-describe
  `fetchDatasetSchemaMock` state a follow-up candidate. The orchestrator should route it through the follow-up policy.
