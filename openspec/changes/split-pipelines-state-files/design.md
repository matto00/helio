## Context

Base: `origin/main` a6aaa3a54 (sub-wave 3a, HEL-1965, merged; it touched no file in this scope). Scope rule (sub-wave
3b): every tracked file over 400 lines (`wc -l`) under `frontend/src/features/pipelines/{state,hooks,types,services}/`
plus the files directly in `frontend/src/features/pipelines/ui/` (not its subfolders, which are sub-wave 3c), JSON
excluded. Measured with `git ls-files` + `wc -l` at a6aaa3a54: 20 files, 16,818 lines (the ticket's 16,819 at
64a64faed; HEL-1643 removed one line from `PipelineDetailPage.test.tsx`). No over-limit file elsewhere in
`features/pipelines/` outside `ui/` subfolders (`evaluator/`, `utils/`, top level: none).

The 20 files (lines at base), all paths under `frontend/src/features/pipelines/`:

- Source (8): `state/stepNarrowing.ts` 877 (`OP_TYPES`/`STEP_ICONS` tables, `defaultConfigFor`, `makeStep` with
  module `let stepCounter`, ~25 `*ConfigOf` narrowing helpers), `types/pipelineStep.ts` 838 (config interfaces, the
  `PipelineStep` union, wire shapes; types only), `hooks/useStepCardState.characterization.fixtures.ts` 836 (test data
  tables `EXPECTED_KEYS`, `HANDLER_CASES` :105-557, `EMIT_CASES`, `ALL_CASES`, `RESYNC_ROWS`; imported by tests only),
  `state/outputsSlice.ts` 464 (helpers, 8 thunks, one `createSlice` with `reducers` + `extraReducers`, selectors),
  `services/pipelineService.ts` 437 (~35 independent async API functions plus normalizers), `state/pipelineDraft.ts`
  431 (pure overlay model; already re-exports from `draftOps`, `jsonEqual`), `hooks/usePipelineDraft.ts` 411 (one
  ~370-line hook), `state/pipelinesSlice.ts` 404 (one `createSlice`, 34 `addCase`s; thunks and state already split out
  to `pipelinesThunks*`/`pipelinesState`, re-exported).
- CSS (1): `ui/PipelineDetailPage.css` 799 (imported once, `ui/PipelineDetailPage.tsx:13`; 8 `@media (hover: hover)`
  blocks, one `@media (max-width: 430px)`, one `@media (max-width: 768px), (pointer: coarse)`).
- jest tests (11): `ui/PipelineDetailPage.test.tsx` 3992 (398-line file-level header, one 2,000-line top-level describe
  with 4 nested describes, 18 more top-level describes), `state/pipelinesSlice.test.ts` 1489 (22 top-level describes),
  `state/stepNarrowing.test.ts` 831 (9), `ui/PipelineDetailPage.draftMode.test.tsx` 805 (7),
  `ui/PipelineDetailPage.spineEditing.test.tsx` 769 (9), `ui/PipelineDetailPage.spine.test.tsx` 741 (8),
  `ui/PipelineDetailPage.createPlacement.test.tsx` 681 (1; 344-line header), `ui/PipelineDetailPage.draftCreate.test.tsx`
  611 (1; 291-line header), `ui/PipelineDetailPage.switch.test.tsx` 581 (1), `ui/PipelineDetailPage.runHistory.test.tsx`
  414 (1), `hooks/usePipelineDetailPage.analyze.test.tsx` 407 (1).

None of the 11 test files calls `toMatchSnapshot`/`toMatchInlineSnapshot` (the six "Snapshot" hits in
`PipelineDetailPage.test.tsx` are UI copy, "Snapshot replaced: N rows"), so no `__snapshots__` file moves. jest maps
`\.css$` to `src/test/styleMock.js`, so only Vite and the tests that read a stylesheet by path see CSS text.

Prior art, binding as the method: sub-wave 3a's archived change
`openspec/changes/archive/2026-12-03-split-frontend-src-files/` (design D1-D7 and its round-5 clarifications, confirmed
by a design gate after five rounds) and its proof scripts in the main checkout's
`.concertino/runs/HEL-1947/evidence/scratch/` (`exports.cjs`, `parity.cjs`, `split-tests.cjs`, `reduce-titles.mjs`,
`compare-titles.mjs`, `css-digest.mjs`, `linediff.mjs`, `pr-table.mjs`, `sortjson.mjs`), plus
`frontend/src/test/readCssWithImports.ts`. This design restates every rule it relies on, so it can be judged on its
own; where it adds to 3a it says so. `driver-brief.md` (this directory) binds every sub-agent.

## Goals / Non-Goals

**Goals:**
- Every tracked file in scope other than `state/__fixtures__/nodeCapabilitiesParity.json` at or under 400 lines
  (`wc -l`, after Prettier); every NEW file at or under 400 lines.
- Zero behaviour and visual change, proven by D6 (which replaces red-first for this pure refactor).
- Every original module path keeps its export surface; no importer outside the split files changes.

**Non-Goals:**
- Changing any test title, describe chain, hook, mock, timeout, body or assertion.
- Fixing a bug or flake found while splitting (raised to the orchestrator as follow-up triage).
- `features/pipelines/ui/` subfolders (sub-wave 3c) or any other over-limit file; a name-pin edit outside scope never
  makes an over-limit file longer (it is line-neutral or shorter).

