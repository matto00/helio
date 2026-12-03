## Skeptic Report — design gate (round 1, skeptic-design-1.md)

Deliverable: HEL-1965 (sub-wave 3a, features/panels). Reviewed at HEAD 64a64faed9bda0b88a4309e060c816e04a363a05
(the base; no commits yet, change dir untracked).

### What I verified (with evidence)

- **Spawn guard:** `assert-cwd.sh` printed `READY ambient=/home/matt/Development/helio branch=task/split-panels-files-over-400/HEL-1965`.
- **Inventory (D1/design Context):** I ran `git ls-files frontend/src/features/panels | xargs wc -l` and filtered for files over 400 lines. The result is 27 files: the 4,051-line JSON fixture plus 26 others totalling 16,389 lines (`26 16389`). The file names and line counts match design.md exactly (6 source, 2 CSS, 18 tests). The whole of `frontend/src` has 122 files over 400 lines, which matches the design. HEL-1965 (Linear) states 26 files and 16,389 lines, which also matches.
- **Fixture exclusion (D1):** `ui/unchangedPathCases.ts:18` is `export const SNAPSHOT_FILE = "chartUnchangedPath.main.snapshot.json";`. Confirmed.
- **No snapshots in the 18 test files:** a `toMatch(Inline)?Snapshot` count over all 18 returned 0 for every file. Confirmed.
- **jest config (Context):** `frontend/jest.config.cjs` uses `preset: "ts-jest"`, `testMatch` `src/**/*.test.ts(x)`, and `"\\.(css)$": "<rootDir>/src/test/styleMock.js"` (line 11). Confirmed.
- **sourceScan (D2):** `crossFilterTrigger.sourceScan.test.ts:34-39` asserts exactly `["features/panels/state/panelsSlice.ts", "features/panels/ui/PanelInspectView.tsx"]`. `productionSourceFiles` skips `/test/` paths. `setCrossFilter` is a key in the `reducers` map (exported at `panelsSlice.ts:506-522`), so keeping `reducers` in the file satisfies the test. Confirmed. The slice has no `addMatcher` at all (only `.addCase` at :276-475). The design's "every addCase precedes every addMatcher" is harmless but vacuous.
- **Slice line budget:** `reducers` is :147-273, `extraReducers` is :274-504, and the helpers are :105-124. With extraReducers moved out, the file lands at roughly 350 lines, so D2 is feasible.
- **Name pins listed in D5:** I checked every one by grep. `PanelContent.metricSecondaryText.css.test.ts:10`, `PanelContent.truncationNoteStyle.test.ts:10`, `panelCardStyle.tones.test.ts:25`, `PanelGrid.css.test.ts:8`, `motionTokenGuard.css.test.ts:168-171`, `focusRingTokenGuard.css.test.ts:777` (synthetic key only; no real pin or allowlist entry names PanelGrid/PanelContent) and `check-tokens.mjs:93` all match. The repo grep found nothing else reading these files' text in `e2e/`, `.github/`, `.husky/` or `scripts/`.
- **Whole-tree scanners the design does not name:**
  - `shared/session/sessionResetGuard.test.ts` keys module state as `file#identifier`. None of the 6 source modules has state its detector flags (I grepped the top-level `let/const` in each). Its walker skips `test/` directories. No break, but D5 should name it (note below).
  - `focusRingTokenGuard` groups rules by `${relFile}::${selectorBase}` (:500-517). `PanelGrid.css:349-350` holds a `:focus-visible { outline: none }` on `.ui-input.panel-grid-card__title-input`. A cut that separates that group's rules would fail loudly, not silently.
  - `elevationTokenGuard`, `motionTokenGuard` and `tokenAuditSweep` have no PanelContent or PanelGrid entry, and their count floors are `> 100` files.
