## Skeptic Report — final gate (round 1, skeptic-final-1.md)

Reviewed HEAD `7faf6dd8a06b38fc7031f0f9a908be0859564daf` on `task/split-panels-files-over-400/HEL-1965`. The base is
`64a64faed9bda0b88a4309e060c816e04a363a05`, resolved live with `resolve-review-base.sh` (exit 0); it equals
`merge-base HEAD origin/main`. The deliverable is HEL-1965 (sub-wave 3a); telemetry is filed under HEL-1947.

I derived everything below myself. I read the executor's and evaluator's evidence only as claims. My scratch is in the
main checkout under `.concertino/scratch/HEL-1947/skeptic-final-1/`. I compared base and head through `git worktree add
--detach` checkouts under scratch (node_modules symlinked, not copied) and removed both afterwards.

### What I verified (with evidence)

**Acceptance criteria (HEL-1965 and HEL-1947, as they apply to 3a)**
- **Line counts.** `git ls-files frontend/src/features/panels | xargs wc -l` shows one file over 400 lines: the excluded
  JSON fixture `ui/chartUnchangedPath.main.snapshot.json` (4051). No file this PR adds is over 400.
  - `motionTokenGuard.css.test.ts` is 215 lines.
  - `SourcesPage.tsx` is 260 lines at both base and head, so that edit is line-neutral.
  - Before and after counts are recorded in `evidence/line-counts-*.txt` and `pr-table.txt`.
- **HEL-1885.** The compact pass now lives in `ui/chartCompactPass.ts` (`applyCompactMode`). I checked it line by line
  below.
- **PanelList (HEL-795, HEL-1695's split part, HEL-1673's PanelList half).** `PanelList.tsx` is down to 354 lines,
  across 4 sibling modules.
- **outputsService comment fix.** `outputsService.ts:18` and `outputsService.test.ts:2` now name
  `helio-mcp/src/contextBuild.ts`.
- **Public exports keep their paths.** I wrote my own TS-checker script (`exports.cjs`). For all six original module
  paths, base and head export identical names with the same value/type kind (1, 33, 3, 62, 16 and 7 exports).
  - The only importer files the diff touches outside `features/panels` are the two outputsService comments and the
    `SourcesPage.tsx` line citation.
- **Gates, re-run fresh at HEAD:**
  - `npm run typecheck`, `npm run lint` (`--max-warnings=0`) and `npm run format:check` all exit 0.
  - Full frontend jest (3 workers, nice 19): 995 suites and 11231 tests passed, rc 0.
  - `npm run build`: rc 0.
  - All 28 `check:*` scripts that `.husky/pre-commit` runs: 0 failures.

**D6a: jest title multiset, re-derived independently**
- My head run, reduced to `ancestorTitles > title | status`, is identical to the committed base inventory once both are
  sorted. That is 11231 tests, all passing.
- I did not rely only on the committed base file. I ran base jest myself in a detached base worktree, over
  `src/features/panels` plus `src/theme` and `src/test`: 295 suites and 3531 tests passed.
- I then grouped by ORIGINAL file through `split-map.txt` (`pergroup.mjs`): 272 originals and 3264 tests on each side,
  with 0 groups differing. No head test file is unmapped.

