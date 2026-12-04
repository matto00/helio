## Context

Base: `origin/main` 275e6a7b7 (3a HEL-1965, 3b HEL-1966, 3c HEL-1967, 3d HEL-1968 merged). Scope rule (sub-wave 3e):
every tracked file over 400 lines (`git ls-files` + `wc -l`) under the nine smaller `frontend/src/features/` folders
(`ask`, `assistant`, `auth`, `commandPalette`, `home`, `onboarding`, `patchSets`, `settings`, plus any other feature
folder outside 3a-3c's groups) and `frontend/src/landing/`, excluding binary JPEGs (`landing/shots/`), generated jest
snapshots and JSON fixtures. Measured at 275e6a7b7: 12 files, **7,565 lines** (the ticket's inherited "7,625" is a
mis-sum of the same counts; the PR table uses task 1.2's re-measured value). Counts identical to the HEL-1947
inventory's 3e group at 64a64faed; the
orchestrator's premise check found these are the ONLY non-binary/non-JSON/non-snapshot files under `frontend/src/`
still over 400):

- Production source (1): `features/settings/state/settingsSlice.ts` 649 — `extractErrorMessage` :51, state types
  `AsyncStatus`/`PreferencesState`/`AgentMemoryState`/`MfaState`/`BetaAccessState`/`ApiTokensState`/`SettingsState`
  :58-149, `initialState` :150-~200, 15 exported `createAsyncThunk`s :202-392, `createSlice` :393-645, exports :646-649
  (`export type { SettingsState }`, three action creators, `settingsReducer`).
- CSS (2): `features/home/ui/HomePage.css` 962, `landing/landing.css` 615.
- jest tests (9; `hdr` = line of the first top-level `describe`, `d` = top-level describes, `m` = top-level
  `jest.mock` calls): `ask/ui/AskPanel.test.tsx` 461 (hdr 122, d 4, m 3),
  `assistant/state/assistantConversationsSlice.test.ts` 689 (48, 7, 1), `assistant/ui/ActiveConversationPanel.test.tsx`
  714 (51, 1, 1), `auth/state/authSlice.test.ts` 548 (54, 12, 1), `commandPalette/ui/CommandPalette.test.tsx` 690 (113,
  4, 4), `onboarding/ui/OnboardingChecklist.test.tsx` 472 (43, 2, 2), `patchSets/state/patchSetsSlice.test.ts` 422 (45,
  1, 0), `patchSets/ui/PatchSetReviewPage.test.tsx` 658 (170, 1, 3), `settings/state/settingsSlice.test.ts` 685 (96, 14,
  2).

Plus the owner-ruled PipelineDetailPage describe isolation (from 3b): 3b split `PipelineDetailPage.test.tsx` and placed
the describes that depend on the main describe's `beforeAll(stubDialogMethods)` and its leaked `analyzePipeline`
default into parts that re-open `describe("PipelineDetailPage")` with its hooks verbatim and a main test ahead of them
(3b `evidence/serial-check.txt`, `allowed-diffs.txt:29`: cancelConfirmation, renameBeforeunload, stepPreview,
scheduleBar). That list is illustrative, not the authority: the design-gate skeptic measured `metaBar.test.tsx` (375
lines) leaking too ("Share menu item", "pinned footer actions + header actions menu" — no hook at all, relies on the
main describe's whole `beforeEach` — and "dirty-state detection" fail alone). D5(ii)'s measurement is the authority.
`stubDialogMethods` (`pipelineMobileTestKit.tsx:66`) overwrites `HTMLDialogElement.prototype` methods
with `jest.fn`s, file-global once called. jest config sets no `resetMocks`/`restoreMocks`/`clearMocks`.

Prior art, binding as the method: the 3a-3d archives (`openspec/changes/archive/2026-12-03-split-frontend-src-files/`,
`-split-pipelines-state-files/`, `-split-pipelines-ui-dashboards-sources/`,
`2026-12-04-split-shared-app-theme-files/` design D1-D7 + D4a) and their proof scripts (main checkout
`.concertino/runs/HEL-1966/evidence/scratch/`, `.concertino/runs/HEL-1967/evidence/`,
`.concertino/runs/HEL-1968/evidence/`, the parent wave's run `evidence/scratch/`), and
`frontend/src/test/readCssWithImports.ts`. This design restates every rule it relies on; where it differs from 3d it
says so. `driver-brief.md` (this directory) binds every sub-agent.

## Goals / Non-Goals

**Goals:**
- Every one of the 12 files at or under 400 lines (`wc -l`, after Prettier); every NEW file at or under 400; every
  PipelineDetailPage part D5 touches at or under 400 (fix-in-PR rule: a part D5 grows past 400 is split, D5).
- Zero behaviour and visual change, proven by D6.
- Every original module path keeps its export surface; no production importer changes.
- Every PipelineDetailPage top-level describe passes when run alone; every PipelineDetailPage part passes alone and in
  reverse and seeded-random order (D5).
- A recorded close-out list for HEL-1947 (D8).

**Non-Goals:**
- Changing any test title, describe chain, hook, timeout, body or assertion in the 9 split files, except the counted R1
  `readFileSync` -> `readCssWithImports` substitutions D3 requires (none of the 9 reads a split stylesheet at base:
  checked by the executor).
- Fixing a bug or flake found while splitting (raised to the orchestrator as follow-up triage).
- `frontend/index.html` (422, outside `frontend/src/`; D8). Any file outside scope; a name-pin edit outside scope is
  line-neutral or shorter.

## Decisions

1. **Scope: the 12 files + the PipelineDetailPage isolation.** The PR lists the 12 with before/after counts.

2. **`settingsSlice.ts`: the original path is the facade (pure-function/data class of 3d D2).**
   - Moves, whole top-level declarations, verbatim: state types + `initialState` (+ `extractErrorMessage` if only thunks
     use it, else beside its users) to `settingsSliceState.ts`; the 15 thunks to `settingsThunks.ts` (or two siblings by
     topic, e.g. preferences/memory vs MFA/beta/tokens, each at or under 400). `createSlice` (name, `initialState`
     reference, `reducers`, `extraReducers`) stays in `settingsSlice.ts` verbatim, as do the three action-creator and
     `settingsReducer` exports. Every former export is re-exported from `settingsSlice.ts` (value and type), including
     `export type { SettingsState }`. New names checked free with `git ls-files`. No sibling imports the facade (no
     cycle). A type previously un-exported gains only an added `export` (listed in `evidence/allowed-diffs.txt`).
   - Every `createAsyncThunk` type-prefix string is unchanged (moves verbatim), so every action `type` is unchanged.
   - Services the thunks import keep the SAME module specifier resolution; `jest.mock(<service path>)` in
     `settingsSlice.test.ts` and in every other test that mocks a service the thunks call keeps intercepting because
     jest mocks by resolved module, not by importer (proven by D6a: full suite green, and a red arm: in a scratch copy
     remove one service `jest.mock` from a settings part and see it fail).
   - Proof: D6(c) export surface, D6(e) runtime identity (sorted `Object.keys` of the module; every action creator's
     `.type`; every thunk's `typePrefix` and `.pending/.fulfilled/.rejected.type`; `settingsReducer(undefined, {type:
     "@@INIT"})` deep-serialised; the reducer applied to a fixed action sequence covering every `extraReducers` case and
     reducer; `store.getState().settings` shape from `store/store.ts` serialised), equal at base and head.
   - Alternative considered: moving importers to new paths. Rejected (importer edits, bigger review surface).

3. **CSS: ordered parts behind the original file, cascade unchanged, readers repointed** (3d D3, restated).
   - Each stylesheet keeps its path and becomes an import-only entry: at most one header comment, then one
     `@import "./<Stem>.<topic>.css";` per part in source order, NO rules. Parts are siblings `<Stem>.<topic>.css` (names
     checked free), each starting with a comment or rule, never `@import`. Rules, selectors, declarations and comments
     move verbatim (comments not reworded). Cuts fall between top-level rules/at-rule blocks, never inside one, and never
     separate rules a guard groups (focusRingTokenGuard's `${relFile}::${selectorBase}` grouping: all rules of a selector
     base, its `:focus-visible` and its `@media (hover: hover)` variant in one part; `reducedMotionScopeGuard`'s
     reduced-motion block with its `[data-motion="off"]` twins in one part). A part's header comment carries no
     token-like literal (`#hex`, `gap:`, `padding:`, `box-shadow:`).
   - `landing.css`: its importer (`landing/landing.ts`) keeps importing it; any `url(...)`/`@font-face` stays valid
     because parts are siblings in the same folder; D6(f) covers it. `HomePage.css`: `HomePage.tsx` keeps importing it.
   - **Reader inventory (measured at base; the executor re-confirms exhaustively in `evidence/name-pins.txt`).**
     - (R1) jest text readers by path -> `readCssWithImports(<same path expr>)` + import line, each shown red once (plant
       the guarded violation or remove the asserted rule in a MOVED part; pre-repoint reader shown to read only the
       entry): `features/home/ui/HomePage.css.test.ts:14`, `features/home/ui/TimelineMark.nudge.test.tsx:38`,
       `features/dashboards/ui/DashboardChipRow.css.test.ts:58` (its `body(...)` helper ALREADY reads through
       `readCssWithImports` at base: no substitution, red proof only; :73 is a call), `landing/landingFonts.css.test.ts:4`. Any further reader found gets the
       same handling.
     - (R2) walks (e.g. `featureHoverGating.css.test.ts`, `scripts/check-tokens.mjs`, `focusRingTokenGuard`/
       `elevationTokenGuard`/`motionTokenGuard` walks, `reducedMotionScopeGuard` which EXCLUDES the `landing/`
       directory by dirname — parts stay in that directory, so still excluded; recorded) pick up parts automatically:
       base/head outputs identical, count thresholds recorded, red once per walk kind.
     - (R3) comment/label only (e.g. `e2e/support/hel1735-feature-hover.ts:55` `rule:` label): no code change, recorded.
     - Forbidden: adding a resolver or any code change to a file that does not read a stylesheet by path.
   - **Path-keyed inclusion/exclusion and exception/baseline pins follow the rule to the part, red once**
     (`tokenAuditSweep` `SWEPT_FILES`/`SPACING_BASELINE`, `elevationTokenGuard` exceptions incl. template-built paths,
     `focusRingTokenGuard`, `motionTokenGuard`, `themeParityGuard`, hover-gating lists, any list keyed on either path).
     Per-file generated guard titles that change are declared before the head run (D6a).
   - Proof (D6f): (1) concatenation of the parts in `@import` order byte-identical to base except at most one header
     comment per part; (2) parser parity (`extractRules`/`parseRules` over entry + parts = base multiset of preludes),
     red once on a scratch "imports followed by a rule" entry; (3) production build's emitted CSS byte-identical at
     base and head after stripping asset hash names, and the CSS asset list (names minus hash, sizes) identical;
     `scripts/check-landing-build.mjs` green at head.

4. **Tests: split by describe group into `<stem>.<topic>.test.ts(x)`; D4 + D4a for the 9 files** (3d D4 restated).
   - **Boundaries.** Top-level describes where they suffice; a describe too big for one part is RE-OPENED in each part
     holding some of its tests, header byte-identical; inside, cuts fall between nested describes, else between
     `it`/`test` calls, keeping order. The original path keeps the first group. New names never equal an existing path.
     `evidence/split-map.txt` lists every head test file in scope with its base original and every helper with its one
     original.
   - **Moved once to NEW helpers** under the feature's `test/` folder (`features/<f>/test/<OriginalStem>MockFactories.ts`; `features/home/test/` already exists with `homeFixtures.ts`, `renderHome.tsx`, never reused as a helper target;
     factory bodies only, and `<OriginalStem>Fixtures.ts(x)` / `<OriginalStem>Helpers.ts(x)`; never a pre-existing
     module; created only when needed): (i) every FILE-level declaration never reassigned anywhere in the file
     (constants, fixtures, pure helpers, types), EXCEPT `jest.mocked(...)` handles, when two or more parts use it (a
     single-part declaration stays in its part); (ii) the BODY of every `jest.mock` factory of a split file, verbatim,
     as an exported zero-parameter function `return <factory's returned expression>;`. Shells and added `export`s listed
     in `allowed-diffs.txt`.
   - **Helper placement guards.** Before creating any `features/<f>/test/` folder, confirm every guard walking that tree
     (e.g. `sessionResetGuard`, `modalDialogRegistry.guard`, `failClosedRoleGuard`, any whole-tree TS/CSS walk,
     `NETWORK_ALLOWLIST`/`PIPELINE_GUARDED_FILES` path lists) tolerates it; record in `name-pins.txt`.
   - **Stays in every part, verbatim and in base order:** each `jest.mock(<path>, ...)` as one statement delegating to
     the helper, e.g. `jest.mock("../services/x", () => require("../test/AskPanelMockFactories").xMock());` (path
     argument byte-identical; a factory-less automock stays factory-less; never omitted from a part); every other
     `jest.*` call; every hook; every mutable binding; every describe-scoped declaration (never hoisted); every bare
     call statement other than `describe`/`it`/`test`.
   - **Allowed omission:** a repeated declaration may be omitted from a part only when it is not a hook/`jest.*`/bare
     call, nothing repeated in that part reaches it, and no test in that part uses it (required where lint would flag it
     unused). Listed per part in `evidence/serial-check.txt`.
   - **Mock-handle identity.** A reconfigured `jest.fn` is the same instance the mocked module exports in that test
     file; `jest.mocked(x)` handles stay per part or in a non-factory fixtures helper; a factory module imports nothing
     that resolves to a path the original mocks (`evidence/mock-identity.txt`); a file-level `mock`-prefixed const
     passed into a factory is created inside the helper factory and read back via `jest.requireMock(<path>)`, each
     rewiring listed.
   - **Cross-describe leakage in the 9 files.** Checked per file before choosing boundaries (each top-level describe run
     alone via an anchored `-t`); tests that read state another describe wrote stay in one part. Unlike the
     PipelineDetailPage ruling (D5), the owner has NOT ruled new setup for these 9: if one relies on leaked state, its
     describes are kept together verbatim and the finding is raised as follow-up triage.
   - **Header budget.** Per-part repeated line count recorded in `serial-check.txt`; every part at most 400 lines after
     Prettier. If a group cannot fit, stop and escalate (never trim, never add a lint-disable).
   - **Network guard.** Any of the 9 in `test/networkGuard.ts` `NETWORK_ALLOWLIST` gets every part added (listed, red
     once); otherwise no edit.
   - **Helpers are never tests:** names do not match `testMatch`; `jest --listTests` at head lists no helper; no
     `describe`/`it`/`test`/hook call in a helper.
   - **Proof the delegated mocks still intercept** (red arms in scratch copies, reverted): (1) per original and each
     distinct mocked path, delete ONE delegating `jest.mock` line from ONE part -> that part red (an insensitive path is
     reported with the base file shown equally insensitive); (2) make one helper factory return a different value -> a
     part red; (3) re-declare one reconfigured handle as a fresh `jest.fn()` -> red or identity probe fails. Outputs in
     `evidence/pin-red-mock-delegation.txt`, `evidence/mock-identity.txt`.

5. **PipelineDetailPage describe isolation (owner ruling 2026-12-03; NEW vs 3d — the one place this change adds setup).**
   - **Scope:** every `features/pipelines/ui/PipelineDetailPage*.test.tsx` part and `pipelineDetailPage*`/
     `pipelineMobileTestKit` helpers they share (test files only; zero production file changes, checked by
     `git diff --stat` over non-test paths).
   - **Red first (C12).** At base, run (i) each PipelineDetailPage part alone (one jest invocation per file), (ii) each
     TOP-LEVEL describe of each part alone (`-t` anchored on the describe's full name, `--testPathPatterns` the one
     file; a describe whose name is re-opened in the same file is run as all its occurrences), and (iii) all parts in
     reverse file order and with jest's WITHIN-FILE `--randomize --seed=<n>` for three named seeds (the meaningful mode:
     each part has its own jsdom, so file order alone proves nothing; reverse file order is recorded for completeness).
     Every failure is recorded with its cause (missing `stubDialogMethods`, missing `analyzePipeline` default, or other)
     in `evidence/pdp-isolation-red.txt`, COMMITTED before any test edit.
   - **Exact selection (design-gate revision 2).** Because `PipelineDetailPage` (the re-opened main describe, 13
     occurrences) is a whitespace-delimited prefix of about 30 sibling describe names, an anchored `-t '^<name>'` can
     over-select. For each describe, the `-t` pattern is an alternation of that describe's EXACT full test names
     (`ancestorTitles` + title joined by spaces), each regex-escaped and anchored `^...$`, generated by a scratch script
     from the base `--json` inventory. Each run uses `--json`; the set of tests that ran (`assertionResults` with status
     != `pending`) must EQUAL that describe's expected set, else the run is invalid (not a pass). The selected-vs-expected
     comparison is recorded per describe in the red evidence and in the green proof.
   - **Line budget (design-gate revision 1).** The verbatim copy may grow a part past 400 (e.g. `metaBar.test.tsx` 375
     with three describes failing alone, one with no hook, needing the main describe's `beforeAll` plus ~60-line
     `beforeEach`). Any PipelineDetailPage part that would exceed 400 after D5 is split per D4/D4a in this PR: by
     top-level describe into a new `PipelineDetailPage.<topic>.test.tsx` sibling (name checked free), header (imports,
     delegating `jest.mock` lines, file-level per-part declarations) per D4/D4a, every title kept; D6(a) titles, D6(b)
     parity (base = 275e6a7b7 original part, allowed difference = the listed D5 additions) and D5's (i)-(iii) proofs
     re-applied to the resulting parts. No shared setup helper is introduced (option rejected: the main `beforeEach`
     closes over per-part `jest.mocked` handles, so a helper would not be verbatim).
   - **Intra-describe order dependence.** If a seed under (iii) exposes a test-order dependence INSIDE one describe,
     that is not a describe-level leak D5 may fix: the executor stops and the orchestrator raises it as an escalation
     (it would leave (iii) unable to go green), with the seed and failing titles.
   - **Fix, minimal and per describe.** For each describe that fails alone, add to THAT describe the setup it relied on,
     copied verbatim from the describe it leaked from: the `beforeAll(() => { stubDialogMethods(); })` (or the exact base
     form) and/or the `beforeEach` statement(s) that set the `analyzePipeline` (or other) mock default. No test body,
     title, assertion or timeout changes; no production change; no global change to jest config. A describe that
     passes alone is not touched. The "main test ahead" placeholders 3b introduced stay (they are real tests whose
     titles must be kept), but no describe may depend on them any more.
   - **Hook placement (design-gate round-2 note).** Copied hooks are inserted as the FIRST statements of the describe,
     BEFORE the describe's own hooks, so they run in the same order the leaked state originally preceded them (a copied
     `beforeEach` placed after the describe's own one would override, e.g., Share menu item's `ownedPipeline` with the
     main describe's `defaultPipeline`, and pass for a different reason). Where copying the whole main hook would
     re-set something the describe sets itself, the executor may copy only the missing statements instead; either
     choice is stated per describe in `pdp-isolation-allowed-diffs.txt`, and the describe's tests are shown to pass in
     suite with the same assertions as at base. Any new `PipelineDetailPage.<topic>.test.tsx` that D5 creates gets the
     D7 name-pin search too (`NETWORK_ALLOWLIST`, the networkGuard.ts HEL-1966 comment block, tooling that lists PDP
     parts). Exact-selection `-t` runs are invoked via `child_process` with an argv array, never a shell string.
   - **Idempotence check.** `stubDialogMethods` re-run in a describe that already had it applied is harmless
     (reassigns the prototype methods to fresh `jest.fn`s); any test that asserts call counts on those `jest.fn`s is
     listed and shown unaffected (same pass, alone and in suite).
   - **Other leaks found** (not one of the two named kinds): fixed the same way only if the fix is setup copied
     verbatim from the describe it leaked from; anything else is raised as follow-up triage.
   - **Green proof.** After the fix, (i)-(iii) all green; titles multiset of the PipelineDetailPage parts unchanged
     (D6a); every added statement listed in `evidence/pdp-isolation-allowed-diffs.txt` with the describe it was copied
     from. Mutation: remove one added setup statement -> that describe red when run alone (committed `.txt`).

