## Evaluation Report — Cycle 4 (evaluation-4.md)

Reviewed HEAD `7683b91bc96f7898ae358926c9189af0d4e04864`. The base, resolved live, is `b6cbf00bdaf5256a1fa9d919a26450d201fec7ef`
(origin/main, HEL-2181). This is one extra round that the driver approved, for test and declaration changes only. New
since cycle 3:
- e1997570c: `/dashboards` and `/dashboards/:id` now live in `frontend/src/app/dashboardViewRoutes.tsx`. `AppRoutes` and
  `test/dashboardRouteHarness.tsx` both mount that module. `routePatterns.test.ts` and the hel1585 guard-preconditions
  spec now also read the new module. design.md and tasks.md 3.5 are updated, and red and green evidence is committed.
- 7683b91bc: a clean merge of origin/main. The PR's two-dot diff against b6cbf00bd lists only this PR's 45 files, so
  the merge changed none of them.

### Phase 1: Spec Review — PASS
- AC1-AC5 and the picker enumeration are unchanged since cycle 3, and they still hold. All 17 hel2185 e2e tests pass
  in my run below.
- CON-161 constraints C1, C2 and C3 are unchanged in code. C3 is still documented in design.md Risks.
- design.md Risks (the grid-remount bullet) now says why the first e2e witness was dropped: it counted
  loading-placeholder cards. This was the second half of CR1. tasks.md 3.5 matches the commit.
- Scope: e1997570c changes only the route declaration's location, two tests that scan for path literals, the harness
  and artifacts. There is no scope creep.

Issues: none.

### Phase 2: Code Review — PASS

**CR1 from evaluation-3 is resolved.** I reran the mutation myself, in a scratch worktree created with
`git worktree add --detach` at 7683b91bc under `.concertino/scratch/HEL-2185/`. I removed it afterwards, and
`git worktree list` shows no `eval4` entry. I applied the mutations with `git apply`:
- **Baseline:** `DashboardRoute.bare.mount.test.tsx` passes (1/1).
- **M1:** in `dashboardViewRoutes.tsx`, I wrapped the bare route's element as
  `<div style={{display:"contents"}}><DashboardRoute/></div>`. That is the same mutation as cycle 3, applied where the
  production table now declares it.
  - Result: RED, with `{mounts: 2, unmounts: 1}` against an expected `{mounts: 1, unmounts: 0}`. This matches the
    executor's committed `red-route-table-mutation-jest-output.txt`.
  - Evidence: `/home/matt/Development/helio/.concertino/runs/HEL-2185/evidence/.concertino/scratch/HEL-2185/eval4-m1.patch`
    and `.../eval4-m1-jest.txt`.
- **M2:** `AppRoutes.tsx` stops using the module and declares its own wrapped `/dashboards` route plus `/dashboards/:id`.
  - Result: green. The app, dashboards, shared/chrome and hosting suites pass 186/186 suites and 1735/1735 tests.
  - Evidence: `.../eval4-m2.patch` and `.../eval4-m2-jest.txt`, same directory.
  - This is the option-(a) design that CR1 itself proposed. The guard now covers the declaration the app mounts. A
    regression would therefore have to stop using `{dashboardViewRoutes}` in `AppRoutes.tsx`, a visible structural edit.
    That is not a one-line revert of the element. This does not block; see the suggestions below.

**No product behaviour change in e1997570c.**
- `AppRoutes.tsx:131` replaces the two `<Route>` elements with `{dashboardViewRoutes}`. That is a fragment holding the
  same two elements with the same paths. react-router's `createRoutesFromChildren` flattens fragments.
- Only the route ids change, from the tree path. No frontend code reads route ids: `git grep` for
  `useMatches|useRouteLoaderData|useRouteError|createBrowserRouter` under `frontend/src` finds nothing.
- Both URLs render and redirect in the e2e run below.
- The harness change, the two scanner tests and the artifacts are test or docs only.

**The CSP route list and the hel1585 guard still cover both routes.**
- `routePatterns.test.ts` compares the router paths with `shared-test-fixtures/csp-reports/route-patterns.json` by exact
  set equality. That fixture lists `/dashboards` (line 18) and `/dashboards/:id` (line 19). If the module were not read,
  both paths would be missing and the test would go red. It passes in the full jest run.