## Decisions

1. **Scope: 20 files; the JSON fixture is excluded** (driver ruling; data read whole by its test, not source). The PR
   lists it with its count and reason.

2. **Source modules: the original path is the facade; code moves verbatim into siblings.**
   - Each original keeps its path and every export (value and type), re-exporting what moved. New modules are siblings
     in the same folder named `<stem><Topic>.ts(x)` (the folder's convention: `pipelinesThunks.ts`,
     `pipelinesState.ts`, `draftOps.ts`, `draftOutputs.ts`). No new module value-imports its facade (no cycle through
     the facade); a new name must not equal any existing path.
   - Module-level state stays in exactly one module. **Session-guard pins:** `shared/session/sessionModuleStateAllowlist.ts`
     keys `features/pipelines/state/stepNarrowing.ts#stepCounter`, `#AI_STEP_KINDS` and
     `features/pipelines/state/outputsSlice.ts#EMPTY_OUTPUTS`. These identifiers stay in their current files (so
     `makeStep`/`isTempStepId` stay with `stepCounter`, `isAiStepKind`/`requiresCompleteConfigForCreate`/
     `isCompleteAiStepConfig` stay with `AI_STEP_KINDS`, `EMPTY_OUTPUTS` stays in `outputsSlice.ts`). Any other
     column-0 declaration `sessionResetGuard.test.ts` detects in a moved range is reported before moving, never
     silently added to the allowlist; the guard stays green with no allowlist edit.
   - Moved code is verbatim except: an added `export` on a moved declaration, import lines (facade re-export lines
     `export { ... } from` / `export type { ... } from` count as import lines), and comment rewordings where a comment
     cites a moved line number (each listed in `evidence/allowed-diffs.txt`). A react-hooks lint finding on extracted
     code is fixed in the plumbing and listed in `allowed-diffs.txt`, never with a lint-disable comment.
   - **Verbatim class** (moves whole top-level declarations only): `stepNarrowing.ts` (the `*ConfigOf` helpers and
     `DEFAULT_SECONDARY_INPUT` move in groups, e.g. per-op narrowing vs. tables/defaults; `OP_TYPES`, `STEP_ICONS`,
     `DEFAULT_STEP_ICON` may move as one table module), `types/pipelineStep.ts` (config interfaces vs. step union vs.
     wire/response shapes; `BasePipelineStep` is non-exported and moves with the step interfaces that extend it;
     the facade uses `export type { ... }`), `useStepCardState.characterization.fixtures.ts` (`HANDLER_CASES` is one
     ~455-line array: it is split into consecutive verbatim element ranges in sibling modules, e.g.
     `HANDLER_CASES_A`/`_B` exported from `useStepCardState.characterization.handlerCases*.ts`, and the facade keeps
     `export const HANDLER_CASES: HandlerCase[] = [...A, ...B]`; element order and every element's text are unchanged;
     this facade line and the two part-array shells are listed in `allowed-diffs.txt`; `ALL_CASES` stays defined as
     today; `SECONDARY` (:103) is read by elements at :515-537, so it moves to the part module that holds those
     elements, or to a shared sibling both import, and the facade re-exports it; the `HandlerCase` interface (:91) moves to that same shared sibling, which the part modules and the facade import and the facade re-exports as a type; no part imports the facade), `services/pipelineService.ts` (functions move by resource group: pipelines/steps, runs/history/analyze/
     preview, permissions/schedule/shape/catalog; `normalizePipelineStep`, `normalizeRunRecord`,
     `EMPTY_ASSERTION_SUMMARY`, `normalizeSchedule` move with their callers; the `outputFreshness` invalidation imports
     move with the functions that call them), `state/pipelineDraft.ts` (overlay builders `with*` vs. compare/signature
     helpers vs. `toDraft*` conversions).
   - **Network mocks pin `pipelineService`:** 91 test files (design gate round 1 count; at least 10 factory-less
     automocks, 13 `requireActual` spreads; the only internal API-to-API call at base is `fetchPipelines ->
     getPipelines`, :31, which stays in one module) `jest.mock("…/services/pipelineService", …)`,
     several with `...jest.requireActual(...)` spreads. A function moved to a sibling module and re-exported by the
     facade is still mocked through the facade ONLY when the caller imports it from the facade. So no production
     module may import a moved API function from its new sibling path: every production importer keeps importing from
     `services/pipelineService` (zero importer changes, D6c), and the sibling modules never call each other's moved
     functions directly except where the base file already called that function internally (each such internal call
     is listed in `allowed-diffs.txt` with a note on whether any test mocks that function; if a test does, the call
     stays in one module with its callee so mock interception is unchanged, or the split point moves). The same
     rule applies to `outputsSlice`/`pipelinesSlice` thunks that tests mock by module path (the executor greps
     `jest.mock(` for each original path and records the result in `name-pins.txt`).
   - **`state/outputsSlice.ts` and `state/pipelinesSlice.ts` (slices):** the `createSlice` call, `initialState`
     reference, the `reducers` map and the exported action creators and reducer stay in the file. `extraReducers` cases
     may move into functions `(builder: ActionReducerMapBuilder<State>) => void` in sibling modules, called inside the
     same `extraReducers` callback in the original order, so `addCase` call order is preserved end to end (neither slice
     uses `addMatcher`). Reducer key names and so action `type` strings are unchanged. For `outputsSlice.ts` the
     thunks (:111-238) move to `outputsThunks.ts` (about 336 lines left in the slice); the private helpers
     (`extractErrorMessage`, `previewFailureMessage`, `capabilitiesCacheKey`) move with their only callers or to one
     shared sibling. The selectors stay in `outputsSlice.ts` (design gate round 1, CR3): `selectOutputsForPipeline`,
     `selectOutputsForStep` and `selectOutputsByStepId` read the session-pinned `EMPTY_OUTPUTS`, and no new module may
     value-import its facade. `outputsSlice.ts` keeps its import of `draftSaveRunPending`/`submitPipelineRun` from
     `./pipelinesSlice` if any of its remaining cases use them, and no new module creates an import cycle
     `pipelinesSlice -> outputs*` (the base comment at :20-24 states that direction is cycle-free; it stays true).
   - **Plumbing class:** `hooks/usePipelineDraft.ts`. Cohesive internal callbacks/effects move into helper hooks or
     plain functions in sibling modules (`usePipelineDraft<Topic>.ts`); `usePipelineDraft`'s signature, its return
     object (key set and order), `DRAFT_BLOCK_REASON`, `OutputsStatus` and `PipelineDraft` are unchanged, and the order
     of its React hook calls is unchanged (a hook extracted from the body is called at the point the code ran; no
     conditional before it). Extraction necessarily adds plumbing (parameters, returned values, the replacing call);
     every extracted body is otherwise verbatim and each plumbing hunk is listed in `allowed-diffs.txt` for line-by-line
     review. Parameters are exactly the locals/refs/setters the moved range reads and does not declare.
   - Alternative considered: moving importers to new paths and dropping facades. Rejected: dozens of importer edits,
     a larger review surface, and it would re-route `jest.mock` interception.

