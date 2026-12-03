## Skeptic Report — design gate (round 2, skeptic-design-2.md)

Reviewed at worktree HEAD a6aaa3a5434628d069f3dea78f8ea367d15b85fa (base; the change dir is untracked planning
artifacts only). Every finding comes from my own commands against the worktree.

### What I verified (with evidence)

- **Spawn guard:** `assert-cwd.sh` printed `READY ambient=/home/matt/Development/helio branch=task/split-pipelines-state-files/HEL-1966`.
- **Round-1 CR1 (token-guard pins), D3:**
  - `theme/tokenAuditSweep.css.test.ts:59-68` `SWEPT_FILES` is an explicit list. `:184-186` pin `PipelineDetailPage.css`
    lines 182/240/396. `findRawHits` reads raw file text (`readFileSync`, no `@import` resolution). An import-only entry
    would therefore scan nothing. D3's fix holds: add every part, re-pin to part:line with byte-identity evidence, keep
    the entry, red once.
  - `theme/elevationTokenGuard.css.test.ts:261-286` `BORDER_RADIUS_EXCEPTIONS` is keyed by `{file, declaration, count}`.
    The guard walks every CSS file (`allCssFiles`). The exact-count test is at :456-466. A planted second
    `border-radius: 4px;` goes red as unguarded. D3's fix holds. The guard has no per-file titles.
- **Round-1 CR2 (allowed omission), D4:** the rule is now stated. It is the same rule as 3a, and D6(b) checks against
  exactly it.
  - `eslint.config.cjs:81-89` has `no-unused-vars` with only `^_` ignore patterns, so the "required omission" clause is
    needed.
  - I listed every `let` in the 11 test files with its references. I found no binding that a repeated hook only assigns
    while only tests read it, which would be an R-forced, lint-failing repeat. For example, `switch.test.tsx`'s `aSteps`
    is read inside the hook's `mockImplementation` closure. No concrete conflict.
- **Round-1 CR3 (outputsSlice selectors), D2:**
  - `outputsSlice.ts`: the thunks are at :111-238, `createSlice` at :239, `EMPTY_OUTPUTS` at :391, and the selectors at
    :393-464 stay.
  - The thunks do not read `EMPTY_OUTPUTS`. Moving only the thunks leaves about 336 lines.
  - The only test mock of the module (`usePipelineRunStream.test.ts:17`) replaces the whole facade, so interception is
    unchanged. Contradiction resolved.
- **Mock and spy surface (D2):**
  - No test uses `jest.spyOn` on any of the 8 modules.
  - The namespace imports of `pipelineService` (`CreatePipelineModal.test.tsx:4`, `pipelinesSlice.test.ts:22`,
    `useOnboardingHost.test.tsx:10`) are used only with `jest.mocked(...)` after a module-level `jest.mock`.
  - `pipelinesSlice.exports.test.ts:15` compares `Object.keys(...).sort()`, so it is order-insensitive and satisfied by
    the facade rule.
  - No test `jest.mock`s `stepNarrowing`, `pipelineDraft` or `usePipelineDraft`.
- **Source-text readers of the 8 modules:**
  - No frontend test, root script, e2e spec, workflow, backend spec or helio-mcp file reads any of the 8 source modules
    by path.
  - Hits are comments only, for example `PipelineStepSecondSourceGuardSpec.scala:24`. The exception is
    `sessionModuleStateAllowlist.ts:260-269`, which D2 handles.
  - `OutputKindDriftSpec.scala:107` and `NodeCapabilitiesParitySpec.scala:16` read only the excluded JSON fixture.
  - `jest.config.cjs` has no per-path coverage thresholds.
- **Module-level counter (`stepCounter`):** no test in scope asserts a counter-derived id. The `"step-N"` ids are
  hand-built fixtures, so splitting tests across module registries cannot shift an expected id.
- **Network allowlist (D4):**
  - `networkGuard.ts:64` matches `endsWith("/" + suffix)`. The existing entries include `PipelineDetailPage.creatingStep`,
    `.reorderGuard` and `.stepsError`. D4's rule that a new name must not equal an existing path, plus a per-part entry
    for each part that makes requests, is sound.
  - The `afterAll` zero-request failure (:136) proves every entry is live.
