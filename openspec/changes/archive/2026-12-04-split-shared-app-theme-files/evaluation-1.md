## Evaluation Report — Cycle 1 (evaluation-1.md)

Reviewed HEAD `7c37a7c3b9f509d7dbb9947a12b7750a6533215a`. The review base was resolved live with
`resolve-review-base.sh` and gave `8774fe15e6ee7a8db06ec5dc82d0b065618d437e`, which is also the merge-base with
origin/main (HEL-1974 is backend-only and does not touch this diff). I ran every gate myself. Scratch output is in
`/home/matt/Development/helio/.concertino/scratch/HEL-1968/eval1/`. I compared against base using
`git worktree add --detach` checkouts under that scratch folder, and removed both afterwards. I made no source edits
in the delivery worktree.

### Phase 1: Spec Review — PASS
- All 20 in-scope files now have 400 lines or fewer, and so does every new file. Checked with `wc -l` over
  `git ls-files` of shared/, app/ and theme/, and over every changed file under frontend/ and e2e/. No file in the
  scope or the diff is over 400.
- Export surface: every original path is a facade that re-exports what moved. No new sibling imports its own facade:
  only tests import `./appearance`, and nothing imports `./DataGrid`, `./MobileNavSheet`, `./SidebarItemList` or
  `./App` from a new sibling. No production importer changed.
- HEL-787 (MobileNavSheet) is folded in. There are K1 moves (types, constants, icon helper) and one contiguous K2
  hook, `useMobileNavSheetCreateSession` (the attemptFired state and its two effects, verbatim, including the
  existing `exhaustive-deps` disable). The diff adds 4 eslint-disable lines and removes 4: all moved, none new.
- Citations. I checked each new target line by reading it:
  - `DashboardListSections.tsx:45` is the `aria-label ... "Add dashboard"` IconButton.
  - `DashboardList.tsx:266` is the "No dashboards yet" EmptyState CTA label.
  - `DashboardList.controls.css:278` is `.dashboard-list__item-row:focus-within .popover.actions-menu`.
  - `DashboardList.rows.css:89` is `background: var(--app-error-surface)`. It is paired with `color: var(--app-error)`
    in the base rule and is the file's only `--app-*-surface` background.
  - The extra fifth repoint (`useResourceIndexing.ts` -> `useAppShellLifecycle.ts:112`, the `fetchDashboards()`
    dispatch) points at the right code. That code left the cited file in this PR.
- Constraints C1-C8 are honoured:
  - The parent epic id does not appear in the diff or in any commit message. No session links.
  - Structure only.
  - The R1 repoints are counted in `r1-substitutions.txt`.
  - The `elevationTokenGuard` and `focusRingTokenGuard` exception pins follow their rules to the parts, as D3's
    "Allowlist / exception pins" clause requires. That is why `elevationTokenGuard` uses the stylesheet commit
    `9c5736bc0` as its D6(b) parity base, in addition to C8's three files. This is the correct base: a parity run
    against 8774fe15e would show those three design-mandated pin edits.
- tasks.md is fully ticked and matches the diff.

Issues: none blocking.

### Phase 2: Code Review — PASS
Gates, all fresh runs by me at HEAD in WORKTREE_PATH:

| Gate | Result |
|---|---|
| `npm run typecheck` | exit 0 |
| `npm run lint` (`--max-warnings=0`) | exit 0 |
| `npm run format:check` | exit 0 |
| Full frontend jest (`--ci --maxWorkers=3`, nice 19) | 1084 suites / 11350 tests, all passed |
| `npm --prefix frontend run build` | exit 0 |

- **Jest titles.** I ran the full jest suite at base in a detached checkout: 1062 suites / 11345 tests, all passed.
  The multiset diff of titles and statuses is exactly the declared set (owner item 4):
  - +4 `MobileNavSheet under StrictMode (HEL-787 interlock)` titles
  - −1 `reduced-motion scope guard … theme/theme.css …`
  - +1 each for `theme/theme.appearance.css` and `theme/theme.base.css`
  - Nothing else.
- **Built CSS identity.** I built at base and at head. All 12 emitted CSS assets are byte-identical after stripping
  hashes (same size and sha256), and the asset name lists are identical.
- **CSS concatenation.** Concatenating each entry's parts in `@import` order gives the base file, with two kinds of
  difference:
  - One blank line is dropped at each cut point (whitespace between top-level rules).
  - Owner item 2: the whitespace-only line inside a comment at App.css base line 573 is now empty. It is disclosed in
    `css-split-proof.txt`, it is not observable (comments are stripped from the built CSS, which is identical), and it
    is acceptable.
- **Owner item 1, `useDataGridLayout.ts`.** I diffed the hook body (lines 51-191) against base `DataGrid.tsx` from line
  670. It is a contiguous verbatim range with exactly two differences: the two resize-callback dependency arrays went
  from `[]` to `[dragStateRef, onColumnResizeRef, setLiveWidths]` and to `[onColumnResizeRef, setLiveWidths]`.
  - At base these are a `useState` setter (:619) and two `useRef` objects (:620-621), so D2 K2 permits the change,
    and it is listed in `allowed-diffs.txt`.
  - `useDataGridFiltering.ts` is verbatim for base 443-669, contiguous with the layout range. There is no trace of the
    earlier python edit.
