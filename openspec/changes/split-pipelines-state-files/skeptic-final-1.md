## Skeptic Report — final gate (round 1, skeptic-final-1.md)

Reviewed HEAD `52c5d7aa44eee2a81b32ade50e1b3cec381957d6` against the base resolved live with `resolve-review-base.sh`:
`a6aaa3a5434628d069f3dea78f8ea367d15b85fa`. Spawn-cwd guard: `READY ambient=/home/matt/Development/helio
branch=task/split-pipelines-state-files/HEL-1966`. All scratch is in
`/home/matt/Development/helio/.concertino/scratch/HEL-1966/skeptic-final-1/`. The base comparison tree was a
`git worktree add --detach` under that scratch directory, removed after the run.

### What I verified (with evidence)

All of the checks below are my own fresh runs. I did not reuse the executor's or the evaluator's numbers.

1. **Line counts.**
   - `git ls-files` plus `wc -l` over `features/pipelines/{state,hooks,types,services}` and the files directly in `ui/`.
     The only file over 400 lines is the excluded `state/__fixtures__/nodeCapabilitiesParity.json` (1107).
   - Every A/M file in the diff is at or under 400 lines, except `theme/elevationTokenGuard.css.test.ts`. That file was
     already 467 lines at base and is still 467. The PR edits one line of it and does not grow it, and it is out of scope.
   - `state/outputsSlice.ts` is 397 lines.
2. **Jest.**
   - Full frontend run at head (`nice -n 19`, `--maxWorkers=3`): 1040 suites and 11279 tests passed.
   - Full run at base in the detached worktree: 1000 suites and 11264 tests passed.
   - Title multiset diff, head minus base: exactly the 15 pre-declared tokenAuditSweep titles (5 categories x 3 new CSS
     parts). Nothing is missing, and there are 0 non-passed tests on either side.
3. **Titles per original file.**
   - Each new test file's titles were assigned to the unique base file that contains all of them.
   - All 11 split originals are EQUAL as multisets: `PipelineDetailPage.test.tsx` 130/130 over 16 files, `pipelinesSlice`
     80/80, `stepNarrowing` 54/54, `spine` 43/43, `spineEditing` 35/35, `draftMode` 25/25, `switch` 17/17,
     `draftCreate` 12/12, `createPlacement` 11/11, `runHistory` 11/11, `analyze` 8/8.
   - No base test file disappeared.
4. **Export surfaces.**
   - I wrote a TypeScript-compiler script, `exports.cjs`, that lists every export of the 8 original source modules with
     its value/type flags and its full type string.
   - Base and head outputs (295 lines each) are IDENTICAL by `diff`.
5. **Source moves are verbatim.**
   - I compared the multiset of removed against added lines over the whole production-source diff (`movecheck.cjs`).
   - Every removed line is re-added, except these allowed differences: import lines; `export` added to the five
     `outputsState` declarations; and the `usePipelineDraftMutators` plumbing (`setOverlayIfEditable` deps
     `[]`->`[editableRef, setOverlay]`, and 13 deps arrays gaining `staleRestoredRef`).
   - The only new text is facade re-exports, part headers, the `HANDLER_CASES` spread and `addScheduleCases(builder)`.
     This matches allowed-diffs.txt.
6. **Hook order.**
   - `usePipelineDraftMutators` declares 14 `useCallback`s in the base order (setOverlayIfEditable, setConfig, ...,
     appendOps). It is called at the base position, between `clearDropped` and `discard`.
   - The returned object is unchanged.
7. **pipelinesSlice.** The 12 schedule `addCase`s move verbatim into `addScheduleCases`, which runs last. There is no
   `addMatcher` in either file, so case order cannot matter.
8. **CSS.**
   - The three parts concatenated equal base `PipelineDetailPage.css` except for two trailing blank lines (`diff`:
     `258d257`, `498d496`).
   - Vite build at base and at head, each to its own scratch outDir: 12 CSS assets each, the same hashed filenames, and
     the concatenated sha256 is identical (`26db23bd…3641`). Built CSS is byte-identical.
9. **Guards are not blinded.**
   - **Network allowlist.** It adds 15 parts of `PipelineDetailPage.test.tsx` and 3 parts of `draftCreate`. The guard
     fails an allowlisted file in `afterAll` when it makes zero requests (networkGuard.ts:149-155), and jest is green,
     so every listed part really makes requests. No entry was widened beyond parity.
   - **Hover partition.** `PIPELINE_GUARDED_FILES` adds the 3 parts, so the feature-wide walk excludes them and the
     pipeline guard scans them.
   - **Token sweep.** The 3 `SPACING_BASELINE` re-pins point at `gap: 4px` (`base.css:182`, `base.css:240`,
     `stepConfigs.css:138`, checked with `sed -n`).
   - **Elevation pin.** The `border-radius: 4px` count-1 pin moves to `base.css`, which has exactly one such line, at
     :252.
   - **CSS text readers.** Every text reader of the entry file (`PipelineDetailPage.css.test.ts`,
     `disclosureSummary.css.test.ts`) now uses `readCssWithImports`. Nothing else in `src/` or `e2e/` reads the entry as
     raw text, so no `not.toContain` became vacuous.
   - **Session allowlist.** It is unchanged. `stepCounter` and `AI_STEP_KINDS` stay in `stepNarrowing.ts`, and no new
     module-level `let` or collection exists in any new source module.