- **Hover partition:** `featureHoverGating.css.test.ts:59-62` excludes `PIPELINE_GUARDED_FILES` by exact relative path
  and checks each listed file exists (:79-81). D3's "add every part, keep entry" holds.
- **Other whole-tree CSS guards with per-file titles:**
  - `reducedMotionScopeGuard.css.test.ts:97` titles by file, but only for files containing a reduced-motion block.
    `PipelineDetailPage.css` has none: its only at-rules are 8 `@media (hover: hover)`, `(max-width: 430px)` at :672 and
    the coarse block at :795.
  - `modalDialogRegistry.guard.test.ts` skips `test/` directories. `failClosedRoleGuard` is covered by D5.
  - No title or path in the 11 test files is derived from `__filename`. The one `__dirname` (`stepNarrowing.test.ts:695`,
    repo-root search) works from any sibling part.
- **Text readers of the stylesheet:** `readCssWithImports` recursively replaces `@import "...";` lines, so the D5
  repoint of `PipelineDetailPage.css.test.ts:10` and `disclosureSummary.css.test.ts:20` is effective.

### Verdict: REFUTE

D3 now (correctly) requires every stylesheet part to be added to `tokenAuditSweep`'s `SWEPT_FILES`. That list feeds
`it.each(SWEPT_FILES)` (`tokenAuditSweep.css.test.ts:107`) in each of the 5 `runCategoryGuard` calls (:212-221). The
title template is `` `%s has no unexpected raw ${categoryName} literal` ``, so every added part creates 5 NEW jest
titles that name the part's path.

D6(a), which is binding, requires the base and head title multisets to be EQUAL, and proposal.md:33 promises an
"Identical jest title multiset". The two binding rules cannot both hold. One way an executor reconciles them is to not
add the parts to `SWEPT_FILES`, or to leave the sweep reading only the import-only entry. Both make the sweep scan zero
rules of this stylesheet while every gate stays green. That is exactly the silently vacuous guard this gate exists to
prevent.

### Change Requests

1. **Reconcile D6(a) with D3's `SWEPT_FILES` additions** (design.md D6(a) at lines 253-256, proposal.md:33, and
   tasks.md 5.1). Pre-declare the exact allowed title difference:
   - Head = base + exactly `{5 tokenAuditSweep categories} x {each added PipelineDetailPage.<topic>.css part}`, with the
     titles `"features/pipelines/ui/PipelineDetailPage.<topic>.css has no unexpected raw <category> literal"`, all
     `passed`.
   - No base title is removed or renamed. The entry's own 5 titles remain.
   - No other title is added.
   - The compare script fails on any added title outside that computed set.
   - `jest-titles-compare.txt` lists the added set explicitly.
   - Also state that any other guard whose titles are generated per file (none found in this review; the executor's D5
     search re-checks) would fall under the same pre-declared rule rather than an ad-hoc exception.
   - Update proposal.md's "Identical jest title multiset" to match.

### Non-blocking notes

- design.md Context says `HANDLER_CASES` is at :105-559. It is actually :105-557 (`];` at :557, `EMIT_CASES` at :560).
- `HandlerCase` (an interface at fixtures :91) is needed by the part modules, and D2 says "no part imports the facade".
  So `HandlerCase` must move to the shared sibling, or be type-imported. Say which, so the executor does not stall or
  add a facade type import.
- D6(e) "`Object.keys` of the `pipelineService` and `pipelineDraft` modules": under ts-jest CommonJS output, re-exports
  change key ORDER. Say the keys are sorted before comparing, or the probe will show a harmless false difference.
- `PipelineDetailPage.test.tsx` (3,992 lines, an R header of about 190 lines) will become roughly 20 or more part files.
  This is allowed, but the PR table and `split-map.txt` should make that reviewable.

### Gate-defect check (CON-160)

No report drilled into here discloses unsound evidence mtimes, and no claim here rests on mtime ordering.
