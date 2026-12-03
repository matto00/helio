## Skeptic Report — design gate (round 3, skeptic-design-3.md)

I reviewed at worktree HEAD a6aaa3a5434628d069f3dea78f8ea367d15b85fa, which is the base. The change dir holds
untracked planning artifacts only. Every finding below comes from my own commands against the worktree.

### What I verified (with evidence)

- **Spawn guard.** `assert-cwd.sh` printed `READY ambient=/home/matt/Development/helio branch=task/split-pipelines-state-files/HEL-1966`.
- **Inventory.**
  - I ran `git ls-files` + `wc -l` over `features/pipelines/{state,hooks,types,services}/` plus files directly in
    `ui/`, JSON excluded. Result: **20 files, 16,818 lines** over 400. This matches design Context.
  - There is no other over-limit file in `features/pipelines` outside the `ui/` subfolders.
  - `.openspec.yaml` exists with `skip_specs: true`.
- **Round-2 CR1 (D6(a) vs `SWEPT_FILES`) is fixed.**
  - `tokenAuditSweep.css.test.ts:106-107`: each of the 5 `runCategoryGuard` calls (:212-221) opens
    `describe("HEL-439 token audit sweep — <category>")` with `it.each(SWEPT_FILES)("%s has no unexpected raw <category> literal")`.
  - The stale-baseline `it` (:114) is per category, not per file, so re-pinning `SPACING_BASELINE` adds or removes no
    title.
  - So adding N parts adds exactly 5×N titles, and D6(a) now pre-declares exactly that set:
    - all of them `passed`;
    - the entry's 5 titles are kept;
    - any other added, missing or renamed title fails the compare.
  - proposal.md Impact and tasks.md 5.1/C7 match D6(a).
  - The rule closes the vacuous path: tasks C7 says parts are never left out of `SWEPT_FILES` to keep titles equal.
    `findRawHits` (:79-94) reads raw text with no `@import` resolution, so leaving the parts out would scan zero rules,
    and the D3 `gap: 7px` red arm would catch that.
- **No other guard adds per-file titles.** If one did, D6(a) would have to declare it and does not.
  - I searched every jest file that walks directories and uses `.each`: `chartTypes.guard`, `referenceMarks.guard`,
    `patchSetTargetKinds.guard` (all `schemas/` JSON), `motionPrimitiveLiterals` (its own dir),
    `reducedMotionScopeGuard` (only files containing `@media (prefers-reduced-motion: reduce)`, and
    `PipelineDetailPage.css` has none) and `failClosedRoleGuard` (a fixed title list).
  - I also searched template-literal titles in `theme/`, `test/`, `shared/` and `features/pipelines`. The only
    interpolated ones are category or code names, never file names.
  - `pipelineHoverGating.css.test.ts` and `featureHoverGating.css.test.ts` iterate `PIPELINE_GUARDED_FILES` inside
    fixed-title tests.
  - `sessionResetGuard.test.ts` uses fixed titles.
  - The root jest suite ignores `/frontend/`.
  - D6(a)'s catch-all ("any other guard ... falls under this same rule") is therefore a backstop with no known case.
- **The other stylesheet name pins are all named in D3/D5.**
  - `git grep PipelineDetailPage\.css` over `frontend scripts e2e .github package.json .husky DESIGN.md CONTRIBUTING.md MISTAKES.md docs`.
  - Working pins: `PipelineDetailPage.css.test.ts:10`, `disclosureSummary.css.test.ts:20`, `cssHoverGating.ts:98`,
    `tokenAuditSweep.css.test.ts:62,184-186` and `elevationTokenGuard.css.test.ts:281`.
  - Everything else is comments, plus `DESIGN.md:1811` (no line number).
  - Nothing outside `cssHoverGating.ts` and the two hover guards reads `PIPELINE_GUARDED_FILES`, and nothing outside
    `networkGuard.ts` reads `NETWORK_ALLOWLIST`, so no length assertion is hidden elsewhere.
- **Session guard and the source splits (D2).**
  - `detectModuleState` (`sessionResetGuard.test.ts:72-91`) exempts `createSlice`/`createAsyncThunk`/`createSelector`
    (`LIBRARY_FACTORIES`).
  - Moving the `outputsSlice` thunks (:111-238) to a sibling therefore adds no detected identifier.
  - `HANDLER_CASES = [...A, ...B]` and non-empty part arrays are not flagged either.
  - The pinned ids (`stepCounter`, `AI_STEP_KINDS`, `EMPTY_OUTPUTS`) stay put per D2.
  - No in-scope source calls `registerSessionReset`/`declareSessionResetCoverage` or reads storage. `keptDraft.ts` is
    out of scope.
- **Fixtures claims hold.** `HandlerCase` interface is at :91, `SECONDARY` at :103 (used at :515-537), `HANDLER_CASES`
  at :105-557, and `EMIT_CASES` at :560. The round-2 notes on `HandlerCase` placement and sorted `Object.keys` are now
  in D2 and D6(e).
- **`pipelineService` internal calls.** The only top-level function called by name inside the module is `getPipelines`
  (from :31). This matches D2's network-mock rule.
- **Network allowlist.** `networkGuard.ts:33-39` has 5 HEL-1579 entries, matched by `endsWith("/"+suffix)`, and an
  allowlisted file fails at zero requests. D4's per-part entry rule and its "new names never equal an existing path"
  rule are sound.

### Verdict: CONFIRM

D6(a) now handles the per-part titles from the token-audit sweep with an exact computed set and a fail-closed compare.
The round-1 and round-2 fixes hold against the tree. I found no remaining path by which a split changes behaviour, or a
guard becomes silently vacuous, while every gate stays green.

### Non-blocking notes

- **Write the computed set in the reduced form.** The compare reduces each test to
  `ancestorTitles > title | status` (3a's `reduce-titles.mjs`). So each pre-declared title is
  `HEL-439 token audit sweep — <category> > features/pipelines/ui/PipelineDetailPage.<topic>.css has no unexpected raw <category> literal | passed`.
  The five category strings are exactly `spacing (margin/padding/gap)`, `color (hex/rgb/rgba)`, `font-size`,
  `font-weight` and `font-family`. Getting this wrong fails loudly, not silently, but stating it saves a cycle.
- **Update the hardcoded root in the copied compare script.** 3a's `compare-titles.mjs` hardcodes `ROOT` to 3a's
  worktree path. The adapted copy must point at this lane, or every split file shows as `NEW`/`DIFF`, which is loud.
- **Header comments can trip the sweep.** A part's added header comment is scanned raw by `tokenAuditSweep` (comments
  are not stripped). Keep such headers free of `#hex`, `gap:`/`padding:` and similar literals, or the sweep goes red.
- **File location.** `featureHoverGating.css.test.ts` sits directly in `frontend/src/`, not `theme/`. The design's
  reference without a directory is correct.

### Gate-defect check (CON-160)

None of the reports I drilled into discloses unsound evidence mtimes, and no claim in this report rests on mtime
ordering.