- **CSS (D3):** neither stylesheet has `url(`, `@layer` or `@charset`. PanelGrid's top-level at-rules are `@media`/`@container` (:79-395), and PanelContent's are `@container` (:315-468). No `frontend/src` stylesheet uses `@import` today, so this would be new to the repo. Vite inlines CSS `@import` by default, so the D6(f) built-CSS compare can actually detect a cascade reorder.
- **Facade typing (D2):** tsconfig sets neither `isolatedModules` nor `verbatimModuleSyntax`. Vite/esbuild still transpiles per file, though, so D2's `export type {}` rule for type re-exports is necessary. `npm run build` in D6(d) would catch a miss.
- **Test-helper placement (D4):** `features/panels/test/` does not exist yet, and `features/home/test` and `features/sources/test` are prior art. ESLint's relaxation of `no-require-imports` covers only `**/*.test.*` and `frontend/src/test/**` (`eslint.config.cjs:123`). The only bare `require(` calls in the 18 files are inside `jest.mock` factories (`PanelList.test.tsx:25`, `PanelGrid.test.tsx:42`), and D4 keeps those factories in the test files, so this is fine.
- **outputsService comment fix:** `outputsService.ts:18` and `outputsService.test.ts:2` name `helio-mcp/src/context.ts`, while `fetchAllOutputs` and `buildWorkspaceContext` are in `helio-mcp/src/contextBuild.ts:85,127`. Confirmed.
- **buildChartOption (D2/HEL-1885):** the compact pass is code INSIDE `export function buildChartOption` (:112-~420). It reads the function's locals (`built`, `effectiveCompact`, `overlayApplied`, `legendOpt`, `chartType`) at :343-420. `legendSide` (:64) and `COMPACT_LEGEND_*` (:59-61) are top-level.

### Verdict: REFUTE

Scope, inventory, the sourceScan handling, the CSS approach and the name-pin list all hold up against ground truth.

The evidence plan has three defects that matter for a refactor that has replaced red-first with D6:

- One gap would let a behaviour change through.
- One proof goes red by construction on a correct split. That is the "explain away an unlisted difference" failure mode the wave-2 design rounds removed.
- One grouping rule is ambiguous.

A fourth defect is a direct contradiction between D3/D6(f) and D5 that the executor will hit. All four fixes are text-only.

### Change Requests

1. **D6(b) cannot detect a part that is missing a file-level `jest.mock` or hook, which is the risk the design says D6(b) covers (Risks bullet 4).** D6(b) compares MULTISETS of leaves keyed by scope chain, and D4 allows extra per-part repeats of file-level `jest.mock`, `jest.setTimeout` and file-level hooks.
   - Take a base file with one file-level `jest.mock(X)` split into parts p1 and p2. If p1 repeats it and p2 omits it, the head multiset has one copy, which equals base. D6(b) passes even though p2's tests now run against the real X.
   - The same applies to a file-level `beforeEach`/`afterEach` such as the `HTMLDialogElement.prototype.showModal` stub at `PanelList.test.tsx:15-22`.
   - Required: add a per-part check to D6(b). For each part, the set of file-level setup leaves (every `jest.mock`/`jest.doMock`, `jest.setTimeout`, file-level hook, and the file-level declarations those reference) must equal the original's set.
   - Any intentional omission must be listed per part in `evidence/serial-check.txt` with the reason: no test in that part reaches the mocked module or hooked state.
   - Show this check red once by deleting one file-level `jest.mock` from a part in a scratch copy.
   - Update the Risks bullet so it names this check.

2. **D6(e2) is red by construction for `buildChartOption.ts` and `panelsSlice.ts`.** D6(e2) requires those files' top-level declarations to be verbatim "apart from D2's allowed differences", which are only an added `export`, import lines and listed comment rewordings.
   - `buildChartOption.ts`: HEL-1885's move takes the compact branch out of the BODY of `export function buildChartOption` (:343-420, which uses the function's locals). That necessarily rewrites the `buildChartOption` declaration (a call replaces the branch) and adds a new function with parameters and a return value. This is the same class of change as the "plumbing" D6(e2) already concedes for `PanelList.tsx`/`usePanelData.ts`.
   - `panelsSlice.ts`: moving `.addCase` chains into `(builder) => void` sibling functions rewrites the `const panelsSlice = createSlice({...})` declaration, and adds new top-level function shells.
   - Required: move `buildChartOption.ts` into D6(e2)'s plumbing class. Its extracted compact body must be verbatim apart from parameter and return plumbing, listed hunk by hunk in `evidence/allowed-diffs.txt`. `legendSide`, the `COMPACT_LEGEND_*` constants and every other top-level declaration stay under the verbatim multiset.
   - For the slice, define the comparison at leaf level: the `reducers` map entries, plus each `addCase(` call's text from `addCase(` onward, in order across the extraReducers callback and the builder functions in call order. Add the builder-function shells and the call lines to the pre-declared allowed differences.
   - State that facade re-export lines (`export { … } from`, `export type { … } from`) count as import lines.

