## Context

Base: `origin/main` 64a64faed (wave 2 merged; it touched no `frontend/src` file in scope). Measured with
`git ls-files frontend/src | xargs wc -l` (files over 400): 122 files, of which 15 are not source (12 binary JPEGs,
2 JSON data fixtures, 1 generated jest `.snap`); 107 in-scope files. Owner ruling 2026-12-02: five sub-waves, one PR
each. This change is sub-wave 3a, ticket HEL-1965: every over-limit file under `frontend/src/features/panels/`.

The 26 files (lines at base):

- Source (6): `ui/PanelList.tsx` 589 (one ~550-line component function), `state/panelsSlice.ts` 580 (one
  `createSlice` call at :144-505), `hooks/usePanelData.ts` 527 (one ~390-line hook plus `replayableQuery`),
  `types/panel.ts` 520 (types plus the `empty*Config` factories and `emptyConfigForKind`), `state/panelThunks.ts` 479
  (15 `createAsyncThunk`s plus `CROSS_FILTER_EQ_REJECTED`), `ui/buildChartOption.ts` 427 (HEL-1885: compact-mode pass).
- CSS (2): `ui/PanelContent.css` 534 (imported once, `PanelContent.tsx:1`), `ui/grid/PanelGrid.css` 403 (imported by
  `PanelGrid.tsx`, `DesktopPanelGrid.tsx`, `MobilePanelStack.tsx`, `PanelGridSkeleton.tsx` and
  `features/dashboards/ui/PublicPanelGrid.tsx`).
- jest tests (18): `ui/renderers/TableRenderer.test.tsx` 1463, `ui/form/FormPanelView.test.tsx` 1262,
  `state/panelsSlice.test.ts` 1097, `ui/PanelList.test.tsx` 1073, `ui/grid/PanelGrid.test.tsx` 872,
  `ui/OutputPicker.test.tsx` 664, `ui/detailModal/PanelDetailModal.test.tsx` 656,
  `services/pipelineRunFanout.test.ts` 588, `ui/form/FormFieldControl.test.tsx` 545,
  `hooks/usePanelSortFilter.test.ts` 535, `ui/PanelCard.crossFilterServer.test.tsx` 512,
  `ui/PanelContent.test.tsx` 481, `insight/InsightPanelBody.test.tsx` 465, `ui/PanelCard.crossFilter.test.tsx` 438,
  `ui/buildChartOption.timeAxis.test.ts` 436, `hooks/usePanelData.test.ts` 425,
  `ui/PanelCardHeader.refreshFullscreen.test.tsx` 409, `hooks/usePanelData.restoreMarker.test.tsx` 409.

None of the 18 test files uses `toMatchSnapshot`/`toMatchInlineSnapshot` (checked), so no `__snapshots__` file moves.
jest maps `\.css$` to `src/test/styleMock.js` (`jest.config.cjs:11`), so jest never parses CSS; only Vite and the
tests that `readFileSync` a stylesheet see CSS text. Prior art: wave 2 (`openspec/changes/archive/
2026-12-02-split-scripts-e2e-files/`), wave 1 (`2026-12-02-split-helio-mcp-large-files/`), and the earlier
frontend splits (`2026-10-09-split-output-editor-sheet/`, `2026-10-13-split-tablerenderer-panel-followups/`).
`driver-brief.md` (this directory) binds every sub-agent.

## Goals / Non-Goals

**Goals:**
- Every tracked file under `frontend/src/features/panels/` other than `ui/chartUnchangedPath.main.snapshot.json` at or
  under 400 lines (`wc -l`, after Prettier); every NEW file at or under 400 lines.
- Zero behaviour and visual change, proven by the evidence in D6, which replaces red-first (C12) for this pure
  refactor; the gates judge the change against D6.
- Every original module path keeps its export surface; no importer outside the split files changes.

