## Evaluation Report — Cycle 1 (evaluation-1.md)

Reviewed HEAD `3f40ebfcbc010c7315d0c79643f2d4ff2a8c8f95` against base `cad3fc26e91f2ab10de97668e14259095c016872`
(resolved live with resolve-review-base.sh). Commits: 3a134c9ef (red), be5f18432 (impl), 57dfaba59 (red, fast Back),
3f40ebfcb (popstate fix).

### Phase 1: Spec Review — FAIL

Checked:
- AC1 (sheet 412x915, list 915x412 and 1280x800 push `/dashboards/<B>`): met. Checked in my own e2e run and by hand in
  the running app on port 7617. Sheet: history 8 -> 9, URL B, Back -> A, Forward -> B, reload stays on B. 915x412 list:
  10 -> 11, Back -> A.
- AC2 (Back) and AC3 (reload): met in the app. Reload is asserted by e2e only for the list (see CR2).
- AC4 (enumeration, HEL-1209 first run): proposal.md lists every selection site. The first run from the bare drop zone
  lands on `/dashboards/<id>` with `state.usr.firstRun` kept. The refine bar is shown for a beta-tier user (screenshot
  below). For a free-tier user it is hidden by the existing tier gate in `FirstRunRefineBar.tsx:15`, not by this change.
- AC5 (e2e red on main first): verified. `red-e2e-output.json` has 8 failures, all URL mismatches (`Expected
  /dashboards/<B>`, `Received` the A or bare path). The 3 passes are the controls: chip row, unknown deep link, first
  run. `red-jest-output.txt` has 10 failures, all `Received "/dashboards"` or a stale path. I reproduced the fast-Back
  red myself in a detached scratch worktree at 57dfaba59: 2/2 failed with `Expected "A" / Received "B"`.
- Constraints C1 to C3: honoured. C1 is the `committed === null` return; mutation M4 below turns 2 tests red. C2: the
  committed id is computed after the unchanged-selection return, inside a try/catch. C3 is listed in design.md Risks.
- `resourceNavigation.test.tsx`: the expectation changes are legitimate. They follow design.md D4 (the palette goes
  straight to `/dashboards/<id>`). The new third case (already at `/dashboards/d1`, no extra navigate) keeps the old
  "no redundant navigate" intent.
- The four bare-URL e2e assertions are unchanged, and each still holds for the stated reason (nothing is selected at
  that moment). hel1577:99 (auth fails, so no list), hel1578:57 (fresh user, step by step), hel1572 no-flash:83 and
  hel1782:277 (build-your-own clears the selection) all passed in my run.
- Scope: frontend only, as planned. No schema or API change.

Issues:
- Task 1.2 is ticked as "sheet and list pick ... reload stays on B", and AC5 asks for an e2e "at phone (title sheet)
  and desktop (list)" asserting "the URL, Back, and reload". The sheet test
  (`e2e/hel2185-picker-url-picks.spec.ts:54-76`) never reloads. Only the list tests do. See CR2.

### Phase 2: Code Review — FAIL

I ran every gate myself, fresh, in WORKTREE_PATH after `cd frontend && nice -n 19 npm ci`:
- `npm run lint`: exit 1, 24 errors. All 24 are in gitignored rendered files: `scripts/concertino/agent-guard.cjs`,
  `follow-up-policy.cjs`, and `lib/{ci-rollup,follow-up-rules,gate-verdicts,guard-paths,guard-shell,merge-settings,ticket-lookup}.cjs`.
  This is CON-313, not this diff.
- `eslint --max-warnings=0` on every changed .ts/.tsx file: exit 0.
- `npm run format:check`: pass.
- `npm test`: pass. 134 suites / 1382 tests at the root, and 1335 suites / 13419 tests in the frontend.
- `npm --prefix frontend run build`: pass.
- Every other pre-commit hook step, run one by one: all exit 0. That covers typecheck, check:e2e-types,
  check:helio-mcp-types, check:schemas, check:spec-structure, check:openspec (and selftest), and every other check:*
  and *:selftest step in `.husky/pre-commit`.