6. **Evidence (replaces red-first for the pure splits; D5 has its own red).** Base evidence captured and committed
   BEFORE any source edit. Proof scripts copied from the 3a-3d evidence folders into
   `/home/matt/Development/helio/.concertino/scratch/HEL-1969/` and adapted there (originals untouched, any hardcoded
   `ROOT` repointed). Outputs committed as `.txt` under `openspec/changes/split-small-features-landing-css/evidence/`.
   Base-side files are read with `git show 275e6a7b7:<path>` or a `git worktree add --detach` checkout under scratch,
   removed when done. If split files are produced by a generator script reading base blobs, it is named in the PR and
   its output proven verbatim (D6b).
   - (a) **jest title inventory.** Full frontend suite `--ci --json` (3 workers, `nice -n 19`) at base and head, each
     entry `ancestorTitles > title | status`; multisets equal, totals per status equal, head count >= base count, equal
     per ORIGINAL file via `split-map.txt`; base fully green. Any guard generating titles per file has its added/removed
     set declared BEFORE the head run.
   - (b) **Declaration-level parity for the 9 test files** (3b's `parity-d4a.cjs` as 3c/3d used it): leaf statements
     keyed by enclosing header, multisets equal; duplicated setup leaves count once if byte-identical; test leaves never
     deduplicated; `expect(` counts per original equal; delegating `jest.mock` statements match their base factory;
     per-part per-scope setup subsequence check with listed omissions; red arms (1)-(5) and (6i)-(6iii) as in 3c/3d. The
     PipelineDetailPage parts are checked with the same parity tool against base, with D5's added statements as the
     only allowed difference (listed).
   - (c) **Export surface.** For `settingsSlice.ts`: TypeScript checker export list (name, value/type-only) and
     `typeToString` of each export's type equal at base and head (`evidence/exports-compare.txt`); every importer listed;
     importer files changed: zero. Also `RootState['settings']` type string equal.
   - (d) **Gates.** `npm run typecheck`, `npm run lint` (zero warnings), `npm run format:check`, full frontend jest,
     `npm run build`, every root `npm run check:*` the pre-commit hook runs (incl. `check-tokens`, `check-landing-build`
     if wired), green at head.
   - (e) **Runtime identity** for `settingsSlice.ts` per D2 (scratch probe and scratch jest config with `rootDir` = the
     worktree's `frontend/`, nothing written into the worktree), base before any edit and head, outputs equal.
   - (e2) **Source parity.** Multiset of top-level declarations across `settingsSlice.ts` + siblings equals base apart
     from listed differences; the `createSlice` call text byte-identical.
   - (e3/e4) **DOM identity / StrictMode.** No component, hook or `.tsx` production file changes in this sub-wave
     (proven: `git diff --name-only 275e6a7b7..HEAD -- 'frontend/src/**/*.tsx' ':!**/*.test.tsx' ':!**/test/**'`
     empty). StrictMode exposure is therefore unchanged by construction: React render paths are byte-identical;
     `settingsSlice` is a non-React module whose runtime identity D6(e) proves. If the executor finds a component change
     is needed, it stops and the 3d D2 K1-K3 rules, D6(e3)/(e4) DOM/StrictMode probes (registered before any
     `@testing-library/react` import, non-empty captures asserted) and a committed StrictMode guard test become
     required for it.
   - (f) **CSS identity** per D3 (concatenation, parser parity, built CSS + asset list, `evidence/css-build-compare.txt`;
     build at base before any edit and at head, hash-stripped). Any difference stops the work. Plus R2 walk-output
     identity and the R1/R2/path-keyed red proofs.
   - (g) **Visual spot-check, both themes, against the RUNNING app** (lane DB `helio_hel1969`, `start-servers.sh` with
     `DATABASE_URL` exported in the same command, ports 7401/10308), by a scratch Playwright script (not the shared MCP
     browser), desktop and 390x844: landing page (`/`), home (`/home`), settings, ask panel, assistant conversation,
     command palette, onboarding checklist, patch-set review. Base captured by checking out 275e6a7b7's `frontend/src` in
     the lane worktree before any edit (then restored and proven equal to HEAD with `git status`/`git diff`); head
     captured against the same data; pixel-compared (differences explained or work stops). The evaluator repeats it.
   - (h) **e2e covering the touched code.** Selected by spec body AND `e2e/support/` helpers (transitively) referencing
     the home page / landing page / settings / ask / assistant / command palette / onboarding / patch-set review
     selectors, class names, test ids, aria labels, or a split stylesheet's path; derivation and list in
     `evidence/e2e-selection.txt`. Playwright 2 workers total, lane DB exported in the same command, backend restarted
     keyless first if insight/ask specs are selected; failures compared by title with C11. Any fixture server an e2e run
     leaves is stopped by exact PID.

7. **Name pins** (3d D5, restated). Before moving any file, grep its basename, stem and path (and identifiers a guard
   keys on, and template fragments) across `frontend/`, `scripts/`, `e2e/` (specs AND support), `.github/`,
   `package.json`, `.husky/`, `DESIGN.md`, `CONTRIBUTING.md`, `MISTAKES.md`, `docs/`; record each hit and its handling in
   `evidence/name-pins.txt`, including `jest.mock(` of each original path. Comments naming a file without a line number
   stay. Line-number citations INTO a split file that are live at base are updated to `<part>:<new line>` with evidence
   the cited text is byte-identical; citations already stale at base are listed "stale at base, left" (HEL-1980 holds
   seven; not this change's scope). Historical records (`openspec/changes/archive/**`, `docs/superpowers/**`) untouched.

8. **Close-out check for HEL-1947.** At head, list every tracked file under `frontend/` over 400 lines, excluding
   generated snapshots, JSON fixtures, lockfiles and binaries (`evidence/closeout.txt`, with the command). Known at base:
   `frontend/index.html` 422 — outside HEL-1947's stated scope (`frontend/src/`), the static landing entry point that
   Vite serves; splitting it would need a build change (not structure-only). Per the driver rule, a non-empty list means
   the PR says "Part of HEL-1947" and names each file and why; the orchestrator decides the final keyword at Delivery
   (escalating if the list holds only out-of-scope files). The executor does not write either keyword.

9. **Order of work.** Committed groups: (1) base evidence (incl. D5 red runs) and visual base; (2) PipelineDetailPage
   isolation (D5) with its green proof; (3) `settingsSlice.ts` (D2); (4) stylesheets + every R1 repoint (D3); (5) test
   files in batches (D4); (6) final evidence + close-out. `evidence/line-counts-before.txt` / `-after.txt` and the PR
   before/after table. Pre-commit hook on every commit (never `-n`). `files-modified.md` is a plain full-path list.

## Risks / Trade-offs

- [A describe fixed in D5 still passes for the wrong reason] -> run-alone red at base, green after, mutation removing
  the added setup goes red; parity shows only listed additions.
- [D5 setup copying changes a test's observed mock call counts] -> idempotence check; titles and statuses equal.
- [Moving thunks changes action types or the store shape] -> type prefixes verbatim, D6(c)/(e) runtime + type identity.
- [A stylesheet reader silently reads an import-only entry and passes on empty text] -> R1 repoints with red proofs.
- [CSS cascade or guard coverage changes] -> D3 cut rule, guard partition, re-pins with red proofs, D6(f).
- [A split test part loses a mock or hook and passes for the wrong reason] -> D4/D4a, D6(b), mock-delegation red arms.
- [Hidden cross-describe dependence in the 9 files] -> D4 leakage rule (kept together, triaged).
- [HEL-1947 closed while a frontend file remains over 400] -> D8 explicit list; orchestrator decides the keyword.
