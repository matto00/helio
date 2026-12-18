## Evaluation Report — Cycle 5 (evaluation-5.md)

Reviewed HEAD `4a0e85ea0f57249b5f00f2582efc7cbe1c2ccc12`. The base was resolved live with `resolve-review-base.sh` as
`1a3b2c4459c97b7194f62723ac355a70f4694ac4` (origin/main, HEL-492). I am a fresh evaluator, so I judged the whole PR
against ticket.md and the spec delta, not just this round.

### Phase 1: Spec Review — PASS

**This round's scope, checked as claims:**
- **The merge `234066dea` changes no file from this branch.**
  - Its parents are `612bc4fd2` (branch) and `1a3b2c445` (main).
  - `git show --remerge-diff` is empty, so there were no conflict resolutions.
  - The 18 product and e2e files this branch changes are byte-identical between `612bc4fd2` and `234066dea`.
  - The main commits it brought in (HEL-1717, HEL-492) touch no file under `frontend/src/app`,
    `features/dashboards`, `features/panels` or `shared/chrome`. Under `e2e` they only add `hel1717-connector-custom-headers.spec.ts`.
- **`5e60fceda` and `4a0e85ea0` change no product code.** Between `234066dea` and HEAD the only non-archive file that
  changes is `e2e/hel2043-open-page.spec.ts`. The change is +3/-1: line 159 `clientNavigate(page, "/dashboards")`
  becomes `"/home"`, with a two-line comment. The other changes are design.md, tasks.md 3.6 and evidence files.
  The branch's product code is identical to the `7683b91bc` that evaluation-4 reviewed.
- **The hel2043 test still asserts the same things.** The title is staged, it is still shown after the assistant's
  apply and refetch, the assistant's title is absent, and the server's panel titles end up containing
  "Staged by the reader". The test title is unchanged. `/home` renders `HomePage` (`AppRoutes.tsx:129`), outside
  `dashboardViewRoutes`, so the grid really unmounts and the flush runs. The committed red
  (`red-hel2043-open-page-output.json`: :142 unexpected, 8 passed) and green (9 passed, 0 unexpected) match.
- **The owner ruling is recorded.** design.md Risks has the accepted behaviour change and cites escalation
  `HEL-2185-1797586272515-bec096`, option (a).
- **The JSON results show what was claimed.** Across `green-bare-dashboards-e2e/run_00..11.json`: 447 expected,
  0 unexpected, 0 flaky, 108 skipped.
- **The spec list is NOT complete** (non-blocking; I closed the gap myself, see below).
  - I rebuilt the list with `git grep` over `e2e` and `e2e/support`. It covers:
    - specs with a bare `"/dashboards"` literal in any of the three quote styles;
    - specs with `waitForShell: true`;
    - specs that import the support helpers that open `/dashboards` (hel1575-dashboard-tabs, hel1583-glass-nav,
      hel1585-document-never-scrolls, hel2043-matrix-rows, multiDenialSeed, state-surface-contrast-guard*,
      hel1573-motion-primitives).
  - That finds three specs that reach bare `/dashboards` and are missing from `e2e-bare-dashboards-spec-list.txt`:
    `hel2043-proposal-card-refresh.spec.ts` (`startAt: "/dashboards"`), `hel2078-desktop-unchanged.spec.ts` (`:19`,
    `:88`) and `hel2078-folder-header-pinned.spec.ts` (`:264`). Two of them create a board first, so the redirect
    really fires there.
  - Five listed specs never appear in any run JSON: hel666, hel716, hel813 (`*.regression.spec.ts`), hel909 and
    hel968. That is expected: `playwright.config.ts` `testIgnore` quarantines all five, so CI does not run them either.
  - The other listed specs that seem missing (hel1573, hel1583-glass-nav-*, state-surface-contrast-guard-*) are
    present. Their tests are defined in support modules, so the JSON reports them under `support/...`.
  - So design.md's "closed by running every one" claims more than was run. I ran the three missing specs myself and
    they are green (Phase 3). PR CI on this head is fully green as well.

**The whole PR against the ticket:**
- **AC1:** list, sheet and breadcrumb picks go through `useRouteFollowsSelection` (push when the URL was in step). The
  `hel2185-picker-url-picks` specs cover the sheet at 412x915 and the list at 915x412 and 1280x800.
- **AC2 and AC3:** Back and reload are asserted in the picks spec. A fast Back is covered by the fast-back spec and the
  `popstate` reconcile.
- **AC4:** proposal.md enumerates every selection site. Lifecycle covers the first run from the bare drop zone.
- **AC5:** the red runs are committed (`red-e2e-output.json`, `red-jest-output.txt`).
- **Spec delta scenarios:** each has an e2e or jest witness, as earlier cycles verified. The product code is unchanged
  since then.
- **Constraints C1, C2 and C3 are honoured.**
  - C1: the hook returns when the committed id is null.
  - C2: the hook returns early before the id is parsed, and `committedDashboardId` catches a malformed path.
  - C3: it is documented in design.md Risks.
- **Tasks:** all items, 3.6 included, are checked and match the diff.
- **Scope:** there is no scope creep. The `hel1585-…-guard-preconditions` and `routePatterns.test.ts` edits are needed
  because the routes moved into `dashboardViewRoutes.tsx`.