- Skipped hooks (CON-185): all four commits were made with `-n`, and every one says so in its message. The two red
  commits skipped it because the Jest step cannot pass on a red run (allowed by C12; it must be stated in the PR body).
  be5f18432 and 3f40ebfcb skipped it for CON-313, and I confirmed above that the only lint failure is outside the diff.
  Note that this is four `-n` commits, not two.

Mutation checks. I ran each one in a throwaway `git worktree add --detach` at HEAD under scratch, applied it with
`git apply`, and removed the worktree afterwards. Baseline: 32/32 pass across the hook, index-route and
resourceNavigation suites.
- M1, drop the known-id check in the popstate listener: 1 red.
- M2, no popstate listener: 2 red.
- M3, drop the in-step / settled-not-found guard: 1 red.
- M4, drop the C1 null guard: 2 red.
- M5, always push and never replace: 1 red.
- M6, the index route drops its `window.location` bare-path guard: 1 red.
- M7, the index route drops state forwarding: 1 red.
Every guard is failable.

Could the popstate listener fight DashboardRoute's select-on-id effect or the tab listeners? I found no such path.
- The tab listeners (`dashboardTabsListeners.ts:58,95`) are keyed on state transitions. A second
  `setSelectedDashboardId(A)` from the route effect after the listener's own (A) is a no-op there.
- The listener returns early when the selection already equals the committed id. On a normal (slow) Back it only
  dispatches what the route effect would have dispatched one render later.
- The only action-keyed consumer, `layoutHistorySlice.ts:136` (exits layout edit mode), runs only on a real change of
  shown dashboard, which already exited edit mode on main.
- Tab hydration: listeners are inert until `hydrated`, the same as for the route effect.
- No other `popstate` listener exists in `frontend/src`.
- A hand probe at 915x412 (list pick, then `history.back()` 5-55 ms later, 6 rounds) ended on URL A with A shown
  every time.

Issues:
- `e2e/support/hel2185-picker-url.ts:59-62`: the comment on `letRouterSettle` is now false. It says a fast Back
  returns to a route whose id never changed "and nothing re-selects it (reported as a finding, not covered here...)",
  but 3f40ebfcb fixed exactly that with the popstate listener and added a spec for it. The helper is a fixed
  `page.waitForTimeout(400)` used as a synchronisation device before Back at `hel2185-picker-url-picks.spec.ts:72,94,114`
  and `hel2185-picker-url-lifecycle.spec.ts:79`. That breaks CONTRIBUTING's comment rule, because the comment no longer
  matches the code. It also hides the fix's own regression surface in the four flows (sheet, chip row, bare redirect,
  tab close) that the fast-Back spec does not repeat. See CR1.

### Phase 3: UI Review — PASS

Servers: `start-servers.sh` with `DATABASE_URL` set to the lane DB `helio_hel2185` in the same command. That the
backend really used the lane DB is confirmed by the anchored e2e cleanup: "deleted 17 recorded throwaway user(s)" runs
db.cjs's guard that the user exists in the connected DB. Before each UI result the shared browser was on port 7617
with no dialog open.

- Happy path, checked in the running app.
  - 412x915: the title sheet pick pushes one entry and Back/Forward/reload agree. The bottom nav keeps Dashboards
    active on `/dashboards/:id`.
  - 915x412: a list pick pushes one entry and Back returns.
  - 1280x800: list pick, tab-strip activation and palette pick each move the URL. The palette pick added exactly one
    entry, and Back returned to the previous dashboard.
  - Bare `/dashboards` is replaced by the active tab's `/dashboards/<id>`.