**D6b: declaration parity, independent AST scripts (not the executor's `parity.cjs`)**
- **`setupcheck.mjs`.** For every split group (18 originals, 2 to 5 parts each):
  - every file-level setup leaf (each `jest.*` call, hook, bare call such as `ownDashboardsInThisFile(...)`, and `let`)
    is present byte-identically (after whitespace normalisation) in EVERY part;
  - no part carries a setup leaf that base did not have;
  - nothing was lost. Result: `bad 0`.
- **`testcheck.mjs`.** I compared the multiset of `it`/`test` leaves, keyed by describe chain plus full normalised
  source text: 475 test leaves in the split groups, 0 groups differing. Test bodies moved verbatim.
- **`declcheck.mjs`.** Every non-import, non-call declaration at file or describe scope, across parts plus
  `features/panels/test/` helpers with `export ` stripped, matches base exactly: `bad 0`. There are no new
  declarations and none was lost.
- I did not re-plant D6b's five red arms. The evaluator planted five different deletions and reported each red. My
  scripts are a second, independent green measurement, not a red one.

**D6e2: source modules, read hunk by hunk** (`linediff.sh`, a trimmed-line multiset, plus reading the diff)
- **buildChartOption → chartCompactPass**
  - The moved range is verbatim, from the F-026 comment through the end of `if (effectiveCompact && !isPie)`.
  - The parameters are exactly the locals the range reads and does not declare: `built`, `effectiveCompact`,
    `overlayApplied`, `isPie`, `measuredPieLegendOverlap` and `chartType`. `legendOpt`, `compactLegendShown` and the
    other range locals moved with it. Typecheck proves no caller reads them afterwards.
  - The call stands at the same point: after `applyReferenceMarks`, before `applyValueAxisSplitCap`.
  - `COMPACT_LEGEND_CLEARANCE_*` are re-exported. `legendSide` and `COMPACT_LEGEND_ITEM_SIZE_PX` stay unexported, as at
    base.
  - The only other change is four imports removed from `buildChartOption.ts` because they are now unused.
- **panelsSlice**
  - The only missing or added lines are imports, the builder-function shells, the `export` added to the moved
    `PanelsState`, `withPendingOverlay` and `replacePanelFromServer`, and `})` becoming `});` at the chain split.
  - The `addCase(...)` sequence, extracted in order across the slice, `panelsLifecycleCases.ts` and
    `panelsPageCases.ts`, is identical to base: 22 cases, same order.
  - `extraReducers` calls `addPanelLifecycleCases(builder)` then `addPanelPageCases(builder)`. There is no
    `addMatcher`.
  - `setCrossFilter` appears in production only in `panelsSlice.ts` and `PanelInspectView.tsx`.
- **panelThunks and types/panel.** Only import and re-export lines differ; every declaration line is present.
- **usePanelData → useRefreshQueue**
  - The body is verbatim except for `prevFetchKey.current = null` becoming `prevFetchKeyRef.current = null`, and the
    `startRefresh` dependencies going from `[]` to `[prevFetchKeyRef, setErrorForKey, setRefreshToken]`.
  - All three of those are stable: a `useRef` object and two raw `useState` setters (`usePanelData.ts:52-58`). So the
    memoised identities of `startRefresh`, `refresh`, `queueRefresh` and `drain` are unchanged.
  - `subscribeWait` gained the stable `inFlightRef`.
  - Hook order: `prevFetchKey`, `refreshToken` and `errorForKey` are declared before the `useRefreshQueue` call. The
    call stands where base lines 135-202 stood, immediately before `useConsumeRestoreMarkerOnUnmount`, and contains the
    same 6 `useRef`, 1 `useState`, 5 `useCallback` and 1 `useEffect`.
  - No lint-disable was used.
- **PanelList**
  - The hook-call sequence (`grep` of `use*(`) is identical through `useCallback` (base :108).
  - `derivePanelListGates` is base 117-214 verbatim and contains no hooks.
  - `usePanelListZoom` is base 216-276 verbatim (`diff -w` shows only the wrapper, imports and return). It is called
    before the two effects, which stayed in `PanelList`, as at base.
  - `PanelListZoomWidget` renames only the handler props. `PanelListEmptyStates` turns the
    `{contentGateOpen ? … : null}` expression into its return value.
  - The `--dashboard-grid-background-override` inline style is still in `PanelList.tsx:205`, matching
    `scripts/check-tokens.mjs:93`.

**D3 / D6f: CSS**
- Both entries are import-only: one header comment and two `@import` lines.
- `cat part1; echo; cat part2` is byte-identical (`cmp`) to the base `PanelContent.css` and to the base `PanelGrid.css`.
- I ran `npm run build` myself at base and at head. All 12 emitted `.css` files have identical names and identical
  sha256.
- I did not re-run parser parity (`css-parser-parity.txt`). The byte-identical concatenation, plus import-only entries
  whose parts each start with a rule or comment, makes it follow.

**D5: name pins, the new `src/test/readCssWithImports.ts` helper and the five repointed readers**
- I read the helper. It replaces each `@import "./x.css";` line, recursively and in order, with the part's text.
- I grepped every `readFileSync`/`readdirSync`/`readCssWithImports` reader and every quoted `PanelContent.css` or
  `PanelGrid.css` string in `frontend`, `scripts`, `e2e`, `.github` and `.husky`. The only text readers are the five
  repointed tests. Every other hit is a prose comment with no line number, which D5 leaves alone.
- **My own proof-red, in a detached head copy:**
  - I planted a `180ms` rule in `PanelGrid.cardChrome.css`, renamed `--tone-success` and `.panel-content__metric-unit`
    in `PanelContent.layout.css`, and appended a standalone nowrap `.chart-panel__truncation-note` rule to
    `PanelContent.compact.css`.
  - All five repointed suites failed (6 tests): `motionTokenGuard.css.test.ts`, `PanelGrid.css.test.ts`,
    `panelCardStyle.tones.test.ts`, `PanelContent.metricSecondaryText.css.test.ts` and
    `PanelContent.truncationNoteStyle.test.ts`.
  - After reverting, they are green in the full run.

**Parent-epic id.** The number in HEL-1947's Linear title prefix appears in no commit subject or body
(`git log base..HEAD`), no added diff line, no changed file at head, not in the untracked `evaluation-1.md`, and not in
the branch name. All hit counts were 0.

**UI (D6g), against the running app.**
- Setup:
  - `start-servers.sh` with the lane DB exported in the same command; `assert-phase.sh servers` printed PASS.
  - Before use I checked that the shared browser had no open dialog and was on about:blank, then used port 7379 only.
  - Seed: a throwaway user, the `ops` persona template (table, line chart and bar chart Outputs), plus markdown and
    text panels.
- What I looked at:
  - Desktop 1440 in light (sk-light-desktop-tall) and dark (sk-light-desktop, which was in fact dark, and
    sk-dark-desktop-tall), plus the phone stack at 390x844 in dark (sk-dark-phone).
  - The card chrome, titles, footers, table, charts, markdown, text and zoom widget look correct and on-pattern in
    both themes.
  - The extracted zoom widget works: zoom in gives 110% and enables Reset, and Reset returns to 100%.
  - No console errors on my navigations after login.
- Pixel diffs against base are unnecessary. The built CSS is byte-identical and every DOM producer moved verbatim
  (above).
- Teardown:
  - I deleted the user by exact id with `buildUserDeleteSql` via psql on `helio_hel1947`; 0 rows remain for the user
    and the dashboard.
  - `stop-servers.sh` printed `STOPPED ports=7379,10286`.
  - Persisted: `/home/matt/Development/helio/.concertino/runs/HEL-1947/evidence/.concertino/scratch/HEL-1947/skeptic-final-1/{sk-light-desktop-tall,sk-dark-desktop-tall,sk-dark-phone,sk-light-desktop}.png`.

**e2e (D6h).** I did not re-run the 57-spec selection. The touched code is proven equivalent at the title, declaration,
export, source-line and built-CSS levels above, and the evaluator independently re-derived the selection and read the
logs. I rely on that, together with the full CI e2e run on the PR.

### Judgement of the executor's declared departures

1. **CSS parts joined by one blank line.** Not a departure in substance. Base had a blank line between those two rules;
   Prettier only forbids it at a part's edge, and the concatenation with that blank line restored is `cmp`-equal to
   base. Built CSS is identical. Accepted.
2. **`useRefreshQueue` rename and dependency additions.** Forced by `react-hooks` lint on the extracted hook. The rename
   is local. The added dependencies are a ref object and `useState` setters, all stable, so memo identities and effect
   re-runs are unchanged. This is fixed without a lint-disable, as D2 requires. Accepted.
3. **`eslint-disable-next-line @typescript-eslint/no-unused-vars` in `PanelContent.chartAnnotation.test.tsx:27`.** D4's
   (R) rule requires repeating the `let` the repeated `jest.mock("./ChartPanel")` factory assigns. In this part it is
   only assigned, never read, so the disable is the honest minimum. It is in a test, carries a reason, and does not
   touch the react-hooks rule D2 forbids disabling. CONTRIBUTING.md has no ban on it. Accepted; name it in the PR body.
4. **PanelDetailModal "form panel" order dependence.** I confirmed it at base.
   - The form-panel tests rely on `fetchDatasetSchemaMock`'s resolved value, set by the first `PanelDetailModal`
     describe's `beforeEach`. jest.config sets no `resetMocks`/`clearMocks`, so the value persists.
   - The intervening "Image editor upload" describe only resets `uploadImageMock`, and the "divider panel" describe never
     touches `fetchDatasetSchemaMock`.
   - So in the `keepEditing` part (describe 1 re-opened with its `beforeEach`, then divider, then form) the form tests
     see exactly the state they saw at base. Removing the image-editor describe from before them changes no state they
     read.
   - This preserves behaviour and masks nothing: the tests are just as green and just as coupled as before. Splitting
     the group out on its own would have broken the coupling (it would fail, or pass for the wrong reason).
   - Keeping the coupling and reporting it was the right call. It is a valid follow-up candidate: the form describe
     should set up its own schema mock. It is test hygiene, not a product bug.
5. **e2e insight/ask failures under the ambient model key.**
   - The 8 failing tests are in three keyless-backend specs (hel1743, hel1744, hel1746) whose premise is
     `ANTHROPIC_API_KEY` unset. `start-servers.sh` inherits the ambient key.
   - The diff touches no insight/ask frontend, no backend, and no CSS byte.
   - Re-running them keyless through the brief's own `e2e-backend.sh lane-start` exception is the documented procedure,
     it was disclosed, and the evaluator read the logs.
   - Environmental and correctly handled. Accepted.

### Verdict: CONFIRM

### Non-blocking notes
- PR body: state that `PanelContent.chartAnnotation.test.tsx:27` carries the PR's only new lint-disable, and why.
- Route the PanelDetailModal hidden inter-describe mock dependency (departure 4) through the follow-up policy. The fix
  is a `beforeEach` in the form-panel describe that sets `fetchDatasetSchemaMock`.
- `evidence/runtime-base.txt` and `runtime-head.txt` differ only in thunk key order. A one-line note would stop a
  reader from seeing an unexplained diff (the evaluator noted this too).
- The evaluator's ECharts "Can't get DOM width or height" warnings on the public phone view were not attributed against
  base. This change cannot cause them (byte-identical CSS, untouched grid and chart JS), but they could be checked
  against main separately.