Issues: none blocking.

### Phase 2: Code Review — PASS

I ran the gates myself at HEAD, in `WORKTREE_PATH`, after `cd frontend && nice -n 19 npm ci`:
- **`npm run lint`:** exit 1, with 24 errors. All of them are in the gitignored, rendered `scripts/concertino/**`
  (CON-313, a known problem on main). ESLint with `--max-warnings=0` on every changed `.ts`/`.tsx` file exits 0.
- **`npm run format:check`:** exit 0.
- **`npm run typecheck`:** exit 0.
- **`npm test` (3 workers):** root 135 suites and 1384 tests pass; frontend 1344 suites and 13478 tests pass; 0 fail.
  Output: `/home/matt/Development/helio/.concertino/runs/HEL-2185/evidence/.concertino/scratch/HEL-2185/eval5-jest.txt`.
- **`npm --prefix frontend run build`:** exit 0.
- **Backend:** no backend file is in this branch's diff, so I did not run `sbt testFull`. CI's backend legs pass.

Code review:
- `useRouteFollowsSelection.ts` (79 lines), `useBareRouteRedirect.ts` (31) and `dashboardViewRoutes.tsx` (21) are small
  and typed, with no `any`. Both hooks guard their effects correctly.
- No changed file is over about 400 lines. The largest are `AppRoutes.tsx` at 186 lines and the hook test at 179.
- **Skipped hooks (CON-185):** this round's commits used `-n`, as the CON-313 brief allows. That is disclosed in the
  brief and the PR. My own gate run above covers the content.

Issues: none blocking.

### Phase 3: UI Review — PASS

I started the servers with `start-servers.sh` on 7617 and 10524. `DATABASE_URL` pointed at lane DB `helio_hel2185` and
`DB_USER` was exported in the same command. `assert-phase.sh servers` passed. Both processes started fresh at
19:33Z, after the merge. I ran e2e with 2 workers and `nice -n 19`, with the same DB variables:

- **Run A: 42 passed, 0 unexpected, 0 flaky, 20 skipped.** The 20 skips are the opt-in hel2043 matrix, which runs only
  with `HELIO_REFRESH_MATRIX=1`.
  - The hel2185 picks (5), lifecycle (6) and fast-back (6) specs.
  - The four chart specs, 4 variants each: hel1305-chart-time-axis-dashboard, hel1306-chart-reference-lines-render,
    hel1508 and hel1517.
  - hel2043-open-page, where `:142` passed.
  - JSON: `/home/matt/Development/helio/.concertino/runs/HEL-2185/evidence/.concertino/scratch/HEL-2185/eval5-e2e-a.json`.
- **Run B: the three specs missing from the list. 41 passed, 0 unexpected, 0 flaky.**
  - hel2043-proposal-card-refresh: 5 passed.
  - hel2078-desktop-unchanged: 16 passed.
  - hel2078-folder-header-pinned: 20 passed.
  - JSON: `/home/matt/Development/helio/.concertino/runs/HEL-2185/evidence/.concertino/scratch/HEL-2185/eval5-e2e-b.json`.
- **Run C: `HELIO_REFRESH_MATRIX=1`, the full hel2043-open-page and hel2043-stale-exits. 29 passed, 0 unexpected,
  0 flaky.** This includes the matrix rows whose screen is `/dashboards`. The executor's runs skipped all of them,
  stale-exits included.
  - JSON: `/home/matt/Development/helio/.concertino/runs/HEL-2185/evidence/.concertino/scratch/HEL-2185/eval5-e2e-c.json`.
- **Breakpoints:** the hel2185 specs cover 412x915, 915x412 and 1280x800. This PR changes no CSS.
- **Cleanup:** afterwards `helio_hel2185` holds one user (the pre-existing one) and 0 `@example.test` users. I stopped
  the servers with `stop-servers.sh`, and both ports are free. I left no watchers running.
- **PR #1532 CI on `4a0e85ea0`: finished and green on attempt 1, with no reruns.**
  - 31 pass and 1 skips (`label-update-type`). `ci-complete` passes.
  - All 14 e2e legs, 4 backend legs, `frontend` and 3 frontend-jest legs pass.
  - Run 50371586884.

Issues: none.

### Overall: PASS

### Change Requests
None.

### Non-blocking Suggestions
- design.md Risks says the gate defect "is closed by running every one". In fact `e2e-bare-dashboards-spec-list.txt`
  missed three specs (hel2043-proposal-card-refresh, hel2078-desktop-unchanged, hel2078-folder-header-pinned) and
  skipped the opt-in hel2043 matrix. This report's runs B and C close that gap, and CI is green. If the artifacts are
  touched again, point that sentence at this report.
- `resourceNavigation.ts:71-72` still builds `/dashboards/${ref.id}` without `encodeURIComponent`, while both hooks
  encode. Ids are UUIDs, so nothing is affected today. This has been open since earlier cycles.
- PR body: say that the sidebar "Dashboards" link no longer flushes staged edits on the spot (owner-accepted), and that
  clicking it on `/dashboards/<A>` leaves an extra history entry for the same dashboard.