- First run (HEL-1209): drop a CSV on the bare drop zone, land at `/dashboards/<id>`, and the refine bar ("Built from
  sales. Want it tweaked? Refine with the assistant") is shown (beta tier).
- e2e (mine, 2 workers, lane DB):
  - `hel2185-picker-url-{picks,lifecycle,fast-back}`: 17/17 pass.
  - Related existing specs: 52/52 pass. These were hel1577-session-check-failure, hel1578-home-page,
    hel1572-...-type-style-no-flash, hel1782-viewer-shell, hel1575-...-palette-tabs, hel1575-delayed-restore-no-update-loop,
    hel1575-reload-after-edit, hel1624-direct-load-selection, hel1668-phone-sheet and hel503-palette-global-resource-search.
- Console: no errors from any tested flow. The only errors were the expected pre-login 401 on `/api/auth/me` and one
  502 from `/api/.../converse`, which came from my accidental "Ask the assistant" Enter in the palette (no model key in
  lane; unrelated to this diff).
- Breakpoints: horizontal overflow is 0 at 1280, 915, 768, 412 and 360. No CSS changed in this diff, so theme parity
  is unaffected. The app rendered in dark; the first screenshot's filename says "light" but it is the dark theme.
- Accessibility: no new interactive elements. The existing sheet, list and palette controls keep their names.

Evidence (persisted):
- `/home/matt/Development/helio/.concertino/runs/HEL-2185/evidence/.concertino/scratch/HEL-2185/eval-firstrun-refine-1280-light.png`
- `/home/matt/Development/helio/.concertino/runs/HEL-2185/evidence/.concertino/scratch/HEL-2185/eval-sheet-412-open.png`
- `/home/matt/Development/helio/.concertino/runs/HEL-2185/evidence/.concertino/scratch/HEL-2185/eval-list-1280-after-back.png`
- `/home/matt/Development/helio/.concertino/runs/HEL-2185/evidence/.concertino/scratch/HEL-2185/eval-e2e-hel2185.json`
- `/home/matt/Development/helio/.concertino/runs/HEL-2185/evidence/.concertino/scratch/HEL-2185/eval-e2e-related.json`

Cleanup: I deleted my eval user (id 3f1561e4-32be-425e-8b7d-b8e7b58f2516) from `helio_hel2185` with buildUserDeleteSql
by exact id (0 rows remain). I stopped the servers with stop-servers.sh and removed the scratch mutation worktree.

### Overall: FAIL

### Change Requests
1. Remove `letRouterSettle` (`e2e/support/hel2185-picker-url.ts:59-62`) and its four call sites
   (`e2e/hel2185-picker-url-picks.spec.ts:72,94,114` and `e2e/hel2185-picker-url-lifecycle.spec.ts:79`, plus both
   imports). Its comment states a defect that 3f40ebfcb fixed, and the 400 ms sleep keeps these four Back paths from
   ever exercising the popstate fix. Re-run both spec files green with no wait before Back. If one of them is genuinely
   unstable without the wait, that is a finding against the fix: report it rather than keeping the sleep. If a wait
   truly must stay, rewrite its comment to say what it waits for now.
2. Add the reload leg to the phone title-sheet test (`e2e/hel2185-picker-url-picks.spec.ts`, the "phone title sheet
   pick" test, after the history-length assertion): `await page.reload(); await expectShown(page, "Pick B");
   expect(path(page)).toBe(\`/dashboards/${ids["Pick B"]}\`);` before the Back. Order it as the list tests do (reload,
   then Back to A). Task 1.2 and AC5 claim reload is asserted for the sheet pick.

### Non-blocking Suggestions
- `frontend/src/shared/chrome/resourceNavigation.ts:71-72` builds `/dashboards/${ref.id}` without `encodeURIComponent`,
  while `useRouteFollowsSelection.ts:77` and `DashboardsIndexRoute.tsx:26` encode. The ids are UUIDs, so this is
  harmless. It is a consistency nit.
- The first-run e2e asserts `history.state.usr.firstRun` rather than the visible refine bar, because a fresh e2e user
  is free tier and the bar is tier-gated. That is acceptable, but a one-line comment saying why it is not a visibility
  assertion would help the next reader.
- PR body: state all four `-n` commits and their reasons (two red, two CON-313), C3, and the `app/AppRoutes.tsx` touch
  (for the HEL-2186 lane).
