## Skeptic Report — design gate (round 1, skeptic-design-1.md)

Reviewed at worktree HEAD a6aaa3a5434628d069f3dea78f8ea367d15b85fa (base; the change dir is untracked planning
artifacts only). Every finding below comes from my own commands against the worktree, not from the artifacts' claims.

### What I verified (with evidence)

- **Spawn guard:** `assert-cwd.sh` printed `READY ambient=/home/matt/Development/helio branch=task/split-pipelines-state-files/HEL-1966`.
- **Inventory (design Context):** `git ls-files | wc -l` over `frontend/src/features/pipelines`, JSON excluded and
  `ui/<subdir>/` excluded, gives exactly 20 files and 16,818 lines. The per-file counts match design.md. The file-level
  headers end at lines 397, 343 and 290 (`describe(` at :398, :344, :291), so the 398/344/291 figures are right.
  `PipelineDetailPage.css` has 8 `@media (hover: hover)` blocks, `@media (max-width: 430px)` at :672 and
  `@media (max-width: 768px), (pointer: coarse)` at :795. Its only importer is `PipelineDetailPage.tsx:13`. All confirmed.
- **Session pins (D2):** `sessionModuleStateAllowlist.ts:260-272` keys `outputsSlice.ts#EMPTY_OUTPUTS`,
  `stepNarrowing.ts#AI_STEP_KINDS` and `#stepCounter`. `sessionResetGuard.test.ts:44` skips directories named `test`, so
  the new `features/pipelines/test/` helpers are not scanned. Confirmed.
- **Network allowlist (D4):** `test/networkGuard.ts:33-39` keys entries by path suffix. An allowlisted file fails in
  `afterAll` when it records zero requests (:133-140). `PipelineDetailPage.test.tsx` and `.draftCreate.test.tsx` are
  on the list. `networkGuard.test.ts` does not pin the allowlist's contents. Confirmed.
- **Hover partition (D3):** `cssHoverGating.ts:95-107` is the nine-file list. `pipelineHoverGating.css.test.ts` reads
  each listed file with `fs.readFileSync`, and `featureHoverGating.css.test.ts` excludes exactly that set
  (`guarded.has(rel)`). The rule "add every part to `PIPELINE_GUARDED_FILES`, keep the entry" keeps the partition. Confirmed.
- **Text readers of the stylesheet (D5):** `PipelineDetailPage.css.test.ts:10` and `disclosureSummary.css.test.ts:20`
  are both `readFileSync` and both make negative assertions (`not.toContain`), so an import-only entry would pass them
  vacuously. The design's `readCssWithImports` repoint with a planted red is the right fix.
  `test/readCssWithImports.ts` exists.
- **jest mocks (D2):**
  - 91 test files match `jest.mock(...pipelineService`. 72 of them use one of the exact relative paths, and 13 use a
    `requireActual` spread. At least 10 are factory-less automocks (for example
    `usePipelineDraftUndo.sessionEpoch.test.tsx:14`).
  - Only `usePipelineRunStream.test.ts:17` mocks `outputsSlice`. No test mocks `pipelinesSlice`, `stepNarrowing` or
    `pipelineDraft`.
  - No `jest.spyOn` targets a facade namespace, so getter-backed re-exports cannot break a spy.
  - The only internal API-to-API call in `pipelineService.ts` is `fetchPipelines -> getPipelines` (:31). The private
    normalizers have callers only inside their resource groups. The D2 rule ("internal calls stay in one module") covers this.
- **Slices (D2):** neither slice uses `addMatcher`. Both `extraReducers` are a single `builder` chain
  (`outputsSlice.ts:265`, `pipelinesSlice.ts:154`). `pipelinesSlice.exports.test.ts` pins `Object.keys` and is
  satisfied by a facade. The builder-function rule keeps `addCase` order.
