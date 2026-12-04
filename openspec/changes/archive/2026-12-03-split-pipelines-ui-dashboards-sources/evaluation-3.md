## Evaluation Report — Cycle 3 (evaluation-3.md)

Reviewed HEAD `00c7864eb9053a6c65adc4dbcb79a35c36800659`. Commits on the branch since cycle 2:
- `708cbf33e`: the squash.
- `5306427cb`: the archive. This is the pre-fix head.
- `00c7864eb`: the StrictMode stagger fix.

Base is `0af9138a6`. All results below come from fresh evaluator runs. Scratch output is in
`/home/matt/Development/helio/.concertino/scratch/HEL-1967/eval3/`.

### 1. Root cause and fix

- **Root cause confirmed.**
  - At `5306427cb`, the K3 `DashboardListGroups` called `renderRow`, a closure over the list's `let rowIndex`, while
    the child component was rendering.
  - `renderRow` calls `stagger.itemProps(rowIndex++)`.
  - Under React.StrictMode each component function renders twice. The second child render therefore carried the counter
    past `initialCount`, and `useStaggeredEntrance` gives index 0 to anything at or past it.
  - At base, `renderRow` runs inside the list's own render, which resets `rowIndex` on every invocation.
  - `useStaggeredEntrance` itself is pure: `itemProps` only reads `initialCount`.
- **Fix restores base exactly.**
  - The `<div className="dashboard-list__groups">` block in `DashboardList.tsx` equals base `DashboardList.tsx`. It is 34
    lines on each side, with zero differences after stripping indentation.
  - `renderRow` and `rowIndex++` again run only in the list's own render. `DashboardListRow` receives `entrance` as a
    precomputed value.
  - `DashboardListSections.tsx` loses only `DashboardListGroups` and the imports it used.
  - `useStaggeredEntrance` is untouched.

### 2. StrictMode blind spot: independent audit

- **Static audit (AST, not grep).**
  - Every K3 subcomponent was checked for calls of its own props, classified as render-time or in a handler. Files:
    `DashboardListRow`, `DashboardListSections` (4 components), `DatasetRowGridSections` (3), `OutputSheetTopFields`.
  - The only render-time prop-function call is `folderOf(dashboard.id)` in `DashboardListRow`. `folderOf`
    (`useDashboardListView.ts:53`) is a pure lookup over `assignments`/`folderIds`.
  - All other render-time calls are `.map` over data or `string.trim()`.
  - No K3 component writes a ref, declares a `let`, increments anything or calls a hook. No render prop or closure is
    handed to a child any more.
- **K2 hooks are StrictMode-equivalent by construction.** They run inside the same component's render, in the same
  order, and their bodies are byte-identical to base (cycle-1 AST check). The ref writes they contain are all inside
  effects or callbacks: `useDashboardListState.ts:126/130`, `useDatasetRowGridDerived.ts:74-102`,
  `useDatasetRowGridEditing.tsx:216/220`.
- **No effects moved between components.** K3 subcomponents have no effects. PipelineScheduleDialog is K1-only. The
  OutputKindFields components were whole components at base too.
- **Dynamic proof: a StrictMode rendered-DOM probe** (the executor's capture setup plus RTL
  `configure({ reactStrictMode: true })`, over the fixed 130/136-file set):
  - Base, run twice: 43 tests fail under StrictMode (pre-existing render-count assertions). 23 captures vary between
    the two runs.
  - Pre-fix head `5306427cb`: 48 captures differ from base. They are the DashboardList tests, App, AppShell.rail and
    DashboardList.folders. There is one extra failure, the DashboardList motion test. So the probe catches the
    regression: this is its red arm.
  - HEAD `00c7864eb`: the set of failing titles is identical to base. Only 4 captures differ, all in unsplit
    files (PipelineDetailPage.insertAtPosition, PipelineDetailPage.scheduleBar, ConditionalFormatsField.seam). Over 5
    base and 4 head runs, 0 of those 19 keys have disjoint hash sets, so this is noise.
  - Without useId normalisation, the only extra differences are the tests that moved into new part files (expected,
    as in cycle 1).
- Verdict: no other StrictMode or render-order hazard exists in the six component modules.

### 3. The new test `DashboardList.strictMode.test.tsx`

- It is RED at the pre-fix head `5306427cb` (copied in: 1 failed) and GREEN at base and at HEAD.
- **Accepted** as the red-first guard for a regression this PR introduced. Fix-in-PR applies, and nothing else in jest
  renders under StrictMode, so the guard is not redundant.
- It changes the D6(a) claim. The title multiset is no longer identical: head has every base title plus exactly one
  added title, "DashboardList stagger under StrictMode (HEL-1573) > gives the rows 0..n-1 in order in the unfoldered
  list" (11344 -> 11345). The records must say so (CR1).
- Its inline `jest.mock` factories are acceptable: it is a new test, not a split part, and its folder mock resolves
  differently from `DashboardListMockFactories`.

### 4. e2e selection and keyless specs

- The executor's widened list (114 specs, scratch `e2e-wide.txt`) was checked against an independent derivation:
  - Tokens: 277 class and test-id tokens from the 4 split stylesheets' selectors and every `className`/`data-testid`
    in the changed production modules.
  - Spec hits: `e2e/**/*.ts` grepped for those tokens, then specs importing a matching support body, transitively.
  - Result: 124 specs. Every one of the executor's 114 is in it except 17 matched by their own wider criteria, and
    there are 27 extra.
  - Some extras are shared-class false positives (`sr-only`, `ui-modal-btn`, `ui-skeleton`). Others are genuinely
    relevant:
    - the hel1582 phone sweeps (via `hel1582Phone`)
    - the hel1774 modal-scroll dashboard and pipeline specs
    - hel813 touch floor (`actions-menu__trigger`)
    - hel908, hel968
    - hel1762
    - hel1684 draft-structural-desktop
    - state-surface-contrast-guard-routes-light