- **Owner item 3, K3 `DataGridBody` render-time calls.** My independent judgement is that this is not a D2 violation:
  - The JSX of `DataGridBody` and `DataGridHead` is verbatim apart from whitespace, compared against base.
  - `DataGridBody` calls no hooks, writes no ref, has no counter, and is not memo-wrapped. It therefore renders exactly
    when `DataGrid` renders, and its calls to `rowClassName`, `col.render` and `col.cellClassName` happen the same
    number of times and in the same row/column order as at base. Under StrictMode the double invocation moves with
    them: the parent renders twice, then the child renders twice.
  - I audited every in-repo implementation myself. None calls a hook, and none mutates during render: the ref writes
    in `useDatasetRowGridEditing` happen only inside event handlers. The implementations I read:
    - `tableConditionalFormats` (withCellRules, withRowRules)
    - `useTableRows` (formatters)
    - `HistoryRows`
    - `StepPreviewTable` (cellClassName)
    - `useDatasetRowGridEditing`
    - `SqlTab`
  - This differs from 3c's `rowIndex++`, where the child mutated parent closure state.
- **My own StrictMode check.** I ran every test `--findRelatedTests` lists for the 4 split components (429 files at
  base, 442 at head) with RTL `configure({ reactStrictMode: true })`, at base and at head.
  - Both runs have 113 failing tests (pre-existing render-count assertions), with identical failing titles and
    identical per-file counts. The one App.test.tsx failure maps to the App.shellCreate.test.tsx part.
  - The only difference is the +4 new StrictMode guard titles, all passing.
  - Every DataGrid, MobileNavSheet and SidebarItemList test passes under StrictMode in both trees.
- **Red-arm spot checks.** I mutated a scratch detached copy of HEAD. Each mutation turned the expected tests red:
  - Removing the delegating `dashboardService` `jest.mock` from `App.navigation.test.tsx`: 11 of 11 red.
  - Reverting the `elevationTokenGuardCssFixtures` pin `DataGrid.frame.css` -> `DataGrid.css`: 2 guard tests red.
  - Renaming a class inside K3 `DataGridBody`: one DataGrid virtualization test red.

  Mock delegation, the pin repoint and K3 coverage are all load-bearing. The factory `requireActual` paths were
  correctly re-based (`../../features/...`).
- **Standards checks.** No new lint-disables, no `any`/`@ts-` escape hatches, and no import cycles through the facades.
  The `sessionModuleStateAllowlist` facade keeps the original type annotation and spreads its two parts in order.

Issues: none blocking.

### Phase 3: UI Review — PASS
- Servers were started with `start-servers.sh` with `DATABASE_URL=…/helio_hel1968` and `DB_USER` exported in the same
  command. `assert-phase servers` returned PASS. Afterwards I stopped them with `stop-servers.sh` (STOPPED
  7400,10307).
- **Visual check.** I used a copy of the executor's scratch Playwright script, plus console and pageerror capture,
  not the MCP browser. Fresh users, light and dark, 1280x800 and 390x844, 60 shots: home, dashboard, sidebar, phone
  nav sheet (open, drag partway, create action), DataGrid (sort asc and desc, pin, resize hover and resized, filter,
  fullscreen) and settings density/type style.
  - Against base `gb-b`: 29 identical, 31 differ, all tiny.
    - The two `01-home` shots are the chart/timeline region, about 0.19%.
    - The other desktop shots differ by 8-58 px each (≤23 for every shot except light `13-settings-density-compact`
      at 58 px, max channel delta 1), in the command-palette search box and anti-aliased edges.
    - The phone sheet shots differ by 17-18 px on the logo ring's anti-aliasing at x12-25 y24-27. The same region
      also differs between the executor's two head passes.
    - The phone dashboard differs by 37-41 px, faint at max delta ≤11, on the dotted background row y139-140.
  - Against the executor's head pass: 43 identical. The differing regions match the head-vs-head noise regions.
  - I inspected magnified crops of the phone regions: anti-aliasing only, with no layout or colour shift.
  - The set of skipped interactions is identical to base.
- No console errors and no page errors in any flow, either theme.
- **Mobile nav e2e (HEL-787 interlock).** I ran `hel1668-phone-sheet`, `hel773-…-anchor-and-tap-targets` and
  `hel773-…-scrim-motion-and-reopen` with Playwright on 2 workers against the lane DB: 26 of 26 passed, and the
  throwaway users were cleaned up.
- I did not repeat the full selected e2e batch; I am relying on the executor's record for the rest.

Issues: none.

### Overall: PASS

### Change Requests
None.

### Non-blocking Suggestions
- `evidence/r1-substitutions.txt` says "No other body change in these three files" a few lines after it lists the
  focusRingTokenGuard `OUTLINE_EXCEPTIONS` pin repoint. Rewording it to "no other change except the listed pin
  repoint" would remove the contradiction.
- The base screenshots came from `git checkout 8774fe15e -- frontend/src` inside the lane worktree after the split,
  not from captures taken before any edit (task 1.6 order).
  - That is content-equivalent for the running app, because head-only files stay unimported and git status was clean
    afterwards.
  - It is still a process deviation worth noting in the PR.
  - My own comparison is anchored on the same `gb-b` set, plus head-vs-head noise.
- The App.css line-573 comment whitespace could be restored by a non-Write tool if exact byte fidelity of comments is
  wanted. It is not observable in the built CSS.