- **`usePipelineDraft` (D2 plumbing):** the hook calls run `useRef`/`useLayoutEffect`/`useCallback`/`useState`/
  `useEffect`/`useMemo` from :64 to :359 with no conditional before them. Only about 11 lines need to come out.
  Extracting one callback group into a helper hook called at the same point keeps the order. The rule is sound.
- **`HANDLER_CASES` (D2):** the array runs from :105 to :557. `EMIT_CASES`, `ALL_CASES`, `RESYNC_ROWS` (:609-836) and
  `SECONDARY` (:103) sit around it. Spreading consecutive verbatim ranges keeps the element order and the `$name`
  titles. The facade has only one test importer.
- **Header budget (D4):** I classified the 398-line header of `PipelineDetailPage.test.tsx` by hand. The R portion is
  the `jest.mock` factory (27 lines), the 2 bare calls, the phone-shell hook block (7), the mock constants and fixtures
  its describe-level `beforeEach` reaches (about 45), and the re-opened describe header (:398-440, 42 lines). With
  imports that is roughly 190 lines, which leaves room for test groups. Nested describes of 250-310 lines
  (:653, :1004, :1619) must themselves be re-opened and cut, which D4 permits. `createPlacement` and `draftCreate` fit
  the same way. The escalation fallback will probably not trigger.
- **Name-pin search (D5):** I ran it myself (`grep -rn "PipelineDetailPage\.css"` over `frontend/src`, `scripts`,
  `e2e`, `.github`, docs). It found two guards that the design does not list. See CR1.
- **3a precedent:** 3a's `skeptic-design-2.md:28` recorded that `tokenAuditSweep` and `elevationTokenGuard` "name no
  file in scope". That was true for 3a. It is false for 3b, so "reuse 3a's method" does not carry that conclusion over.

### Verdict: REFUTE

The method is sound and the inventory, session, network, hover and mock analyses hold up against ground truth. Three
artifact defects remain. One can leave a CSS guard silently vacuous. One makes D4 impossible to satisfy under the
repo's lint rule. One is an internal contradiction in the `outputsSlice` split guidance.

### Change Requests

1. **D3/D5: add the two missing stylesheet pins and prescribe how each is repointed so it is not blinded.**
   - `frontend/src/theme/tokenAuditSweep.css.test.ts:62` lists `features/pipelines/ui/PipelineDetailPage.css` in
     `SWEPT_FILES`, an explicit list rather than a glob. `:184-186` pin `gap: 4px` at lines 182, 240 and 396 of that
     file in `SPACING_BASELINE`. I checked those three lines and each is `gap: 4px;` today.
   - After the split, the entry has no rules. The per-file sweep then scans nothing, for all five categories (spacing,
     color, font-size, font-weight, font-family), and passes vacuously. Only the baseline staleness test goes red.
   - The two obvious ways to turn that red green both blind the guard: delete the three entries, or re-point them at
     part:line without adding the parts to `SWEPT_FILES`.
   - Required:
     - Add every part to `SWEPT_FILES`.
     - Re-pin each baseline entry to `<part>:<new line>`, with evidence that the line text is byte-identical to the
       base line.
     - Prove it red once by planting an off-scale spacing literal (for example `gap: 7px;`) in a moved part.
   - `frontend/src/theme/elevationTokenGuard.css.test.ts:281` pins `border-radius: 4px;` (count 1, at
     `PipelineDetailPage.css:252`) to the original file in `BORDER_RADIUS_EXCEPTIONS`. Required: the pin's `file`
     follows the declaration to its part, the count is re-verified, and the change is listed in `name-pins.txt` and
     `allowed-diffs.txt`.
   - D5's sentence "any exemption keyed on `PipelineDetailPage.css` plus a selector follows the selector" covers
     neither pin, because one is keyed by line and the other by declaration. Widen it to "keyed on the file plus any
     selector, line or declaration".