10. **D4a.**
    - `PipelineDetailPageMockFactories.ts` imports nothing. `pipelineServiceMock()` returns base lines 67-95's object
      verbatim, comments included.
    - All 16 files in the `PipelineDetailPage.test.tsx` family use the same one-line delegating `jest.mock` on the
      byte-identical path.
    - The per-file `jest.mocked(...)` handles stay in each part, and the mocked module is resolved through each file's
      own registry, so handle identity is preserved.
11. **Lint-disables and gates.**
    - Zero `eslint-disable`, `@ts-ignore`, `@ts-expect-error` or `prettier-ignore` lines were added or removed anywhere
      in the frontend diff.
    - `npm run lint`, `format:check`, typecheck, `check:tokens`, `check:openspec` and `check:repo-integrity` all exit 0.
12. **No new import cycles.**
    - The moved service and narrowing modules import only `httpClient`, `outputFreshness`, `draftOps`, types,
      lucide-react and `ui/stepConfigs/*`.
    - None of the `ui/stepConfigs` modules they import from imports `stepNarrowing`.
13. **Running app.**
    - I ran `start-servers.sh` on 7398/10305 with the lane DB, and `assert-phase servers` PASSed. I registered a throwaway
      `example.com` user, instantiated the finance template, and opened the pipeline detail page at 1440.
    - In dev, one rule from each end of each of the 3 CSS parts is present exactly once in `document.styleSheets`.
    - Screenshots of the Cast and Group & aggregate step configs in dark and light render normally. This is consistent
      with the byte-identical built CSS. Evidence:
      `/home/matt/Development/helio/.concertino/runs/HEL-1966/evidence/.concertino/scratch/HEL-1966/skeptic-final-1/pdp-dark-aggregate-1440.png`
      and `.../pdp-light-aggregate-1440.png`.
    - The only console error is a 404 on `GET /schedule` for an unscheduled pipeline. That is expected behaviour, and
      the code path moved verbatim.
    - I deleted the user by exact id with `buildUserDeleteSql`, which left 0 users and 0 pipelines, and stopped the
      servers with `stop-servers.sh` (`STOPPED ports=7398,10305`).

### The two unruled deviations, judged on merit

- **outputsSlice moves state, types and helpers to `outputsState.ts` instead of moving the thunks: sound.**
  - `previewOutput` and `previewUnsavedOutputStep` dispatch `outputsSlice.actions.bumpPreviewToken` (outputsSlice.ts:139
    and :162). Moving those thunks out would create a value import cycle between the slice and the thunks.
  - The chosen move is pure: helpers gain `export`, and the bodies are byte-identical. It reaches 397 lines, and the
    slice's public exports are unchanged (item 4).
- **`staleRestoredRef`, and `[editableRef, setOverlay]`, added to the `useCallback` deps: sound and behaviour-neutral.**
  - `editableRef` is `useRef` (usePipelineDraft.ts:59), `staleRestoredRef` is `useRef` (:90), and `setOverlay` is a
    `useState` setter (:53). All three have stable identity for the hook's lifetime, so memoisation is unchanged.
  - The alternative was an exhaustive-deps disable, which the brief discourages.

### Verdict: CONFIRM

### Non-blocking notes

- **The evidence does not match the tree for two line counts.** Correct this before the PR body is written, because the
  AC requires the before and after counts in the PR.
  - `evidence/line-counts-after.txt` and `evidence/pr-table.txt` say `usePipelineDetailPage.analyze.test.tsx` = 363 and
    `analyze.runCompletion.test.tsx` = 235. The tree has 364 and 234.
  - The cycle-2 header edit changed these counts. Every other entry I checked matches.
- `evidence/header-budget-pdp.txt` names an intermediate `PipelineDetailPage.pipelinedetailpage*.test.tsx` layout that
  does not exist at HEAD. It is a historical measurement, not a tree claim, but a one-line label saying so would help
  readers.
- Disclosure: I navigated the shared Playwright MCP tab to 7398 before checking which page it was on. Every later action
  was on 7398.
- Carried forward from the evaluator: there is latent order coupling between the describes of base
  `PipelineDetailPage.test.tsx`. It is a follow-up candidate, not a defect of this PR.