3. **D6(a)'s per-original grouping ("a part maps back to its original stem") is ambiguous in this folder.** Existing unsplit files already use the `<stem>.<topic>.test` shape that D4 gives new parts. Examples: `usePanelData.crossFilter/insight/queueRefresh/remountReuse.test.tsx` next to the to-be-split `usePanelData.test.ts` and `usePanelData.restoreMarker.test.tsx`, and `PanelCard.crossFilter.test.tsx` next to `PanelCard.crossFilterServer.test.tsx`. Mapping by stem merges these groups, so a test could move between two originals undetected. A chosen topic could also collide with an existing file name.
   - Required: commit an explicit map (`evidence/split-map.txt`: every head test file → its base original; unsplit files map to themselves). D6(a) and D6(b) group by that map, not by name parsing.
   - Add a rule that a new part's name must not equal any existing path.

4. **D3/D6(f) contradict D5 on comments inside moved CSS.** D5 requires code comments that cite a moved selector's file or line to be updated. One such comment is inside a stylesheet being split: `PanelContent.css:396` cites `` `PanelGrid.css:28-30` ``, and those lines will move to a PanelGrid part. D3 and D6(f), however, require the part concatenation to be byte-identical to base, "except the @import lines and at most one header comment per part".
   - Required: let D6(f)'s concatenation check also accept comment rewordings listed in `evidence/allowed-diffs.txt`. Built CSS is unaffected, because the minifier strips comments.
   - Alternatively, state that line-cited comments inside the split stylesheets stay as they are. Either way, decide it in the design, not mid-execution.

### Non-blocking notes

- **Add these to D5's known-pin list** so the executor's search does not have to rediscover them:
  - `shared/session/sessionResetGuard.test.ts`, keyed `file#identifier`. It is not tripped today because the 6 modules have no detected state, and the D2 verbatim rule keeps it that way.
  - `focusRingTokenGuard`'s `${relFile}::${selectorBase}` grouping. Keep `.ui-input.panel-grid-card__title-input`'s rules (PanelGrid.css around :349) in one part.
  - Line-cited comments: `renderers/columnFormatting.test.ts:99` (`usePanelData.ts:87-92`), `features/sources/ui/SourcesPage.tsx:145` (`PanelList.tsx:193-197`, outside panels, so line-neutral), `utils/README.md:17`, `features/panels/README.md:3-5` and `types/models.ts:7`.
- **D5 vs D3 on references to an entry stylesheet:** comments elsewhere that name `PanelGrid.css`/`PanelContent.css` without a line number stay true, because the entry still includes every part. Consider limiting the mandatory comment updates to line-number citations, which would keep edits out of the out-of-scope over-limit files (`DataGrid.css`, `theme.css` and others). As written, D5 forces many cross-tree comment edits.
- **D6(e) probe:** running a probe from the MAIN checkout's scratch against the worktree's modules depends on module resolution from outside `rootDir`. Since C3 captures base evidence before any edit, the probe could run at base and head in the lane worktree via a scratch-located jest config with `rootDir` set to the worktree's `frontend/`. The same simplification applies to D6(f): tasks 1.4 builds the base CSS before edits, while D6(f) says the base build happens in a detached worktree. Align the two texts.
- **"every addCase precedes every addMatcher":** this is vacuous here (there are 0 `addMatcher`s). It can be dropped or kept.
- **HEL-1885's "no test edits" AC:** splitting `buildChartOption.timeAxis.test.ts` is a move. The design records this reading, and the PR body should state it too.
- **Size:** 26 files, five proof tools and the e2e/visual work is a lot for one sonnet run, though wave 2 delivered a comparable load. The design's committed groups make resumption cheap. Reusing wave 2's decl-parity tooling, if it still exists in scratch, would cut risk.