2. **D4/D6(b): put back 3a's allowed-omission rule, or D4 cannot be met under lint.**
   - 3b's (R) says every describe-scoped declaration and every mutable binding is repeated in every part that opens
     the scope. It allows no omission except by implication.
   - D6(b) then refers to "omissions allowed by D4 and listed in serial-check.txt", but D4 defines none.
   - 3a's D4 had the rule (archive design.md:156: "omitting an unreached `let`/`const`/helper is allowed and listed in
     `serial-check.txt`").
   - Concrete failure: in `PipelineDetailPage.draftCreate.test.tsx`, the describe-scoped `const inputFieldSelect`
     (:525) is used only at :534-606. Any cut before :525 leaves it unused in the first part. That is an
     `@typescript-eslint/no-unused-vars` error (`eslint.config.cjs:81-89`, `--max-warnings=0`). The rule also forbids a
     lint-disable or trimming R.
   - Required: state the omission rule explicitly. A declaration may be omitted from a part only when all of these hold:
     - it is not a hook, `jest.*` call or bare call;
     - no repeated hook, bare call or `jest.mock` factory reaches it;
     - no test in that part uses it.

     Each omission is listed per part and scope in `serial-check.txt`, and D6(b) checks against exactly that rule.
3. **D2 `outputsSlice.ts`: remove the contradiction about the selectors.**
   - D2 says "the thunks and selectors may move to `outputsThunks.ts` / `outputsSelectors.ts`". The same D2 pins
     `EMPTY_OUTPUTS` to `outputsSlice.ts` and forbids a new module value-importing its facade.
   - `selectOutputsForPipeline` (:393-394), `selectOutputsForStep` (:396-398) and `selectOutputsByStepId` (:432-433)
     all read `EMPTY_OUTPUTS`, so they cannot move under D2's own rules.
   - Required: say that the selectors reading `EMPTY_OUTPUTS` stay in `outputsSlice.ts`, or limit the suggested move to
     the thunks. Moving the thunks (:111-238) alone brings the file to about 336 lines.

### Non-blocking notes

- D2 says "about 40 test files" mock `pipelineService`. My count is 91, including at least 10 factory-less automocks.
  The rule does not depend on the number, but the figure should be corrected so the executor's `name-pins.txt` is
  checked against a true count. Automocks see getter-backed re-exports only because ts-jest emits `__esModule`; full
  jest green covers that.
- `featureHoverGating.css.test.ts:17` also says "the nine files in `PIPELINE_GUARDED_FILES`". Update it together with
  `cssHoverGating.ts:95`.
- D6(e2): state that the head-side hook-call sequence expands each extracted helper hook call into its body's own
  sequence. A per-file grep would otherwise differ by design.
- D4 header budget: the formula "R + tests <= 400" leaves out import lines (66 in `PipelineDetailPage.test.tsx`). The
  binding check is whole-file `wc -l`.
- D6(c) compares export names and value/type kind only. Consider adding `checker.typeToString` per export, at least
  for `usePipelineDraft`/`PipelineDraft`, where plumbing could widen an inferred type without a typecheck failure.
- `features/pipelines/failClosedRoleGuard.test.ts` scans every non-test `.ts`/`.tsx` under `features/pipelines`,
  including the new `features/pipelines/test/` helpers. The `test`-directory skip belongs to `sessionResetGuard`, not
  this guard. No helper in the 11 files matches its patterns today, but an (M) helper must not carry a role default.
- `NETWORK_ALLOWLIST`: "the original's entry stays" holds only if the first group kept at the original path issues at
  least one request. Say that the first group is chosen so that it does, as the base probe will show.
- `HANDLER_CASES` elements at :515-537 read `SECONDARY` (:103). Under the no-facade-import rule, `SECONDARY` moves with
  the tail part (or to a shared sibling) and is re-exported.
- `usePipelineDetailPage.analyze.test.tsx:9` says the stuck-guard watchdog tests "live in
  `ui/PipelineDetailPage.test.tsx`". After the split they will be in a part. D5 leaves comments that name only a file;
  reword this one or accept it as stale.
