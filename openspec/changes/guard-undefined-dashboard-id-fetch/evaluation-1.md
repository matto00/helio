## Evaluation Report — Cycle 1 (evaluation-1.md)

Reviewed at HEAD 19d9884e9fbea8d84c8fd150671a7b726a9ac351, diff base a894a79a178eb8407c91b28dc2d2ff9faaebc720 (resolved
live; origin/main has no newer commits). AC1 and AC3 are waived by the owner and were not judged.

### Phase 1: Spec Review — FAIL
Issues:
- Spec scenario "A response without a dashboard id" does not hold in the running app. A create or duplicate response with
  no id unmounts the whole app: `#root` is empty and the page is blank (details in Change Request 1). This also misses the
  owner's condition that a refused id ends in a visible development error or a handled state. It is not a regression:
  with the normaliser turned into an identity (the old slice behaviour) the app blanks in the same way.

What holds:
- AC2 at the guarded call sites. All 23 service functions refuse the five missing forms and no raw
  `/api/dashboards/${...}` template remains outside the builder. No app flow I drove sent a request with an
  `undefined` or `null` dashboard id.
- No wording claims the original bug was found or fixed (artifacts, comments, commit messages).
- CONSTRAINTS C1 is honored. C2 is about the PR body, which does not exist yet.

### Phase 2: Code Review — PASS
Gates, run by me: lint, typecheck, format:check, frontend build, `npm test` (134 suites / 1377 tests and 1238 suites / 12659
tests), both guard scripts, `openspec validate --strict`, check:openspec. All exit 0. No backend file changed.

Red run: 7c6a68aa2 (red output, no implementation) precedes 6a3d64d19. The saved jest JSON has 131 failures: 115 service
"resolved instead of rejected", 5 thunk "was called", 9 slice `toBeNull`, 2 PanelList TypeErrors, plus the builder suite
failing on the missing module. All are the intended reasons.

Mutations, each reverted (`git status` clean afterwards):

| Mutation | Result |
| --- | --- |
| Builder no longer throws | 120 tests fail |
| Builder accepts "undefined" / "null" | 55 fail |
| `fetchPanels` condition off | 5 fail |
| `fetchPanels` console.error removed | 5 fail |
| Normaliser made an identity | 12 fail |
| Single slice writes: set / loadTarget / create / duplicate / import / proposal | 4 / 1 / 3 / 1 / 1 / 1 fail |
| `getMostRecentDashboardId` back to `?.id ?? null` | 0 fail (non-blocking 3) |
| Lint selector no longer matches | guard check and selftest both exit 1 |
| Raw template put back in panelStatusService.ts | eslint exits 1 with the new message |

Issues: none beyond Change Request 1.

### Phase 3: UI Review — FAIL
- Change Request 1.
- OK, with no console errors: dashboard load, switching, create, duplicate, share viewer, `/dashboards/undefined`
  ("Dashboard not found"), the share viewer with id `undefined` ("This link isn't available"), and widths 1440, 1100, 768
  and 390 with no horizontal overflow. A bad share token shows the same message (its 404s are expected).
- I used a private Chromium on port 7567, not the shared MCP browser.
- **Ask spec settled.** Against a keyless backend, `hel1746-ask-ui-dashboard-drawer` passes in all 4 cases. Together with the
  other two hel1746 specs, hel1861 share-token-header and hel1575 tabs: 23 of 23 passed. The executor's failures came from
  a backend that had a model key, not from this change.

### Overall: FAIL

### Change Requests
1. **An id-less response must not enter the dashboard list.**
   `frontend/src/features/dashboards/state/dashboardsSliceHelpers.ts`, `upsertDashboardById`.
   - Cause: the row is added with `id === undefined`. In `DashboardListRow.tsx:190`,
     `actionError?.dashboardId === dashboard.id` is then `undefined === undefined`, so line 191 reads `actionError.message`
     on null. The rail is outside any ErrorBoundary, so React unmounts everything.
   - Reproduced 4 of 4: create and duplicate, at 1440 and 390, by removing `id` from the response
     (`.concertino/runs/HEL-2135/evidence/eval-idless-crash.cjs.txt`, `eval-idless-create-blank-1440.png`).
   - Change: return early from `upsertDashboardById` when `!isRealDashboardId(dashboard.id)`. I tried exactly that line and
     reverted it: all 4 cases then show "No dashboard open".
   - Test, red first: dispatch id-less create and duplicate responses with `DashboardList` mounted, and assert that the rail
     still renders and `items` gains no row. `PanelList.missingDashboardId.test.tsx` misses the crash because it mounts
     `PanelList` alone.
   - design.md D3: remove "An id-less response still adds an unusable row to the dashboard list; that is accepted". The row
     is not merely unusable, it takes the app down.

### Non-blocking Suggestions
1. design.md D3 is wrong about the main case of an undefined selection. `usePanelListZoom` throws a TypeError on desktop when
   the user has not changed the zoom since mount; the red run and my identity mutation both show it. From reading the
   code, the skeleton or blank area D3 describes applies on a phone, or after a local zoom change, where that branch is
   not reached. The comment in dashboardsSliceHelpers.ts ("would throw on render or load forever") is correct.
2. With Change Request 1 applied, the app still shows a `Dashboard "..." created.` toast and logs nothing for the id-less
   response. A `console.error` there, as in `fetchPanels`, would make it a visible development error.
3. The normaliser inside `getMostRecentDashboardId` has no test that fails without it. Add a case with an item whose id is
   the text "undefined".
4. design.md D4 matches the code for the callers it lists, but omits two direct callers of the `fetchPanels` service:
   `useShelfContent.ts:91` (shows its "failed" state) and the DEV-only demo in `PatchSetReviewPage.tsx:287`.
