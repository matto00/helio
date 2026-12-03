## Evaluation Report — Cycle 1 (evaluation-1.md)

Reviewed HEAD `316c297c177739887dc1fffd4d337ad0a3cea1bc` against the live-resolved base `a6aaa3a5434628d069f3dea78f8ea367d15b85fa`
(`resolve-review-base.sh`; main has not moved). Every load-bearing claim below was re-derived in this review. Scratch for
this review is in `/home/matt/Development/helio/.concertino/scratch/HEL-1966/eval1/`.

### Phase 1: Spec Review — FAIL

Verified:
- Scope. 20 files were split; the JSON fixture was excluded as ruled. Outside `features/pipelines/` the diff touches only the
  six name-pinned guards that D3/D5 name. There is no backend, schema or CI change.
- Line counts, re-measured with `git ls-files` + `wc -l`:
  - No tracked file in `state/`, `hooks/`, `types/`, `services/`, `test/` or directly in `ui/` is over 400 lines, apart
    from `nodeCapabilitiesParity.json` (1107, excluded).
  - No file added by the diff is over 400 lines. The largest is `aiDraftCreate`/`insertAtPosition` at 394.
- Both recorded deviations are sound on merit (details under Phase 2).
- C1, C3, C5, C6 and C7 are honoured. C2, C4 and C8 are not fully honoured; see CR1 and CR2.