- The hel1585 guard-preconditions spec reads the module, and `e2e/support/hel1585-document-never-scrolls.ts:30-32`
  covers both patterns. Both of its tests pass in my e2e run.

**Gates, all run fresh in WORKTREE_PATH after `cd frontend && nice -n 19 npm ci`:**
- `npm run lint`: exit 1. Every error is in the gitignored `scripts/concertino/**` (9 files: `scripts/concertino` and
  `scripts/concertino/lib`). This is the known CON-313 failure, and it is not in the diff.
- eslint with `--max-warnings 0` on every changed `.ts`/`.tsx` file (excluding deleted ones): exit 0.
- `npm run format:check`: pass. `npm run typecheck`: pass.
- `npm test`: 135/135 suites and 1384/1384 tests, then 1340/1340 suites and 13434/13434 tests, all passing.
- `npm --prefix frontend run build`: pass.
- There are no `backend/**` changes, so `sbt testFull` does not apply.

**File sizes:** the three touched source files are 186, 125 and 21 lines, all under the ~400-line limit.

**Skipped hooks (CON-185):** e1997570c was committed with `--no-verify`. Its message says so and gives the reason
(CON-313), and my own gate run above covers the content.

Issues: none.

### Phase 3: UI Review — PASS
- I started the servers with `start-servers.sh` on ports 7617 and 10524, with `DATABASE_URL` set to lane DB
  `helio_hel2185` and `DB_USER` exported in the same command. `assert-phase.sh servers` passed.
- e2e, 2 workers, `nice -n 19`, same DB variables exported: 35/35 passing, 0 flaky, 0 skipped.
  - The four chart specs that failed in CI, 4 variants each: hel1305-chart-time-axis-dashboard:46,
    hel1306-chart-reference-lines-render:45, hel1508:119 and hel1517:112.
  - hel2185 picks (5), lifecycle (6) and fast-back (6).
  - hel1585-document-never-scrolls-guard-preconditions (2).
  - Raw JSON: `/home/matt/Development/helio/.concertino/runs/HEL-2185/evidence/.concertino/scratch/HEL-2185/eval4-e2e.json`.
- Teardown deleted all 34 throwaway users. A count afterwards finds 0 `@example.test` or `hel2185%` users in
  `helio_hel2185`. The anchored seeding guard in `e2e/support/db.cjs` passed, which confirms the helpers used the
  backend's own DB.
- I stopped the servers with `stop-servers.sh`, and both ports are free. I left no watchers running.
- **PR #1532 CI on 7683b91bc was still running when I finished.** 14 checks pass, 16 are pending (14 e2e legs,
  backend (3), frontend) and 1 is skipping. The CI runs for e1997570c and f86c3a4f6 were cancelled by later pushes, so
  no finished CI run covers the grid-remount fix yet. CI is the real measurement of the timing defect, and it is NOT
  part of this verdict. The orchestrator must read `gh pr checks 1532` on the final head before any merge.

Issues: none.

### Overall: PASS

### Non-blocking Suggestions
- Pin AppRoutes to the shared module. M2 above shows that `AppRoutes.tsx` could stop mounting `dashboardViewRoutes`
  and still pass every test. A one-line source assertion would close that gap: `AppRoutes.tsx` contains
  `{dashboardViewRoutes}` and declares no `path="/dashboards` of its own. It could go in `routePatterns.test.ts`, which
  already reads both files.
- The hel1585 preconditions spec appends the module text whether or not `{dashboardViewRoutes}` sits inside the
  ProtectedRoute slice. If the dashboard routes ever moved outside sign-in, the spec would still count them as
  protected. Checking that the slice contains `{dashboardViewRoutes}` would make the scan exact.
- These suggestions from earlier cycles still apply: use `encodeURIComponent` in `resourceNavigation.ts`, and add a
  comment on the first-run e2e's history-state assertion. The PR body should also list every `-n` commit and its
  reason, state C3, name the `app/AppRoutes.tsx` / `dashboardViewRoutes.tsx` change for the HEL-2186 lane, and
  describe the CI-found grid remount and its fix.