3. **CSS: ordered parts behind the original file, cascade unchanged, importer unchanged** (3a D3, restated).
   - `ui/PipelineDetailPage.css` keeps its path and becomes an import-only entry: at most one header comment, then one
     `@import "./PipelineDetailPage.<topic>.css";` line per part in source order, and NO rules (an entry with rules
     after `@import` lines hides the first rule from the prelude-based parsers `theme/focusRingTokenGuard.css.test.ts`
     `extractRules` and `test/cssHoverGating.ts` `parseRules`). Parts are siblings named `PipelineDetailPage.<topic>.css`;
     each starts with a comment or a rule, never `@import`. Rules, selectors, declarations and comments move verbatim
     (comments inside the stylesheet, including stale line citations, are NOT reworded; listed as "left verbatim by
     D3"). Cut points fall between top-level rules or `@media` blocks, never inside one, and never separate rules a
     guard groups together (`focusRingTokenGuard` groups by `${relFile}::${selectorBase}`: every rule of one selector
     base, including its `:focus-visible` and its `@media (hover: hover)` variant, stays in one part).
   - **Guard-partition pin (new vs 3a):** `test/cssHoverGating.ts` exports `PIPELINE_GUARDED_FILES` (the pipeline
     page's nine stylesheets), read file by file by `features/pipelines/ui/pipelineHoverGating.css.test.ts` and
     EXCLUDED by the feature-wide glob guard `featureHoverGating.css.test.ts` ("the three guards partition every
     stylesheet with no gap"). Every new part is added to `PIPELINE_GUARDED_FILES` (the entry stays listed), so each
     part is checked by exactly the guard that checked the original and by no other; the "nine stylesheets" comment
     is updated to the new count, in `cssHoverGating.ts:95` and in `featureHoverGating.css.test.ts:17`. Any test that
     asserts the list's length or contents is updated in the same edit.
   - **Token-guard pins (design gate round 1, CR1):** `theme/tokenAuditSweep.css.test.ts:62` lists
     `features/pipelines/ui/PipelineDetailPage.css` in its explicit `SWEPT_FILES` list, and its `SPACING_BASELINE`
     (:184-186) pins `gap: 4px` at that file's lines 182, 240 and 396. After the split the entry holds no rules, so the
     sweep would pass vacuously. Required handling: every part is added to `SWEPT_FILES` (the entry stays listed); each
     baseline entry is re-pinned to `<part>:<new line>` with evidence (`evidence/baseline-repin.txt`) that the line's
     text is byte-identical to the base line; no baseline entry is deleted or added; proof red once by planting an
     off-scale spacing literal (`gap: 7px;`) in a moved part (`evidence/pin-red-tokenAuditSweep.txt`).
     `theme/elevationTokenGuard.css.test.ts:281` pins `border-radius: 4px;` (count 1, at `PipelineDetailPage.css:252`)
     in `BORDER_RADIUS_EXCEPTIONS`: its `file` follows the declaration to its part, the count is re-verified at 1, and
     the guard is shown red once by planting a second `border-radius: 4px;` in that part
     (`evidence/pin-red-elevationTokenGuard.txt`). Both edits are listed in `name-pins.txt` and `allowed-diffs.txt`.
     Proof: `pipelineHoverGating` red once with a non-hover selector planted inside a part's `@media (hover: hover)`
     block, and `featureHoverGating` shown NOT to scan the parts (its scanned-file list printed before/after).
   - Proof (D6f): (1) the concatenation of the parts in `@import` order is byte-identical to the base file, except at
     most one header comment per part; (2) parser parity: `extractRules` and `parseRules`, called as their guards call
     them, over entry plus parts, yield the same multiset of selector preludes (with ancestor chains for `parseRules`)
     as the base file, shown red once on a scratch "imports followed by a rule" entry; (3) the production build's
     emitted CSS is identical at base and head after stripping asset hash names.
   - Alternative (side-effect `import "./part.css"` lines in `PipelineDetailPage.tsx`, the `PanelDetailModal.tsx:4-8`
     precedent): viable with one importer, but rejected for consistency with 3a's proven entry pattern and because the
     entry keeps every text-reading guard's path valid via `readCssWithImports`.

4. **Tests: split by describe group into `<stem>.<topic>.test.ts(x)`; the original file stays as one part** (3a D4
   plus its round-5 clarifications, restated).
   - Boundaries follow top-level `describe` blocks where they suffice. A describe too big for one part is RE-OPENED in
     each part that holds some of its tests, its header repeated with byte-identical text; inside, cuts fall between
     nested describes, else between `it`/`test` calls, keeping order. `PipelineDetailPage.test.tsx`'s 2,000-line
     `describe("PipelineDetailPage", ...)` is the main case. The original path keeps the first group, so references
     by name (`networkGuard.ts:35`, comments in `usePipelineDetailPage.analyze.test.tsx:9,220`,
     `addPipelineStepConfigParity.test.tsx:16`, `classifyRequestError.test.ts:6`) stay valid. New names must not
     equal an existing path (the folder already has many `PipelineDetailPage.<topic>.test.tsx` files); ownership is
     never parsed from names: `evidence/split-map.txt` lists every head test file in scope with its base original (an
     unsplit file maps to itself) and every new helper module with its one original.
   - **Repeat or move (one precedence rule, at file level and in every re-opened describe):**
     - (R) REPEATED verbatim in every part that opens the scope: every `jest.*` call (`jest.mock` with its factory,
       `jest.setTimeout`, `jest.useFakeTimers`), every hook, every MUTABLE binding (a `let` or any binding reassigned
       anywhere in the file, e.g. `let restorePhoneShell`), every declaration reached by a repeated hook or by a
       `jest.mock` factory (directly or transitively; a file-level declaration that reaches an (R) declaration is
       itself (R)), every describe-scoped declaration (repeated in place, never hoisted), and every bare call statement
       other than `describe`/`it`/`test`. Hooks and bare calls are never omitted.
     - (M) MOVED once, verbatim, to a NEW helper module under `frontend/src/features/pipelines/test/` (e.g.
       `test/pipelineDetailPageHelpers.tsx`): only FILE-level declarations outside (R) that two or more parts use
       (pure helpers, immutable fixtures, constants, types). Never into a pre-existing module, never copied. One used by
       one part stays in that part. `jest.mock` factories stay in the test files.
     - **Allowed omission (design gate round 1, CR2; 3a's rule restored).** A declaration otherwise in (R) may be
       omitted from a part only when ALL hold: it is not a hook, `jest.*` call or bare call statement; no repeated hook,
       bare call or `jest.mock` factory in that part reaches it (directly or transitively); and no test in that part
       uses it. Such an omission is required, not merely allowed, when repeating it would leave it unused (the repo's
       `@typescript-eslint/no-unused-vars` at `--max-warnings=0`; e.g. `draftCreate.test.tsx`'s describe-scoped
       `const inputFieldSelect`, :525, used only at :534-606). Every omission is listed per part and scope in
       `serial-check.txt` with its reason, and D6(b) checks against exactly this rule. No lint-disable is added for a
       repeated declaration.
     - Any call rooted at `it`/`test` (`it.each(...)(...)`, `.skip`, `.only`, `.todo`) is a test leaf.
   - **Header budget (new vs 3a):** three files have large file-level headers (398, 344, 291 lines). Before cutting,
     the executor classifies each header declaration R or M and records the R line count per file in
     `serial-check.txt`; parts are sized so that the whole part file (imports + R + re-opened headers + tests) is at
     most 400 lines by `wc -l` after Prettier. If the R portion alone of any file leaves no room
     for a single test group under 400, the executor stops and escalates (it never trims R, never hoists a mock
     factory's captured declarations out of the file, and never adds a lint-disable to make it fit).
   - Shared mutable test state is checked per file before choosing boundaries; tests that read state another test
     wrote stay in one part (recorded per file in `evidence/serial-check.txt`).
   - **Network-allowlist pin (new vs 3a):** `test/networkGuard.ts` `NETWORK_ALLOWLIST` keys allowlisted test files by
     path suffix; an allowlisted file passes real requests through and FAILS in `afterAll` if it records zero requests,
     while a non-allowlisted file fails any test that makes a request. `PipelineDetailPage.test.tsx` and
     `PipelineDetailPage.draftCreate.test.tsx` are allowlisted (owner HEL-1579). Rule: run the base file once with a
     scratch-only probe recording which tests issue an unmocked request (`evidence/network-probe-base.txt`). Each part of
     an allowlisted original whose tests issue at least one request gets its own `NETWORK_ALLOWLIST` entry with the same
     owner and comment group; a part whose tests issue none gets no entry. The original's entry stays: the first group,
     kept at the original path, is chosen so that it issues at least one request, as the base probe shows. No non-allowlisted file gains an entry. If a part's request count would depend on cross-test
     timing (a request reported on the next test, per the guard's header), the tests involved stay in one part. The
     allowlist edits are listed in `allowed-diffs.txt`; full jest green at head proves every entry is live (an entry
     with zero requests fails its own file).

4a. **Amendment for `ui/PipelineDetailPage.test.tsx` only (owner ruling 2026-12-03, "shared helpers, mock calls
   stay").** Execution cycle 1 measured this file's (R) block at about 345 lines (evidence/header-budget-pdp.txt: 54 of
   111 single-group parts over 400 under D4). The executor escalated, and the owner ruled. For THIS file only (the
   other 10 test files are already split under D4 as written and stay so), D4's repeat-or-move rule becomes:
   - **Moved once to NEW helper modules** under `frontend/src/features/pipelines/test/`, named in the folder's existing
     PascalCase convention: exactly `test/PipelineDetailPageMockFactories.ts` (factory bodies only; imports no mocked
     path) and `test/PipelineDetailPageFixtures.tsx` (split further as `PipelineDetailPageFixtures<Topic>.tsx` only if
     over 400); never a pre-existing module, never copied: (i) every FILE-level declaration that is never reassigned anywhere in the file (constants,
     fixtures, pure helpers, types), including those a hook or a `jest.mock` factory reaches, EXCEPT the
     `jest.mocked(...)` handles, which follow the "Where the `jest.mocked` handles live" rule below; and (ii) the BODY of
     every `jest.mock` factory, verbatim, as an exported function returning exactly the object the factory returned
     (e.g. `export function pipelineServiceMock() { return { ... }; }`). Both are verbatim apart from the added
     `export`/function shell and import lines, each shell listed in `allowed-diffs.txt`.
   - **Stays in every part, verbatim and in base order:** each `jest.mock(<path>, ...)` call, now one call statement
     (Prettier may wrap it) delegating to the helper, e.g.
     `jest.mock("../services/pipelineService", () => require("../test/PipelineDetailPageMockFactories").pipelineServiceMock());`
     (the module path argument byte-identical to base; a factory-less automock stays factory-less); every other `jest.*`
     call; every hook (`beforeEach/afterEach/beforeAll/afterAll`); every mutable binding (a `let`, or any binding
     reassigned anywhere in the file); every describe-scoped declaration (in place, never hoisted); every bare call
     statement other than `describe`/`it`/`test`. D4's allowed-omission rule still applies to these. A `jest.mock`
     line is never omitted from a part.
   - **Mock-handle identity.** A `jest.fn` that a test or hook reconfigures (`mockResolvedValue`, `mockImplementation`,
     `mockClear`, assertions on calls) must be the same instance the mocked module exports in that test file. Base
     handles that the file obtains by importing the mocked module (`jest.mocked(fn)`, `import { fn } from "<mocked
     path>"`) keep doing so unchanged. A handle that base declares at file level and passes INTO a factory (a
     `mock`-prefixed `const`) is instead created inside the helper's factory function and read back in the part via
     `jest.requireMock("<path>")` (or the existing import of the mocked path), never re-declared in the part; each such
     rewiring is listed per handle in `allowed-diffs.txt`. Because jest builds a fresh module registry per test file,
     the helper module and the instances its factories create are per test file, exactly as the base file-level
     declarations were. At base no handle in this file is a `mock`-prefixed const passed into a factory (design gate
     round 4), so the per-handle rewiring list in `allowed-diffs.txt` is expected to be EMPTY; the executor does not
     invent one.
   - **Where the `jest.mocked` handles live (design gate round 4, CR1).** The 20 file-level
     `const xMock = jest.mocked(x)` declarations (base :97-116) either stay in each part that uses them (verbatim,
     with D4's allowed-omission rule for a part that uses none), or move to a fixtures helper module that is NOT any
     module a delegating factory `require`s. Rule: the module(s) required inside a `jest.mock` factory (the "factory
     module") import nothing that resolves to any path this file mocks, directly or transitively (a scratch probe in
     round 4 showed such an import silently forks handle identity). The factory module's import lines are listed in
     `allowed-diffs.txt`, and the executor checks the transitive rule with a dependency walk recorded in
     `evidence/mock-identity.txt`.
   - **Claims to verify, not assume:** the repo's jest uses the `ts-jest` preset (`frontend/jest.config.cjs:5`), not
     babel-jest. The design relies on (1) ts-jest's hoisting transformer moving each `jest.mock` call above the
     part's imports, and (2) a factory that only calls `require(...)` being accepted by its out-of-scope-variable
     check. The executor proves both on the first part before splitting the rest (a scratch probe or the part itself,
     run green), and records the result in `evidence/mock-delegation-probe.txt`.
   - **Proof the mocks still intercept (red arms, each in a scratch copy, reverted):** (1) delete ONE delegating
     `jest.mock` line from ONE part: that part goes red (record which tests fail); repeat for each distinct mocked
     path the file mocks at base (one arm per path, any one part); (2) make one helper factory return a different
     value for one mocked function (e.g. a rejected promise where base resolves): at least one part goes red; (3) in
     one part, re-declare one reconfigured handle as a fresh `jest.fn()` instead of `jest.mocked(x)` / the mocked
     module's export: that part goes red or the identity check below fails. Outputs in `evidence/pin-red-mock-delegation.txt`.
   - **Identity check:** a scratch-only probe asserts, for EACH of the 20 `jest.mocked` handles (and any other
     reconfigured handle), `jest.requireMock(path).fn ===` the handle exactly as the part obtains it at head (local
     declaration or helper import), in at least one part each (recorded in `evidence/mock-identity.txt`).
   - **The helper is never a test file:** its name does not match jest's `testMatch`/`testRegex` (checked against
     `frontend/jest.config.cjs`; `jest --listTests` at head lists no `features/pipelines/test/` path), it contains no
     `describe`/`it`/`test`/hook call, and it is under a `test/` directory that `sessionResetGuard` and
     `modalDialogRegistry.guard` skip; `failClosedRoleGuard` scans it and stays green (D5).
   - **D6(b) for this file (tightened, design gate round 4, CR2):** a delegating `jest.mock` call statement plus its
     helper factory function counts as equal to the base `jest.mock` call ONLY when all hold: (a) the first argument
     is byte-identical to base; (b) the call has exactly two arguments (a third argument such as `{ virtual: true }`
     fails unless base had the same one, byte-identical), and the second argument normalises to exactly
     `() => require("<rel path>").<name>()`, with no arguments, spread or chaining, where `<rel path>` resolves to a helper module `split-map.txt` maps to this
     original and `<name>` is the function compared; (c) that function has no parameters and its body is exactly one
     `return <expr>;` statement whose `<expr>` is whitespace-normalised byte-identical to the base factory's returned
     expression (a base factory with a block body is compared statement-for-statement with the function body
     instead); (d) the factory module's import lines are listed in `allowed-diffs.txt` and none imports a mocked path
     (CR1), so they are outside D6(b)'s blanket "import lines" allowance. Moved (M) declarations count as present via
     import (as D4); every other D6(b) rule is unchanged. The per-part setup check counts the delegating `jest.mock`
     call STATEMENTS (matched as statements, not physical lines; Prettier may wrap them) as setup leaves that must
     appear in every part in base order. **Sixth red arm (CR3, three variants; variant iii from design gate round 5),
     each in a scratch copy:** (i) add one statement before the `return` in one helper factory; (ii) change one
     delegating call's arrow body (e.g. a spread adding `extra: jest.fn()`); (iii) delete one key that no test
     references from a helper factory's returned object (e.g. `addPipelineRoot: jest.fn(),`, base :93). Parity goes
     red for each, and each output names the check that fired (variant iii must fire the returned-expression equality
     check, not the shape check), recorded in `evidence/decl-parity-*.txt` with arms 1-5.
   - Parts keep their remaining import lines in base order (a part's module-load order may change only by the added
     helper imports, listed in `allowed-diffs.txt`).
   - `jest.restoreAllMocks()` at base :2674 does not reset `jest.fn` instances under jest 30 and is moved verbatim
     with its describe; it is not "fixed" during the split.
   - **Size:** every part, every helper module, at or under 400 lines (`wc -l` after Prettier). If a helper module
     would exceed 400, it is split into several helper modules by mocked path or by fixture group. If a part still
     cannot fit one test group under 400, the executor stops and escalates again.
   - Network allowlist (D4) applies to these parts unchanged: each part that issues a request gets its own entry.

5. **Name pins are searched before each file moves, and repointed, never blinded** (3a D5, restated).
   - Before moving any file, grep its basename and path (and identifiers a guard keys on) across `frontend/`,
     `scripts/`, `e2e/`, `.github/`, `package.json`, `.husky/`, `DESIGN.md`, `CONTRIBUTING.md`, `MISTAKES.md`, `docs/`;
     record each hit and its handling in `evidence/name-pins.txt`.
   - **Known working pins (planning search; the executor's search may find more):**
     - `ui/PipelineDetailPage.css` text read by `ui/PipelineDetailPage.css.test.ts:10` and
       `shared/ui/disclosureSummary.css.test.ts:20`: repointed to `readCssWithImports(...)` with the same assertion,
       each shown red once by planting the guarded violation in a MOVED part (`evidence/pin-red-<test>.txt`).
     - `test/cssHoverGating.ts:97-107` `PIPELINE_GUARDED_FILES` (D3).
     - `theme/focusRingTokenGuard.css.test.ts`, `theme/motionTokenGuard.css.test.ts` and any other whole-tree CSS guard:
       the executor confirms each scans the parts (glob) or reads the entry via `readCssWithImports`, and that no part
       trips a guard the original did not; any list, baseline or exemption keyed on `PipelineDetailPage.css` plus any
       selector, line or declaration follows that rule to its part and is shown red once (`tokenAuditSweep` and
       `elevationTokenGuard` are handled in D3). 3a's finding that `tokenAuditSweep`/`elevationTokenGuard` named no file
       in its scope does NOT carry over.
     - `features/pipelines/failClosedRoleGuard.test.ts` scans every non-test `.ts`/`.tsx` under `features/pipelines`,
       including new `features/pipelines/test/` helpers and new source siblings: no moved helper may carry a role default
       it flags; it stays green with no edit.
     - `hooks/usePipelineDetailPage.analyze.test.tsx:9` says the stuck-guard watchdog tests "live in
       `ui/PipelineDetailPage.test.tsx`": if they move to a part, the comment is reworded to name that part (a
       comment-only, line-neutral edit listed in `allowed-diffs.txt`).
     - `test/networkGuard.ts:33-39` `NETWORK_ALLOWLIST` (D4).
     - `shared/session/sessionModuleStateAllowlist.ts:260-269` (D2).
     - `state/pipelinesSlice.exports.test.ts` pins `pipelinesSlice`'s public surface: satisfied by D2's facade rule, not
       edited.
     - `DESIGN.md:1811` names `PipelineDetailPage.css` without a line number: stays true, left alone.
     - Line-number citations into split files (if any are found) are updated to name the part and its new lines in
       binding docs and code comments outside the split stylesheet; a citation edit outside scope is line-neutral.
       Comments naming a file with no line number stay (the facade/entry still exports or imports everything).
       Historical records (`openspec/changes/archive/**`, `docs/superpowers/**`) are left alone.

6. **Evidence (replaces red-first, C12).** Base evidence is captured and committed BEFORE any source edit. Proof scripts
   are copied from `.concertino/runs/HEL-1947/evidence/scratch/` into the main checkout's
   `.concertino/scratch/HEL-1966/` and adapted there (originals untouched); outputs are committed as `.txt` under
   `openspec/changes/split-pipelines-state-files/evidence/`. Base-side files are read with `git show a6aaa3a54:<path>`
   or from a `git worktree add --detach` checkout under scratch, removed when done; never a copied tree.
   - (a) **jest title inventory.** Full frontend suite `--json` (3 workers, `nice -n 19`) at base and head, each entry
     reduced to `ancestorTitles > title | status`, file dropped. Multisets equal (`evidence/jest-titles-compare.txt`),
     totals per status equal, head count >= base count; also equal per ORIGINAL file grouped via `split-map.txt`.
     Base must be fully green (any base failure reported before splitting).
     **Pre-declared added titles (design gate round 2, CR1).** D3 adds every CSS part to `tokenAuditSweep`'s
     `SWEPT_FILES`, which feeds `it.each(SWEPT_FILES)` in each of its 5 `runCategoryGuard` calls
     (`tokenAuditSweep.css.test.ts:107`, :212-221; title `` `%s has no unexpected raw ${categoryName} literal` ``). So
     head = base + EXACTLY the computed set {each of those 5 category names} x {each added
     `features/pipelines/ui/PipelineDetailPage.<topic>.css` part path}, every one `passed`. No base title is removed or
     renamed (the entry's own 5 titles remain), no other title is added, and the compare script FAILS on any added
     title outside the computed set or any missing/renamed base title. `jest-titles-compare.txt` lists the computed
     set and the actual added set. Any other guard whose titles are generated per file that the executor's D5 search
     finds affected falls under this same rule (its computed set declared in `jest-titles-compare.txt` before the head
     run), never an ad-hoc exception. The per-ORIGINAL grouped compare excludes only `tokenAuditSweep.css.test.ts`'s
     computed additions.
   - (b) **Declaration-level parity for the 11 test files** (3a's `parity.cjs`): flatten base and head (original plus
     parts plus helper modules) through `describe` callbacks, loops and `if` blocks to leaf statements, key by enclosing
     header text, compare multisets of (scope chain, whitespace-normalised leaf). Setup leaves duplicated across parts
     count once if every copy is byte-identical to base; test leaves are never deduplicated. Allowed differences:
     import lines, an added `export` on a moved helper, listed comment rewordings. `expect(` counts per original equal.
     **Per-part, per-scope setup check:** for each part and each scope it opens, the ORDERED sequence of setup leaves
     (every `jest.*` call, hook, bare call, and `let`/`const`/function declaration directly in that scope) is a
     subsequence of the base scope's order and equals it except omissions allowed by D4 and listed in
     `serial-check.txt`; an (M) declaration counts as present when imported from a helper module mapped to the same
     original; an (R) declaration found only in a helper fails. Shown green on a file with a re-opened describe and red
     five times in scratch copies: (1) drop an `expect` inside a moved helper; (2) delete a file-level `jest.mock` from
     one part while another keeps it; (3) delete a re-opened describe's `beforeEach` from one part; (4) delete a
     needed declaration a part neither repeats nor imports; (5) delete a file-level `beforeEach`/`afterEach` pair
     (`restorePhoneShell`'s) from one part (`evidence/decl-parity-*.txt`).
   - (c) **Export surface.** For each of the 8 source modules, the TypeScript checker's export list of the original
     path (name, value or type-only) is equal at base and head (`evidence/exports-compare.txt`, 3a's `exports.cjs`).
     It also lists every non-test importer of each original path; the count of importer files changed is zero (or
     each is listed and justified). For `hooks/usePipelineDraft.ts` the compare also includes
     `checker.typeToString` of each export's type (so `PipelineDraft`, the inferred return type, cannot widen silently).
   - (d) **Gates.** `npm run typecheck`, `npm run lint` (zero warnings), `npm run format:check`, full frontend jest,
     `npm run build`, and every root `npm run check:*` the pre-commit hook runs, all green at head.
   - (e) **Runtime identity.** A probe test file in scratch, run under a scratch jest config whose `rootDir` is the lane
     worktree's `frontend/` (copying the repo config's preset, `moduleNameMapper` and setup files; nothing written into
     the worktree), captures: both slices' action `type` strings and `reducer(undefined, {type:"@@INIT"})`; every
     thunk's `typePrefix` in `outputsSlice`; `defaultConfigFor(k)` for every `OP_TYPES` kind and `OP_TYPES` itself
     (ids/labels), `Object.keys(STEP_ICONS)`; `HANDLER_CASES`/`EMIT_CASES`/`ALL_CASES`/`RESYNC_ROWS` serialised (function
     values by `.toString()`); `Object.keys` of the `pipelineService` and `pipelineDraft` modules, SORTED before comparing (facade re-exports change key order under CommonJS output), and `EMPTY_OVERLAY`.
     Run in the lane worktree at base (before any edit) and at head; outputs committed as `.txt` and equal.
   - (e2) **Source-module parity.** Verbatim class (D2): multiset of top-level declarations across the facade plus its
     new modules equals base, apart from D2's allowed differences. Slices: the `reducers` map entries plus each
     `addCase(` call's text from `addCase(` onward, in order across `extraReducers` and the builder functions in call
     order, equal to base; builder shells and call lines are pre-declared allowed differences. Plumbing class
     (`usePipelineDraft.ts`): every extracted body verbatim apart from plumbing, each plumbing hunk listed in
     `allowed-diffs.txt`, and the sequence of React hook calls (`use*(` call names in execution order) equal at base
     and head, where the head sequence expands each extracted helper-hook call into its body's own hook-call sequence.
   - (f) **CSS identity** per D3 (concatenation, parser parity, built CSS `evidence/css-build-compare.txt`; build at
     base before any edit and at head, `dist/` output, hash-stripped CSS to scratch). Any difference stops the work.
   - (g) **Visual spot-check, both themes, against the RUNNING app** (lane DB `helio_hel1966`, `start-servers.sh` with
     `DATABASE_URL` exported in the same command, ports 7398/10305): the pipeline list, the pipeline detail/editor page
     with a multi-step pipeline (step cards, a focused step, the run bar/footer, run history, the schedule chip, a
     draft with unsaved changes, the step preview), at desktop width and 390x844, light and dark. Screenshots and
     notes in scratch; the evaluator repeats the comparison.
   - (h) **e2e covering the touched screens.** Every `e2e/*.spec.ts` whose text references the pipeline detail page or
     editor (`/pipelines/`, `pipeline-detail`, `PipelineDetail`, step cards, draft/run bar selectors; exact grep and list
     in `evidence/e2e-selection.txt`), run with Playwright 2 workers total, lane DB exported in the same command, the
     backend restarted keyless first if insight/ask specs are selected. Failures compared by title with C11; an
     unlisted failure is investigated, never retried into green silently. CI runs the full suite.

7. **Line counts and order of work.** `evidence/line-counts-before.txt` / `-after.txt` (whole `frontend/src/features/
   pipelines`, `git ls-files` + `wc -l`) and the PR body's before/after table (file, before, after, resulting parts).
   Work in committed groups (source modules; CSS; tests in batches) so a resumed executor continues from the last
   commit. The pre-commit hook runs on every commit (never `-n`).

## Risks / Trade-offs

- [A moved `pipelineService` function is called sibling-to-sibling, escaping a test's `jest.mock` of the facade] ->
  D2 network-mock rule plus full jest (`networkGuard` fails any unmocked request).
- [A split allowlisted test part makes zero or some real requests and flips the network guard] -> D4 allowlist rule
  and per-part probe.
- [Extracted hook changes React hook-call order] -> D2 plumbing rule, D6(e2) hook-sequence compare, D6(a)/(g)/(h).
- [CSS cascade or guard coverage changes when a rule moves] -> D3 cut rule, guard-partition pin, D6(f) built-CSS
  identity.
- [A guard reads a moved file by path and silently passes on shorter text] -> D5 repoint with proof red.
- [A split test part loses a mock or hook and passes for the wrong reason] -> D4 repeat rule, D6(b) per-part check.
- [A header too large to repeat under 400 lines] -> D4 header budget: stop and escalate, never trim.

## Clarifications from the confirming design gate (round 3 notes)

These tighten D3/D6(a) without changing any decision:

- The pre-declared added titles in reduced form are
  `HEL-439 token audit sweep — <category> > features/pipelines/ui/PipelineDetailPage.<topic>.css has no unexpected raw <category> literal | passed`,
  with `<category>` exactly one of `spacing (margin/padding/gap)`, `color (hex/rgb/rgba)`, `font-size`, `font-weight`,
  `font-family`.
- 3a's `compare-titles.mjs` hardcodes its `ROOT` to 3a's worktree; the adapted copy in this lane's scratch points at
  this lane's worktree.
- `tokenAuditSweep` scans CSS text raw, comments included: a part's header comment carries no `#hex`, `gap:`,
  `padding:` or similar literal.

## Clarifications from the confirming design gate (round 6 notes, D4a)

- The base factory's returned expression is the parenthesised `({ ... })` arrow body; the helper's is `return { ... };`.
  The parity script unwraps the parenthesised expression (compares the inner object literal) and compares SOURCE TEXT
  including comments (the HEL-719 comment at base :88-89 moves verbatim), never an AST-only comparison; the evidence
  states which comparison ran.
- Sixth-arm variant (ii) must fire rule (b) through the normalised-text check, not an incidental parse failure; the
  evidence names the check that fired for each variant.