- All 27 extras were run against a keyless backend (C1 exception: `e2e-backend.sh lane-start` with an empty key,
  `start-servers.sh` reusing it, lane DB exported, Playwright 2 workers). Results:
  - Chunk A: 68 passed.
  - Chunk B: 122 passed.
  - hel1744 insight, hel1746-ask-ui-output-sheet-and-narrow, hel1746-ask-ui-dashboard-drawer and
    hel1573-motion-primitives-full-subtle together: 18 passed.
  - Failures: 0.
- Servers were stopped with `stop-servers.sh`. The base and pre-fix scratch worktrees were removed.

### 5. Gates at HEAD

- `npm run lint` 0, `format:check` 0, `typecheck` 0, `check:openspec` 0.
- Build 0. The hash-stripped built CSS is byte-identical to the evaluator's cycle-1 base build.
- Full frontend jest (3 workers, `--ci`): 1062 suites, 11345 passed, 0 failed. Title compare against the cycle-1 base
  run: all base titles present, plus 1 added title (the guard).
- eslint-disable count: 59 = 59.
- Line counts: `DashboardList.tsx` 328, `DashboardListSections.tsx` 188, new test 59.
- The epic id appears in no commit message and no added line. The only allowed exception is the PR body's single
  "Part of" line.

### Phase 1: Spec Review — FAIL
Issues: the planning artifacts and the PR do not reflect the final implemented behaviour (CR1). The archived evidence
still describes the pre-fix head:
- `evidence/allowed-diffs.txt:28` still lists "groups elements" under the K3 `DashboardListSections.tsx`.
- `evidence/pr-table.txt:6,8` and `evidence/line-counts-after.txt:156,159` say `DashboardList.tsx` 303 and
  `DashboardListSections.tsx` 246 (now 328 and 188).
- `evidence/jest-titles-compare.txt:16` says head tests=11344 with an equal multiset.
- `evidence/e2e-selection.txt` still holds the old 92-entry list. The 114-spec widened list exists only in scratch.
- PR #1358's body still claims "11,344 tests each. The multiset of test titles is identical overall", "all 91 selected
  specs", and a `DashboardList.tsx` row with 303. It says nothing about the CI-caught regression, its fix or the added
  guard test.

### Phase 2: Code Review — PASS
Issues: none. The fix is a verbatim move back into the component. The new guard test is meaningful: red at the pre-fix
head, green at base and head. No lint-disable was added.

### Phase 3: UI Review — PASS
Issues: none. 208 e2e tests passed across the keyless runs, including both hel1573 full-motion themes, which were the
CI failure. The StrictMode DOM probe matches base.

### Overall: FAIL

### Change Requests
1. Bring the records in line with HEAD `00c7864eb`. Records only, no code change:
   - (a) `evidence/allowed-diffs.txt:28`: drop "groups elements" from the `DashboardListSections.tsx` K3 list. Add a
     line saying the `dashboard-list__groups` element stays in `DashboardList.tsx` verbatim, because a child render
     would advance the render-time `rowIndex` under StrictMode (CI failure 1).
   - (b) `evidence/pr-table.txt` and `evidence/line-counts-after.txt`: regenerate for HEAD (`DashboardList.tsx` 328,
     `DashboardListSections.tsx` 188, plus `DashboardList.strictMode.test.tsx` 59).
   - (c) `evidence/jest-titles-compare.txt`: replace the head totals with 1062 suites / 11345 tests. Declare the one
     added title with its reason, and note that it fails at `5306427cb` and passes at base and at HEAD.
   - (d) `evidence/e2e-selection.txt`: replace it with the widened 114-spec list and the derivation used, or append it.
     Record in `e2e-results.txt` that the evaluator ran a further 27 specs (scratch `eval3/extra.txt`; 190 passed) plus
     hel1744 and both hel1746 ask specs keyless (18 passed).
   - (e) PR #1358 body. The orchestrator owns this one.
     - Jest line: 11,344 -> 11,345 tests, with all base titles kept plus one added StrictMode guard title.
     - e2e line: the widened selection and the keyless specs.
     - The `DashboardList.tsx` row: 328.
     - Add a short "Regression caught in CI and fixed" note: what broke (hel1573 stagger delays under StrictMode, from
       the K3 groups split), the fix (groups element back in `DashboardList.tsx`, verbatim) and the guard test.
     - Keep the single "Part of" line as the only mention of the parent.

### Critical Path
This is the final cycle (`EXECUTION_CYCLES` = 3), and the verdict is FAIL only because of stale records. The code at
`00c7864eb` is correct and fully verified:
- the fixed block matches base verbatim
- StrictMode and non-StrictMode DOM identity hold
- full jest and every gate are green
- 208 targeted e2e tests passed, plus the executor's 106

The only path to PASS is CR1 (a)-(e): text edits to five evidence files and the PR body. No code changes.

Recommendation for the human: allow CR1 to be applied as a records-only commit (and a PR body edit) without another full
execution cycle. A reviewer can confirm it by `git diff 00c7864eb..HEAD --stat` showing only files under
`openspec/changes/archive/2026-12-03-split-pipelines-ui-dashboards-sources/evidence/`, together with the updated PR
body. Do not merge on the current PR body: it asserts an identical title multiset and describes a file layout that no
longer exists.

### Non-blocking Suggestions
- `ci-failure-1-resolution.txt`'s audit section describes a grep. Citing this report's AST audit and StrictMode DOM
  probe (pre-fix red, HEAD equal to base) would make the "no other hazard" claim self-authenticating.
