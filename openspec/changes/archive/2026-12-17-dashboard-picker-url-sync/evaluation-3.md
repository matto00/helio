## Evaluation Report — Cycle 3 (evaluation-3.md)

Reviewed HEAD `f86c3a4f6689938bf53876f4a57742e283d1e983` against base `cad3fc26e91f2ab10de97668e14259095c016872`
(resolved live). New since cycle 2:
- the squash (ee3a61ec2);
- the archive (84a3c30d1);
- 491f8b93e, the red commit for the grid remount;
- f86c3a4f6, the fix: `/dashboards` renders `DashboardRoute`, the redirect moves to `useBareRouteRedirect`, and
  `DashboardsIndexRoute` is deleted.

### Phase 1: Spec Review — PASS
- AC1-AC5, the enumeration and C1-C3 still hold. Every hel2185 e2e passes: 17/17 inside my 47/47 run below.
- Design.md Risks and tasks.md 3.4 describe the CI finding and the fix accurately. My measurement below confirms the
  mechanism.
- The CON-161 constraints are honoured:
  - C1: `useRouteFollowsSelection` now also mounts on bare `/dashboards`. There the committed id is null, so the hook
    returns, and so does its popstate listener.
  - C2: unchanged.
  - C3: still documented.

Issues: none.

### Phase 2: Code Review — FAIL

Gates, all run fresh in WORKTREE_PATH:
- `npm run lint` exits 1 with 24 errors. All of them are in the gitignored `scripts/concertino/**/*.cjs` (CON-313); 0
  are in tracked files.
- eslint on the changed files (excluding deleted ones): exit 0.
- Every other `.husky/pre-commit` step I ran exits 0: repo-integrity, typecheck, e2e-types, helio-mcp-types,
  format:check, schemas, spec-structure, openspec (and its selftest), ci-complete-needs, dependabot, cloud-run-cpu,
  scala-quality, temp-dir-hygiene, e2e-evidence-paths, e2e-user-cleanup, e2e-guard-boot-wait, no-credential-leak,
  eslint-ts-rules, api-url-guard, tokens and e2e-shard selftest.
- `npm test`: 134 suites / 1382 tests and 1336 suites / 13420 tests, all passing.
- `npm --prefix frontend run build`: pass.
- Skipped hooks (CON-185): 491f8b93e (red; the Jest step cannot pass on a red run) and f86c3a4f6 (CON-313) both say
  so in their messages.

Is the remount really the CI cause? Yes, and the fix holds for real panel cards. I measured this in the running app
on port 7617 with the lane DB, from a scratch `git worktree add --detach` at HEAD. The probe logs every
`.panel-grid-card` add and remove against URL changes, and tags each card as skeleton (inside
`aria-label="Loading panels"`) or real. Three rounds per path:
- **Bare `/dashboards`:** 3 skeleton cards render. When the URL becomes `/dashboards/<id>`, the skeleton is re-keyed
  (+1 skeleton, -3). Then exactly one REAL card appears and is never detached.
- **Direct `/dashboards/<id>`:** one skeleton card, one REAL card, then the skeleton fades out.
- At HEAD, the redirect never detaches a real card.

The skeleton churn also explains why the restored e2e witness `hel2185-picker-url-grid-mounted` still fails at HEAD
(expected 1, received 5): it counts skeleton placeholders, so it never measured what it claimed. Pre-fix it was 7; the
2 extra were the real-card remount. Probe source and output:
`/home/matt/Development/helio/.concertino/runs/HEL-2185/evidence/.concertino/scratch/HEL-2185/eval3-card-timeline.spec.ts.txt`
and `.../eval3-timeline3.txt`, `.../eval3-churn.txt`.

The CI timing failures could not be reproduced locally, by me or by the executor. The 4 CI-failed chart specs pass
locally: 16/16 inside my 47/47 run.

Does the shared element hold under react-router 7? Yes, in the harness. `/dashboards` and `/dashboards/:id` are
siblings under the same `AppShell` layout route. The outlet renders a `RenderedRoute` with no per-route key, so the
same `DashboardRoute` type keeps the same instance. The jest mount guard shows 1 mount and 0 unmounts.

The no-id branch:
- The `bare` flag only skips the loading / failed / not-found branches and the refine bar. On bare `/dashboards` that
  is exactly what `DashboardsIndexRoute` and main rendered: `PanelList` owns the loading, empty, drop-zone and
  first-run states there.