Issues:
1. **D5 name pin not repointed (C4).** D5 requires that when the stuck-guard watchdog tests move to a part, the comment
   citing them is reworded to name that part, and the edit is listed in `allowed-diffs.txt`.
   - The comment is at `hooks/usePipelineDetailPage.analyze.test.tsx:9`, with a verbatim copy at
     `hooks/usePipelineDetailPage.analyze.runCompletion.test.tsx:9`.
   - The tests moved. Base `PipelineDetailPage.test.tsx:1546-1610` ("a step edit deferred by a run whose SSE stream never
     terminates eventually dispatches anyway") is now in `ui/PipelineDetailPage.analyzeSuppression.test.tsx:281`.
   - Both comments still say the watchdog lives in `ui/PipelineDetailPage.test.tsx`. That file no longer contains it.
   - `name-pins.txt:27` records the pin, but it was never handled.
2. **An added test statement that is not verbatim (C2, D4, C8), self-exempted in the parity script.** See "Judgement on the
   added `beforeAll`" below.
3. **Planning artifacts and evidence are stale or incomplete.**
   - `evidence/serial-check.txt` still says "NOT SPLIT: ui/PipelineDetailPage.test.tsx -- see ESCALATION".
   - It also lists none of the allowed omissions that D4 says "is listed per part and scope in `serial-check.txt` with its
     reason". Re-running `parity-d4a.cjs` with `SERIAL_OUT` gives 441 omission lines, 197 of them for the
     PipelineDetailPage parts. None are committed.
   - `tasks.md` 3.3a and 4.2 still carry "(reported not run in cycle 1)", but the arms were run (see Phase 2).

### Judgement on the added `beforeAll` (orchestrator's question)

The statement is `beforeAll(() => { stubDialogMethods(); analyzePipelineMock.mockResolvedValue(emptyAnalyzeResponse); });`.
It was added at file level to 5 parts: cancelConfirmation, beforeunload, runSuccess, scheduleBar and startFromShape. I
probed it in a throwaway head worktree, since removed:

- **Executor claim "14 tests fail without it": confirmed.**
  - Without the dialog stub, 11 tests fail: select/rename (cancelConfirmation part), step preview (beforeunload part)
    and "activating 'Set schedule'…" (scheduleBar part).
  - Without the analyze default, 3 tests fail: 2 Cancel-confirmation tests and 1 beforeunload test.
  - The base order-dependence is real. This is a follow-up candidate, not something to fix here.
- **Is it exactly what each moved test saw at base? No.**
  - *cancelConfirmation part: matches.* Base Cancel confirmation (base :2664) ran after the Share-menu `beforeEach`
    (:2423), which set `emptyAnalyzeResponse`. No test in :2424-2663 touches `analyzePipelineMock`. The dialog stubs
    persist because they are direct prototype assignments, which `clearAllMocks`/`restoreAllMocks` do not undo.
  - *beforeunload part: different.* At base "PipelineDetailPage beforeunload" (:2982) runs right after "rename step
    config", whose `beforeEach` (:2868) sets `analyzePipelineMock.mockResolvedValue(analyzeResponseWithRename)`. So base
    beforeunload saw `analyzeResponseWithRename`, not `emptyAnalyzeResponse`.
    - The part's own comment (`PipelineDetailPage.beforeunload.test.tsx:82-84`, "left the main describe's
      `analyzePipeline` default in place") is false for this part.
    - It happens to make no difference to the outcome: a probe with the base value gave 10/10 green.
  - *runSuccess, scheduleBar and startFromShape parts: the analyze half is dead.* Every describe in those parts sets
    analyze in its own `beforeEach`, which runs after the file `beforeAll`.
  - *runSuccess and startFromShape: no test in either needs any part of the hook.* Removing both statements left them
    green. The stub half does keep base's dialog state, so it is harmless.
  - *Narrower than base everywhere.* At base the main describe's `beforeEach` also left defaults behind for
    `runPipelineMock`, `createPipelineStepMock`, `updatePipelineStepMock`, `deletePipelineStepMock` and others. The
    parts do not reproduce those.
- **Is the parity exemption narrow enough? Mostly, with one gap.**
  - `parity-d4a.cjs:243-245` matches the exact whitespace-normalised text with `sub === "hook"`, so it cannot hide any
    other statement.
  - The gap: it is accepted in any part, in any scope and any number of times, and it is then removed from the
    per-part order check (`:262`, `:329`).
  - Separately, `parity-d4a.cjs:317` disables the "(R) declaration found only in a helper" check (`if (false && …)`).
    That is correct for this file under D4a(i). I confirmed the other 10 files still pass the strict `parity.cjs` with
    that check active, so they are unaffected.
- **Is it acceptable under C2/D4/D4a? Not as delivered.**
  - C2 requires tests to move verbatim. D4a's owner ruling lists exactly what stays in each part, and an invented hook is
    not on that list. D4 says tests that read state another test wrote stay in one part. Where that cannot be met
    under 400 lines, the design's answer is to stop and escalate, not to self-exempt in the parity script.
  - The executor's reason for not using a verbatim layout ("re-opening the first describe's hooks would not fit under 400
    lines") was not demonstrated, and a size estimate says it fits:
    - header about 70 lines, main-describe hooks about 43 (base :399-439), one short main-describe test about 15;
    - that leaves about 270 lines per part for the dependent describes;
    - each dependent group could sit in a part that re-opens `describe("PipelineDetailPage")` with its hooks and at least
      one of its tests ahead of the group, all verbatim and in base order.
  - It is outcome-neutral in every probe I ran, so this is a method finding, not a behaviour regression.

### Phase 2: Code Review — FAIL (driven by CR1/CR2; every mechanical gate is green)

Gates I re-ran (frontend changes only, so no `sbt`). `nice -n 19`, jest at 3 workers:
- `npm run lint`: exit 0, zero warnings.
- `npm run format:check`: exit 0.
- `npm --prefix frontend run typecheck`: exit 0.
- `npm --prefix frontend run build`: exit 0.
- `check:openspec`, `check:tokens`, `check:repo-integrity`, `check:spec-structure`, `check:schemas`,
  `check:eslint-ts-rules`, `check:precommit-ci-parity`: all exit 0.
- Full frontend jest at head: 1045 suites and 11279 tests passed.
- Full frontend jest at base, in a detached `git worktree` at a6aaa3a54, since removed: 1000 suites and 11264 tests passed.

Claims re-derived:
- **Jest title multiset.** I compared base and head myself, from my own two runs, using `eval1/titles.mjs`. The result is
  equal, except for exactly the 15 pre-declared `HEL-439 token audit sweep — <category> > …PipelineDetailPage.{base,
  stepConfigs,stepConfigsMore}.css …` titles, all passed. Nothing is missing or renamed.
- **Export surfaces.** I re-ran `exports.cjs` at head. All 8 original paths have export lists identical to
  `exports-base.txt`. The importer lists differ only by new sibling modules and new `test/` helpers, and zero
  pre-existing importers changed.
- **CSS identity.**
  - The entry is import-only: a header comment and 3 `@import` lines.
  - `base.css + stepConfigs.css + stepConfigsMore.css` diffs against base `PipelineDetailPage.css` by only the 2
    part-end blank lines.
  - The production build's emitted CSS, which I built myself at both base and head, is byte-identical after hash
    stripping: `TOTAL 19520b33…`, 379353 bytes.
  - The `SPACING_BASELINE` re-pins (`base.css:182,240`, `stepConfigs.css:138`) are each `gap: 4px;`.
  - The `border-radius: 4px;` count is 1 in `base.css` and 0 in the other parts.
  - The executor's red arms are recorded in `pin-reds-css.txt` and `css-parser-parity.txt`; each names the guard that
    fired.
- **D6(b) parity.**
  - I re-ran `parity.cjs` (strict D4): the other 10 files are green. The PipelineDetailPage failures are only the
    D4a-expected kinds plus the added `beforeAll`.
  - I re-ran `parity-d4a.cjs`: green.
  - Red arms 1-5 and 6(i)/(ii)/(iii) in `decl-parity-reds.txt` each name the check that fired:
    - 6(ii) fires "b: second argument normalises…";
    - 6(iii) fires "c: returned expression equals…", the returned-expression check rather than the shape check, as
      round 5 requires.
  - The comparison ran on source text with comments included (`srcNorm` over `getText`), as round 6 requires.
- **D4a mock delegation.**
  - `PipelineDetailPageMockFactories.ts` has 0 import lines and one zero-parameter function with a single `return`.
  - Every PipelineDetailPage part has exactly one delegating `jest.mock("../services/pipelineService", …)`.
  - Handles are `jest.mocked(<import from the mocked path>)` in each part; none is a `mock`-prefixed const passed into a
    factory.
  - `jest --listTests` lists 0 paths under `features/pipelines/test/`, and no helper contains a
    `describe`/`it`/`test`/hook call.
  - Mock-delegation arm 2: the first plant (a rejected `getPipelineById`) was overwritten by each test's own
    `mockResolvedValue`, so it stayed green and was correctly discarded.
  - Arm 2b (`getPipelineStepCatalog: undefined`) turns two parts red. They fail to load, because the file-level
    `.mockResolvedValue` throws, not on an assertion. That satisfies D4a's "at least one part goes red".
- **NETWORK_ALLOWLIST.**
  - There are 13 new entries for the PipelineDetailPage parts and 6 for the draftCreate parts, all with the same owner
    (HEL-1579). The original entries stay, and no non-allowlisted file gained one.
  - Each entry is shown to be live by the green full-jest run: `networkGuard.ts:155-157` fails an allowlisted file that
    records zero requests.
- **Recorded deviation 1: `outputsState.ts` instead of `outputsThunks.ts`. Sound.**
  - The thunks dispatch `outputsSlice.actions.bumpPreviewToken` (`outputsSlice.ts:139,162`), so moving them out would
    create a value import from a sibling back into its facade, which D2 forbids.
  - `outputsState.ts` imports nothing from `outputsSlice`.
  - `EMPTY_OUTPUTS`, the selectors and `createSlice` stay where they were. `initialState` is imported, so the reference
    stays in place.
  - `AsyncStatus` is re-exported (`outputsSlice.ts:42`), and the export list is unchanged.
- **Recorded deviation 2: `staleRestoredRef`/`editableRef`/`setOverlay` added to the `useCallback` deps in
  `usePipelineDraftMutators.ts`. Behaviour-preserving.**
  - `editableRef` (`usePipelineDraft.ts:59`) and `staleRestoredRef` (:90) are `useRef` objects, and `setOverlay` (:53)
    is a `useState` setter. All three have stable identity for the hook's lifetime.
  - So the memoisation changes nothing: `setOverlayIfEditable` still never re-creates, and the 13 mutators still
    re-create only when `baseStepsRef` or `outs` change.
  - The hook-call order is unchanged: 14 `useCallback` calls, in sequence, at the same point.
  - The `usePipelineDraft` return object and its export types are unchanged (exports compare).
- **e2e (executor run).** The 7 skips are static or viewport-conditional `test.skip` calls in the specs, unrelated to this
  diff: `hel1759-popover-keyboard-focus.spec.ts:129,185,300` (`vp.name === "phone"`, 3 tests x 2 projects), and the
  file-level `test.skip` at `hel1575-switch-measurement.spec.ts:22` or the opt-in `hel520` regression.

Issues: CR1 and CR2 (Phase 1). Nothing else blocking.

### Phase 3: UI Review — PASS

The shared Playwright MCP browser was on another lane's port (7339, login page). I did not navigate it.

What I ran instead:
- A scratch Playwright script (one headless browser, nothing else in parallel) against servers I started with
  `start-servers.sh` on 7398/10305, with `DATABASE_URL=…/helio_hel1966` and `DB_USER=$USER` exported in the same command.
- Data: a throwaway user plus the `finance` persona template, which gives an 8-step, two-lane pipeline.

Results:
- **Page renders.** I captured the pipeline detail page at 1440, 1100, 768 and 390x844, in light and dark, unfocused and
  with a step focused. Everything is laid out correctly in both themes: the step spine with lanes, the focused Cast
  type editor (`pipeline-detail-page__*` config styles), rows-after-step preview, run bar, schedule chip, output rail,
  phone Steps/Preview/Runs tabs and the step sheet.
- **No breakage.** No page errors and no horizontal overflow.
- **Console.** The only console errors are the pre-login `401 /api/auth/me` and a `404` for the unscheduled pipeline's
  schedule GET. Both are expected and unrelated.
- **Every part's rules load in dev mode.** In the running app, the `document.styleSheets` walk finds rules from all three
  parts (`__aggregate-agg-row` in stepConfigsMore, `__select-fields-list` in stepConfigs, `.pipeline-detail-page` in
  base), so Vite's `@import` resolution serves every part.
- **Base comparison.** It rests on the byte-identical built CSS plus the unchanged source DOM. Base was not run side by
  side.

Screenshots: `/home/matt/Development/helio/.concertino/scratch/HEL-1966/eval1/visual/` (not cited as load-bearing; the
load-bearing CSS claim is the content hash above).

Cleanup:
- Servers stopped with `stop-servers.sh`: `STOPPED ports=7398,10305`.
- The eval user `0d6b99e4-3c8c-4276-8e15-61d056dbfdfd` was deleted by exact id with `buildUserDeleteSql` (count now 0).
- Both scratch worktrees were removed.

### Overall: FAIL

### Change Requests

1. **Repoint the watchdog citation (D5).** Reword the comment at `hooks/usePipelineDetailPage.analyze.test.tsx:9` and its
   copy at `hooks/usePipelineDetailPage.analyze.runCompletion.test.tsx:9`:
   - Name `ui/PipelineDetailPage.analyzeSuppression.test.tsx` as the home of the stuck-guard watchdog. F-105 stays in
     `ui/PipelineDetailPage.test.tsx`; check line :220/:227 too, since it cites "fires analyzePipeline exactly once on
     open", which is still in `PipelineDetailPage.test.tsx:173`.
   - Keep the edit line-neutral, and list it in `allowed-diffs.txt` and `name-pins.txt`.
2. **Replace the self-exempted `beforeAll` with a design-compliant layout, or escalate it.** The beforeAll is in
   `PipelineDetailPage.{cancelConfirmation,beforeunload,runSuccess,scheduleBar,startFromShape}.test.tsx`, and the
   exemption is `parity-d4a.cjs:243-245`.
   - Preferred, fully verbatim:
     - Regroup so that each top-level describe that depends on the main describe's state sits in a part that re-opens
       `describe("PipelineDetailPage")` with its hooks verbatim and at least one of its tests ahead of the dependent
       describe, in base order.
     - The dependent describes are Cancel confirmation, select/rename step config, beforeunload, step preview and
       schedule bar.
     - For beforeunload, place "rename step config" ahead of it in the same part, so it inherits
       `analyzeResponseWithRename` as at base.
     - Then delete the added statement, its comment and the `ADDED_KEY` exemption, and re-run `parity-d4a.cjs` green.
   - If a measured layout shows this cannot fit under 400 lines, stop and raise it to the orchestrator for an owner
     ruling on a synthesized setup hook. Do not keep a self-granted exemption.
   - In either case, correct the false base-parity comment in `PipelineDetailPage.beforeunload.test.tsx:82-84`.
3. **Commit complete D4 evidence.**
   - Regenerate `evidence/serial-check.txt` with the per-part, per-scope omission list (`parity-d4a.cjs` `SERIAL_OUT`)
     for all 11 originals, and remove the stale "NOT SPLIT … ESCALATION" line.
   - Drop the stale "(reported not run in cycle 1)" notes from `tasks.md` 3.3a and 4.2.

### Non-blocking Suggestions

- The test splitter inserted blank lines between consecutive declarations, for example every `const xMock =
  jest.mocked(…)` line in the PipelineDetailPage parts and `usePipelineDetailPage.analyze.test.tsx:62-66,196-203`. It
  also removed the blank line after the imports at `analyze.test.tsx:15`. This is harmless, since parity normalises
  whitespace, but it is churn against "verbatim". Consider restoring base spacing.
- The header comment in `usePipelineDetailPage.analyze.runCompletion.test.tsx:1-9` still describes T2/T3/T4, but that
  part holds only T4.
- Follow-up candidate for the orchestrator's triage (not fixed here): base `PipelineDetailPage.test.tsx` has latent
  cross-describe order coupling. The later top-level describes depend on the main describe's `beforeAll`
  (`stubDialogMethods`) and on leaked `mockResolvedValue` defaults (base :399-436, :2868). Any reorder of the describes in
  that file would break 14 tests.