**Non-Goals:**
- Changing any test title, describe chain, hook, mock, timeout, body or assertion.
- Fixing a bug or flake found while splitting (raised to the orchestrator as follow-up triage, never fixed inline).
- Any file outside `features/panels/` that is over the limit (sub-waves 3b to 3e), except where D5 must repoint a
  name-pinned read; such an edit never makes an over-limit file longer (e.g. `theme/focusRingTokenGuard.css.test.ts`
  is 863 lines: a repoint there, if needed, is line-neutral or shorter).
- Closing or trimming HEL-1885, HEL-795, HEL-1695 or HEL-1673 (listed in the PR body and hand-back for the driver).

## Decisions

1. **Scope: 26 files; the JSON fixture is excluded.** `ui/chartUnchangedPath.main.snapshot.json` (4,051 lines) is a
   data fixture read whole by `ui/unchangedPathCases.ts:18` (`SNAPSHOT_FILE`) for
   `buildChartOption.unchangedPath.test.ts`. It is data, not source (CONTRIBUTING.md's budget is per source file), and
   splitting it changes the loader. Driver ruling, as in wave 2. The PR lists it with its count and reason.

2. **Source modules: the original path is the facade; code moves verbatim into siblings.**
   - Each of the 6 originals keeps its path and every export (value and type), re-exporting what moved. New modules
     are siblings in the same folder, named `<stem><Topic>.ts(x)` or placed in a `<stem>/` subdirectory, matching the
     nearest existing convention in that folder (e.g. `ui/` already has `chartDataOptions.ts`,
     `chartOverlayOption.ts`). No new module value-imports its facade (no cycles through the facade).
   - Module-level mutable state (caches, counters, `let` bindings, registries) stays in exactly one module.
   - Side-effect CSS imports (`import "./X.css"`) stay in the module that has them today, in the same order, so the
     bundle's CSS order cannot change through a JS move (D6(f) would catch it).
   - A react-hooks lint finding on extracted code (e.g. a ref passed as a parameter) is fixed inside the plumbing
     class and listed in `allowed-diffs.txt`, never with a lint-disable comment.
   - Moved code is verbatim except: an added `export` keyword on a moved declaration, import lines (facade
     re-export lines `export { ... } from` / `export type { ... } from` count as import lines), and comment rewordings
     where a comment cites a moved line number (listed in `evidence/allowed-diffs.txt`).
   - **`state/panelsSlice.ts`:** the `createSlice` call, `initialState`, the `reducers` map and the exported action
     creators stay in the file. `extraReducers` cases may move into functions `(builder) => void` in sibling modules,
     called inside the same `extraReducers` callback in the original order (the slice has no `addMatcher`; `addCase`
     call order is preserved end to end). Reducer key names (and so action `type` strings) are unchanged. `setCrossFilter`'s
     definition stays in `panelsSlice.ts`, and no new production module may contain the token `setCrossFilter`:
     `state/crossFilterTrigger.sourceScan.test.ts:34-38` asserts the exact list of production files that mention it
     (`panelsSlice.ts`, `PanelInspectView.tsx`), and that test is not edited. Helpers `withPendingOverlay`,
     `replacePanelFromServer`, `panelsMatchDashboard`, `buildBatchRequest` may move.
   - **`state/panelThunks.ts`:** thunks move in cohesive groups (fetch/create/delete/duplicate, per-kind content
     updates, batch and paging); `typePrefix` strings are unchanged; the facade re-exports each.
   - **`types/panel.ts`:** type groups (chart appearance and options, output controls, per-kind configs, panel union,
     batch/update shapes, cross-filter/pagination/fetch state) move to `types/panel<Topic>.ts`; the `empty*Config`
     factories and `emptyConfigForKind` stay together in one module. The facade uses `export type { ... }` for types and
     `export { ... }` for values, so `isolatedModules` builds are unaffected.
   - **`ui/buildChartOption.ts`:** HEL-1885: the compact-mode pass (the `COMPACT_LEGEND_*` constants and
     `legendSide`, :59-76, which move verbatim, and the compact pass inside the body of `buildChartOption`, about
     :334-418) moves into its own module imported by `buildChartOption.ts`. The executor fixes the exact moved line
     range first and derives the parameter list from it: the parameters are exactly the locals the moved range reads
     and does not itself declare (the round-2 skeptic found `built`, `effectiveCompact`, `overlayApplied`,
     `chartType`, `isPie`, plus `legendOpt` only if the range starts after its declaration at :342, and
     `measuredPieLegendOverlap` only if the range starts after :336; a local declared inside the range, such as
     `compactLegendShown`, moves with it), never recomputed in the new module. The
     range, the enumerated parameters and any value the caller uses afterwards are listed in `allowed-diffs.txt`; the
     result is applied at the same point; the constants stay
     re-exported from `buildChartOption.ts`. HEL-1885's own bar holds: the `buildChartOption*` suites and
     `buildChartOption.unchangedPath.test.ts` (deep-equal against the JSON fixture) pass with no test or fixture edit.
     Splitting `buildChartOption.timeAxis.test.ts` (D4) is a move, not an edit, proven by D6(b); the PR body states
     this reading of HEL-1885's AC.
   - **`ui/PanelList.tsx`:** cohesive hooks (state, effects, derived values) and presentational subcomponents move
     out; `PanelList` keeps its name, path, props and rendered DOM. Hooks are called in the same order on every render
     (a hook extracted from the body is called at the same point the code ran). The inline style that sets
     `--dashboard-grid-background-override` stays in `PanelList.tsx`, or `scripts/check-tokens.mjs:93`'s ALLOWLIST
     text is updated to name the file that now sets it.
   - **`hooks/usePanelData.ts`:** the hook's internal callbacks/effects move into helper hooks or plain functions in
     sibling modules; `usePanelData`'s signature, return shape and the order of its React hook calls are unchanged.
   - Alternative considered: moving every importer to the new paths and dropping facades. Rejected: dozens of
     importer edits for no reader benefit, and a bigger review surface.

3. **CSS: ordered parts behind the original file, cascade unchanged, importers unchanged.**
   - The original file keeps its path and becomes an import-only entry: at most one header comment, then one
     `@import "./<Stem>.<topic>.css";` line per part in source order, and NO rules. Every rule lives in a part. (An
     entry holding `@import` lines followed by rules would hide the first following rule, or a whole `@container`
     block, from `focusRingTokenGuard`'s `extractRules` (`theme/focusRingTokenGuard.css.test.ts:473-477`) and
     `test/cssHoverGating.ts`'s `parseRules` (:45-54), which take everything before the first `{` as the prelude;
     round-2 skeptic probe, `.concertino/scratch/HEL-1947/skeptic-design-2/probe-import-prelude.mjs`.) Parts are
     siblings named `<Stem>.<topic>.css`. Rules, selectors, declarations and comments move verbatim; cut points fall
     between top-level rules or `@media`/`@container` blocks, never inside one. No importer changes.
   - Each part starts with a comment or a rule, never with `@import`, so both parsers read it exactly as they read the
     base file.
   - Comments inside the split stylesheets move verbatim, including line-number citations (e.g.
     `PanelContent.css:396` citing `PanelGrid.css:28-30`): decided here, comments inside the moved CSS are NOT
     reworded, so the concatenation proof below stays exact. A stale line citation inside moved CSS is accepted and
     listed in `evidence/allowed-diffs.txt` as "left verbatim by D3".
   - Cut points never separate rules that a guard groups together: `focusRingTokenGuard` groups by
     `${relFile}::${selectorBase}` (`theme/focusRingTokenGuard.css.test.ts:500-517`), so every rule for one
     selector base (e.g. `.ui-input.panel-grid-card__title-input` and its `:focus-visible` near `PanelGrid.css:349`)
     stays in one part.
   - Proof (D6(f)): (1) the concatenation of the parts in `@import` order is byte-identical to the base file, except
     at most one header comment per part (nothing else); (2) parser parity: for both whole-tree parsers above
     (`extractRules` and `parseRules`, called the way their guards call them, on the entry plus every part), the
     multiset of extracted selector preludes (with their ancestor chains for `parseRules`) equals the one from the
     base file; this check is shown red once on an "imports followed by a rule block" entry in a scratch copy;
     (3) Vite inlines `@import`, and the production build's emitted CSS is identical at base and head.
   - Alternative: the repo's precedent, side-effect `import "./<part>.css"` lines in the importing component, as
     `PanelDetailModal.tsx:4-8` does for its split stylesheet. Rejected here because `PanelGrid.css` has five
     importers (`PanelGrid.tsx`, `DesktopPanelGrid.tsx`, `MobilePanelStack.tsx`, `PanelGridSkeleton.tsx`,
     `features/dashboards/ui/PublicPanelGrid.tsx`): five places to keep in order, and chunk-level CSS order across
     bundles is harder to prove than one inlined file. Both stylesheets use the same import-only entry for one rule.
     This is the first CSS `@import` in `frontend/src`; the built-CSS identity in proof (3) is what makes it safe.

4. **Tests: split by describe group into `<stem>.<topic>.test.ts(x)`; the original file stays as one part.**
   - Boundaries follow existing top-level `describe` blocks where they suffice. A describe too big for one part is
     RE-OPENED in each part that holds some of its tests: its header (`describe(<title>, ...`) is repeated with
     byte-identical text. Inside it, cuts fall between its nested describes where those exist, else between its
     `it`/`test` calls (a flat describe such as `OutputPicker.test.tsx`'s or `FormPanelView.test.tsx`'s "compact
     single-counter-field layout" describe), keeping the original order; tests that share state written by another
     test stay together (see below). Six files need this at base: `PanelList.test.tsx`, `PanelGrid.test.tsx`,
     `panelsSlice.test.ts`, `usePanelData.test.ts`, `OutputPicker.test.tsx`, `FormPanelView.test.tsx` (and possibly
     `FormFieldControl.test.tsx`). The original path keeps the first group, so references to the original test file
     name (e.g. `PanelList.test.tsx`, 4 hits) stay valid.
   - **What a re-opened describe repeats.** For every describe a part re-opens, and for each describe enclosing it,
     the part repeats verbatim, in place and in the original order, every hook (`beforeEach/afterEach/beforeAll/
     afterAll`), every `let`/`const` and every helper function (e.g. `renderCompact`) declared directly in that
     describe's scope that the part's tests or hooks reach (directly or through another repeated declaration).
     Describe-scoped declarations are repeated in place, never hoisted into a `test/` module, because hoisting changes
     their scope. Repeating a describe-scoped hook is always required when the original had it (a hook runs for every
     test in its scope); omitting an unreached `let`/`const`/helper is allowed and listed in `serial-check.txt`.
   - New part names must not equal any existing path, and the folder already has files of the same shape next to
     files being split (`usePanelData.crossFilter/insight/queueRefresh/remountReuse.test.tsx` beside
     `usePanelData.test.ts`; `PanelCard.crossFilter.test.tsx` beside `PanelCard.crossFilterServer.test.tsx`). So
     ownership is never parsed from names: `evidence/split-map.txt` lists every head test file under
     `features/panels/` with its base original (an unsplit file maps to itself), and every new `features/panels/test/`
     helper module with the one original it came from, committed with each batch. D6(a) and D6(b) group by this map.
   - **Repeat or move: one precedence rule** (applies at file level and in every re-opened describe):
     - (R) REPEATED verbatim in each part that needs it, byte-identical to base: every `jest.*` call (`jest.mock`
       with its factory, `jest.setTimeout`, file-level `jest.useFakeTimers`), every hook, every MUTABLE binding (a
       `let`, or any binding reassigned anywhere in the file), every declaration reached by a repeated hook or by a
       `jest.mock` factory (directly or through another R declaration), every describe-scoped declaration, and every
       top-level or describe-scoped bare call statement other than `describe`/`it`/`test` (e.g.
       `ownDashboardsInThisFile(...)`, which registers `beforeEach`/`afterEach`, `src/test/seedOwnedDashboard.ts:49-56`,
       and appears in 4 of the 18 files at base). Like hooks, bare call statements are repeated in EVERY part that
       opens their scope and are never omitted.
       Repeating a `jest.mock` the part does not need is allowed (keeps the module environment identical).
     - (M) MOVED once, verbatim, to a NEW helper module under `frontend/src/features/panels/test/` (e.g.
       `test/<stem>Helpers.tsx`): only FILE-level declarations outside (R) that two or more parts use (pure helper
       functions, immutable fixtures, constants, types). Never into a pre-existing helper module, never copied. A
       file-level declaration outside (R) used by one part stays in that part.
     - Example at base: `ui/PanelCard.crossFilterServer.test.tsx`'s `let allRows` (:47) is reassigned by the
       file-level `beforeEach` (:104-114), which reaches `smallOutputRows`, `serve`, `tableOutput`, `EQ_CAPABLE`
       (:50-102); all five are (R) and are repeated in every part. The `test/` directory is excluded from `crossFilterTrigger.sourceScan.test.ts`'s
     `productionSourceFiles` (it skips `/test/` paths); the executor checks every other repo scan for how it treats
     the new helper files (D5). `jest.mock` factories stay in the test files (hoisting is per test file).
   - Shared mutable test state (a module-level `let` reassigned in hooks, a store built once) is checked per file
     before choosing boundaries; tests that read state another test wrote stay in the same part. jest runs each file
     in its own module registry, so a split can only lose such coupling, never gain it. Recorded per file in
     `evidence/serial-check.txt`.

5. **Name pins are searched before each file moves, and repointed, never blinded.**
   - Before moving any file, grep its basename and path (and the selectors/identifiers a guard keys on) across
     `frontend/`, `scripts/`, `e2e/`, `.github/`, `package.json`, `.husky/`, `DESIGN.md`, `CONTRIBUTING.md`,
     `MISTAKES.md`, `docs/`; record each hit and how it is handled in `evidence/name-pins.txt`.
   - **Known working pins (planning search; the executor's search may find more):**
     - `ui/PanelContent.css` is read by `ui/PanelContent.metricSecondaryText.css.test.ts:10`,
       `ui/PanelContent.truncationNoteStyle.test.ts:10` and `ui/panelCardStyle.tones.test.ts:25`.
     - `ui/grid/PanelGrid.css` is read by `ui/grid/PanelGrid.css.test.ts:8` and
       `theme/motionTokenGuard.css.test.ts:168-171` (asserts no literal duration in that one file).
     - `theme/focusRingTokenGuard.css.test.ts:777` builds a synthetic key `features/panels/ui/grid/PanelGrid.css::...`
       in a mutation arm described as "a hand-built group mirroring PanelGrid.css's shape"; the executor confirms
       whether any real exemption or allow-list in the focus-ring guard (or any other CSS guard) keys on a
       `PanelContent.css`/`PanelGrid.css` path plus selector, and if one does, the key follows the selector to its part.
     - `state/crossFilterTrigger.sourceScan.test.ts:34-38` (see D2): satisfied by keeping `setCrossFilter` in
       `panelsSlice.ts`; not edited.
     - `scripts/check-tokens.mjs:93` (see D2, PanelList).
     - `ui/unchangedPathCases.ts:18` reads the JSON fixture (unchanged).
     - `shared/session/sessionResetGuard.test.ts` keys module-level state as `file#identifier` and skips `test/`
       directories. None of the 6 source modules has state it detects today; the D2 verbatim rule keeps it so, and
       the executor confirms it stays green with no edit.
     - `focusRingTokenGuard`'s `${relFile}::${selectorBase}` grouping (see D3 cut-point rule).
     - Line-number citations into files being split: `ui/renderers/columnFormatting.test.ts:99`
       (`usePanelData.ts:87-92`), `features/sources/ui/SourcesPage.tsx:145` (`PanelList.tsx:193-197`),
       `utils/README.md:17`, `features/panels/README.md:3-5`, `types/models.ts:7`.
   - A test or guard that reads a moved file's TEXT by path is a working reference: it is repointed to read the entry
     plus every part, concatenated in cascade (or source) order, with the same assertion. Each repointed read is shown
     red once: plant the violation it guards against in a MOVED part, the test fails, revert
     (`evidence/pin-red-<test>.txt`). A whole-tree CSS guard that globs every stylesheet already scans new parts; the
     executor confirms each such guard's glob picks the parts up (and that no part trips a guard the original did not).
   - Comment and doc references: only LINE-NUMBER citations into a split file are updated (to name the part and its
     new lines), in binding docs (`DESIGN.md`, `CONTRIBUTING.md`, `MISTAKES.md`, the READMEs) and in code comments
     OUTSIDE the split stylesheets (inside them, D3 keeps comments verbatim). A reference that names an entry file
     with no line number (e.g. "`PanelGrid.css` sets ...") stays true, because the entry still contains or imports
     every rule and re-exports every symbol, and is left alone; this keeps edits out of out-of-scope over-limit files
     such as `shared/ui/DataGrid.css`. A line-citation edit in a file outside `features/panels/` is line-neutral.
     Historical records (`docs/contrast-audit.md`, `docs/superpowers/**`, `openspec/changes/archive/**`) are left alone.

6. **Evidence (replaces red-first, C12).** Base evidence is captured and committed BEFORE any source edit. Proof
   scripts live in the main checkout's `.concertino/scratch/HEL-1947/`; outputs are committed as `.txt` under
   `openspec/changes/split-frontend-src-files/evidence/`. Base-side files are read with `git show 64a64faed:<path>`
   or from a `git worktree add --detach` checkout under scratch, removed when done (C13); never a copied tree.
   - (a) **jest title inventory.** Full frontend suite with `--json` (3 workers, `nice -n 19`) at base and head. Reduce
     each `assertionResults` entry to `ancestorTitles > title | status`, drop the file. The two multisets are equal
     (`evidence/jest-titles-compare.txt`), totals per status equal, head count >= base count. Also grouped per
     ORIGINAL file via `evidence/split-map.txt` (D4; never by parsing names) and equal per group, so no test moves
     between originals. Base must be fully green; any base failure is reported before splitting starts.
   - (b) **Declaration-level parity for the 18 test files.** A TypeScript-AST script flattens base and head (the
     original plus its parts plus any new helper module) recursively through `describe` callbacks, loops and `if`
     blocks to leaf statements (`it/test(...)`, hooks, helper/const declarations, `jest.mock`), keys each leaf by the
     source text of its enclosing describe/loop headers, and compares the multisets of (scope chain,
     whitespace-normalised leaf source). The multiset is computed over the DEDUPLICATED head: for each (original,
     scope chain), a setup leaf (hook, `jest.*` call, bare call statement other than `describe`/`it`/`test` such as
     `ownDashboardsInThisFile(...)`, describe- or file-scoped declaration) that appears in several
     parts counts once provided every copy is byte-identical to the base text (a non-identical copy fails); test leaves
     (`it`/`test`) are never deduplicated, so a duplicated or lost test fails. Allowed differences: import lines, an
     added `export` on a moved helper, and any listed comment rewording.
     `expect(` counts per original file over test, hook and helper bodies are equal. Grouping is by
     `evidence/split-map.txt`.
     **Per-part, per-scope setup check:** because a check over all parts cannot see a part that drops a mock or hook
     while another part keeps it, the script also checks EACH part on its own, for EACH scope the part opens (the file
     level and every describe it re-opens): the set of that scope's setup leaves in the part (every
     `jest.mock`/`jest.doMock`/`jest.unmock`, `jest.setTimeout`, `jest.useFakeTimers`, every `beforeEach/afterEach/
     beforeAll/afterAll`, every bare call statement other than `describe`/`it`/`test`, every `let`/`const`/function
     declaration directly in that scope) equals the original scope's set, where a file-level (M) declaration (D4)
     counts as present in a part when the part imports it from a helper module that `split-map.txt` maps to the same
     original. A hook or bare call statement is never omitted (D4), and an (R)
     declaration must be repeated, never imported (an (R) declaration found only in a helper module fails). A
     declaration that is neither repeated nor imported is an omission, allowed only when listed per part and scope in
     `evidence/serial-check.txt` with its reason (no test or hook in that part reaches it); any unlisted difference
     fails. Deduplication for the multiset check is per part copy: N byte-identical copies of a setup leaf across N
     parts count as the one base leaf, while two identical leaves that already shared one scope at base stay two.
     Shown green on one split file with a re-opened describe and red five times, each in a scratch copy: (1) drop
     one `expect` inside a moved helper, the multiset check reports it; (2) delete one file-level `jest.mock` from one
     part while another part keeps it, the per-part check reports it; (3) delete a re-opened describe's `beforeEach`
     from one part while another part keeps it, the per-scope check reports it; (4) delete one needed declaration
     from a part that neither repeats nor imports it, the per-part check reports it; (5) delete
     `ownDashboardsInThisFile(...)` from one part of a file that has it, the per-part check reports it
     (`evidence/decl-parity-*.txt`).
   - (c) **Export surface.** For each of the 6 source modules, the TypeScript checker's export list of the original
     path (name, and whether it is a value or type-only) is equal at base and head (`evidence/exports-compare.txt`).
     The same script lists every non-test importer of each original path; the count of importer files changed by
     this PR is zero (or each change is listed and justified).
   - (d) **Gates.** `npm run typecheck`, `npm run lint` (zero warnings), `npm run format:check`, full frontend jest,
     `npm run build`, and every root `npm run check:*` script the pre-commit hook runs, all green at head.
   - (e) **Runtime identity where cheap.** `panelsSlice`'s action `type` strings, the thunks' `typePrefix`es, the
     `types/panel.ts` factories' return values for every `PanelKind`, and `panelsReducer(undefined, { type: "@@INIT" })`
     are captured by a probe test file that lives in scratch (`.concertino/scratch/HEL-1947/probe/`) and runs under a
     jest config in scratch whose `rootDir` is the lane worktree's `frontend/`, which copies the repo config's
     preset, `moduleNameMapper` and setup files, and whose `roots`/`testMatch` point at the probe (nothing written
     inside the worktree). It runs in the lane worktree at base (before any edit, task
     1.4) and again at head; outputs committed as `.txt` and equal.
   - (e2) **Source-module parity.** Verbatim class: `panelThunks.ts` and `types/panel.ts` (multiset of top-level
     declarations across the facade plus its new modules equals base, apart from D2's allowed differences). The
     slice: compared at leaf level, the `reducers` map entries plus each `addCase(` call's text from `addCase(`
     onward, in order across the `extraReducers` callback and the builder functions in their call order, equal to
     base; the builder-function shells and their call lines are pre-declared allowed differences, and the helpers
     (`withPendingOverlay`, etc.) are in the verbatim multiset. Plumbing class: `PanelList.tsx`, `usePanelData.ts`
     and `buildChartOption.ts` (its compact branch reads the function's locals, D2), where extraction necessarily adds
     plumbing (a function's or hook's parameters and returned value, a subcomponent's props, the call that replaces
     the moved code); every extracted body is verbatim apart from that plumbing, every top-level declaration not
     extracted from (e.g. `legendSide`, `COMPACT_LEGEND_*`, `replayableQuery`) is in the verbatim multiset, and each
     plumbing change is listed hunk by hunk in `evidence/allowed-diffs.txt` for the evaluator and skeptic to check
     line by line.
   - (f) **CSS identity.** Per D3: the part-concatenation check for both stylesheets, and the production build
     (`npm run build` in the lane worktree at base, before any edit (task 1.4), and again at head; build output
     goes to the build's normal ignored `dist/` and the hash-stripped CSS is saved to scratch) emits CSS whose content is identical
     after removing asset hash names (`evidence/css-build-compare.txt`). Any difference stops the work and is
     reported.
   - (g) **Visual spot-check, both themes, against the RUNNING app** (lane DB `helio_hel1947`, `start-servers.sh`
     with `DATABASE_URL` exported in the same command, the lane's own ports): a dashboard with output panels
     (chart incl. a compact chart, table, metric), a text/markdown panel, a form panel, the panel detail modal, at
     desktop width and at 390x844 (the mobile panel stack imports `PanelGrid.css`), light and dark, plus the public
     share view (`PublicPanelGrid` imports `PanelGrid.css`). Screenshots and notes in scratch; the evaluator does the
     same comparison against base behaviour.
   - (h) **e2e covering the touched screens.** Specs selected by a recorded rule: every `e2e/*.spec.ts` whose text
     references `PanelList`, `panel-grid`, `panel-content`, `panel-card`, the dashboard grid, the form panel, the
     table/chart renderers or the panel detail modal (the exact grep and resulting list in `evidence/e2e-selection.txt`),
     run with Playwright 2 workers total, lane DB exported in the same command. Failures are compared by title with
     C11; an unlisted failure is investigated, never retried into green silently. CI runs the full suite.

7. **Line counts and order of work.** `evidence/line-counts-before.txt` and `-after.txt` (whole `frontend/src`, the
   driver's command), and the PR body's before/after table (file, before, after, resulting parts), as AC1 requires.
   Work in committed groups (source modules; CSS; tests in batches of about six) so a resumed executor continues from
   the last commit. The pre-commit hook runs on every commit (never `-n`). The outputsService comment fix (proposal)
   lands in the first group.

## Clarifications from the confirming design gate (round 5 notes)

These tighten D4/D6(b) without changing any decision:

- Any call whose callee is rooted at `it`/`test` (`it.each(...)(...)`, `test.each`, `.skip`, `.only`, `.todo`) is a
  TEST leaf, never a bare setup call. `it.each` appears in 6 of the 18 files at base.
- The per-part, per-scope setup check compares the ORDERED sequence of setup leaves in each scope (it must be a
  subsequence of the base order, with omissions only as D4 allows), not just the set.
- A file-level declaration that reaches an (R) declaration is itself (R) (e.g. `FormPanelView.test.tsx`'s
  `renderReady` reads `fetchDatasetSchemaMock`, which the describe's `beforeEach` reaches); record any such case in
  `serial-check.txt`.

## Risks / Trade-offs

- [Extracted hook changes React hook-call order, e.g. a conditional early return before the new hook] -> D2 rule;
  D6(a) full suite plus D6(g)/(h) exercise every panel kind.
- [CSS cascade changes when a rule moves] -> D3 cut-point rule plus D6(f) built-CSS identity.
- [A guard reads a moved file by path and silently passes on the now-shorter text] -> D5 repoint with proof red.
- [A split test part loses a `jest.mock` or file-level hook and still passes for the wrong reason] -> D4 repeat rule
  and D6(b)'s per-part setup check (shown red on a planted deletion).
- [A new non-test module mentions `setCrossFilter`] -> the sourceScan test fails; D2 keeps it in the slice.