- The route's own select effect is a no-op for `id === ""`, because no item has that id.
- The first-run state is still forwarded by the redirect.
- These pass: the bare first-run drop zone (lifecycle spec), hel1782 build-your-own drop zone, hel1578 step-by-step,
  hel1577 session failure on bare, and hel1624 direct-load selection.

Do the earlier guards still hold? Yes. All hook, fast-Back, bare-route and resourceNavigation jest suites pass in the
full run. The cycle-1 mutation-checked guards are unchanged in code.

Issues:
- **The remount regression guard does not cover the production route table.** `DashboardRoute.bare.mount.test.tsx`
  mounts `frontend/src/test/dashboardRouteHarness.tsx`, which declares its own `<Routes>` (lines 64-66). The fix lives
  in `frontend/src/app/AppRoutes.tsx:132`. I checked this by mutation in a scratch worktree, running the dashboards,
  app and shared/chrome jest (1681 tests):
  - Wrapping the bare route's element in `AppRoutes.tsx` (`<div style={{display:"contents"}}><DashboardRoute/></div>`,
    a different element type, so the grid remounts again) leaves every test passing (1681/1681).
  - The same mutation in the harness turns the mount test red.

  So the guard proves the idea in a copy, not the shipped route table. A revert of line 132 would only surface as the
  timing-dependent CI flake this cycle exists to fix. The e2e witness that could have caught it was deleted in
  f86c3a4f6 (together with its red output, `red-grid-mounted-e2e-output.json`), and neither the commit message nor
  design.md says why. See CR1.

### Phase 3: UI Review — PASS
- e2e, mine, 2 workers, lane DB `helio_hel2185`, 47/47 passing, 0 flaky:
  - the hel2185 picks / lifecycle / fast-back specs (17);
  - the four CI-failed chart specs: hel1305:46, hel1508:119, hel1517:112 and hel1306:45, all 4 variants each (16);
  - hel1577-session-check-failure, hel1578-home-page, hel1782-viewer-shell and hel1624-direct-load-selection.

  Raw output:
  `/home/matt/Development/helio/.concertino/runs/HEL-2185/evidence/.concertino/scratch/HEL-2185/eval3-e2e.json`.
- Every e2e user was deleted by the teardown, and 0 `hel2185%` users remain. I created no manual user.
- I stopped the servers with stop-servers.sh and removed the scratch worktree.
- PR #1532 CI on f86c3a4f6 was not finished when I finished: 5 pass, 25 pending (e2e legs, backend, frontend,
  frontend-jest), 1 skipping. It is the real measurement for the timing defect, and it is NOT part of this verdict.
  The orchestrator must read `gh pr checks 1532` before any merge.

### Overall: FAIL

### Change Requests
1. Make the remount guard fail when the production route table regresses. Pick one:
   - (a) Have the bare-redirect mount test render the app's real dashboard routes. For example, export the two
     dashboard `<Route>` definitions, or a small `dashboardRoutes()` fragment, from `app/AppRoutes.tsx`, and use it
     in both `AppRoutes` and `dashboardRouteHarness.tsx`, so the harness cannot drift from production.
   - (b) Restore `e2e/hel2185-picker-url-grid-mounted.spec.ts`, but count only REAL cards, i.e. those not inside
     `[aria-label="Loading panels"]`, and expect exactly 1.

   Either way, show it red against a mutation of `AppRoutes.tsx:132` (the wrapped-element mutation above). Then add
   one sentence to design.md (Risks, the grid-remount bullet) saying why the first e2e witness was dropped: it counted
   skeleton placeholders.

### Non-blocking Suggestions
- These cycle 1 suggestions still apply:
  - Use `encodeURIComponent` in `resourceNavigation.ts` for consistency.
  - Add a comment explaining why the first-run e2e asserts history state rather than refine-bar visibility.
- PR body: list every `-n` commit and its reason. Also state C3, the `app/AppRoutes.tsx` change (for the HEL-2186
  lane), and the CI-found grid remount and its fix.

### Critical Path (final cycle: CYCLE 3 = EXECUTION_CYCLES 3)
- The product change is correct. URLs follow every picker; Back, reload and fast Back agree. The redirect no longer
  detaches real panel cards; I measured that directly. All local gates and the e2e runs are green.
- The only blocker is CR1: the regression guard for the CI fix tests a copy of the route table, so a one-line revert
  of `AppRoutes.tsx:132` would pass every local test. This is narrow and changes no behaviour. It is test-only (option
  a or b) plus one design.md sentence, and it fits the owner's "small extra round" rule.
- Recommendation for the human: approve one narrow extra round for CR1. Separately, wait for PR #1532 CI on the final
  head before merge; the chart-spec legs are the real measurement of the timing defect.
