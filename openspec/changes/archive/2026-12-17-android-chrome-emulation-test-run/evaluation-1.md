## Evaluation Report — Cycle 1 (evaluation-1.md)

Reviewed HEAD `162685bef957fd0ebde4deac3a19b1bb078dcd25` against live base `e8d8bc2b070d757793ae90ff8b84806c42fe6a66`.

### Phase 1: Spec Review — FAIL

The runner, the config and the CI exclusion match the ticket and design D1-D8. No product code changed: the diff touches
only `e2e/`, `playwright.devplan.config.ts` and `openspec/changes/...`. All tasks are checked and match the work. The
results document is the deliverable, though, and parts of its D1 entry are wrong or overclaimed. Those fail the AC
"defects recorded as a structured list for the fix-batch ticket":

1. **Wrong suspected file for D1** (`results.md:133`). It names `frontend/src/shared/chrome/resourceNavigation.ts`, but
   that navigator's dashboard case calls `navigate("/dashboards")` whenever the path is not `/dashboards`. That would
   change the URL, which is the opposite of what was observed. The title sheet and the context list select through
   `frontend/src/shared/chrome/usePickerSelection.ts:114` (`onSelect: (item) => dispatch(setSelectedDashboardId(item.id))`),
   which dispatches and does not navigate. `frontend/src/features/dashboards/ui/DashboardRoute.tsx` says the same in its
   doc comment (HEL-1209): "Selection stays Redux-only (the sidebar still drives it), so this only selects the routed
   dashboard when the id changes ... never on every selection change, which would fight the sidebar." The fix-batch
   would start in the wrong file.
2. **"Back leaves the app" is an artifact of the test** (`results.md:129`). The probe's tab had only one history entry:
   it opened `/dashboards/<A>` with `page.goto` in a fresh context. So Back landing on `about:blank` was guaranteed
   whatever the app did. The measured fact is narrower: picking from the sheet or the list adds no history entry and
   does not change the URL, so Back skips past B to whatever came before A. Whether that exits the app depends on how
   the user reached A.
3. **The D1 triage omits the HEL-1209 design context.** A URL that does not follow a sidebar selection is documented in
   `DashboardRoute.tsx` as a deliberate trade-off, while the phone chip row does navigate (S06 passes that). The
   inconsistency is a real finding and BUG / Medium+ is a fair call. The entry still needs to name the documented
   intent, so the driver triages it knowing that this is a design change, not a one-line fix.

D1 itself is real and reproduces (see Phase 2). Everything else in results.md I checked against my own re-run and found
accurate: S05 layoutVersion 11/11 with no writes, backgrounding NEEDS-REAL-DEVICE, beforeinstallprompt 0,
installability errors `[]`, and the landscape grid container at 611px (10 stack items, 0 grid items, so the
contradiction of design D-context is correct).

The CONSTRAINTS list in `workflow-state.md` is empty, so there are none to check.

### Phase 2: Code Review — FAIL (one mechanical comment inaccuracy; gates clean)

Gates, fresh run in `WORKTREE_PATH` (logs in `.concertino/scratch/HEL-450/eval-*.log`):
- `npx eslint --max-warnings 0 e2e/device-plans playwright.devplan.config.ts`: 0
- `npx prettier --check` on every changed text file: 0. `npm run format:check` (repo): 0
- `check:e2e-types`, `check:e2e-evidence-paths`, `check:e2e-user-cleanup`, `check:e2e-guard-boot-wait`,
  `check:e2e-prod-build-projects`: all 0
- `npm run lint` (repo): exit 1. All 24 errors are in 9 files under `scripts/concertino/**`, which is gitignored and
  rendered (confirmed with `git check-ignore`). None are in this diff. That corroborates the executor's `-n` reason.
- `npm test` and the frontend build are not required, because no `frontend/**` or `backend/**` file changed.

CI exclusion was verified, not taken on trust. `npx playwright test --list` with the base config lists 1912 tests in
304 files, with 0 devplan or device-plans hits. The regression config lists 1916 tests in 306 files, also with 0 hits.
The devplan config lists 33 tests in 3 files. `git grep` finds no reference to devplan or device-plans in `.github`,
`scripts/*.mjs` or `package.json`.

The full plan was re-run on the lane DB (`eval-full.json`, `eval-full.log`) and gave 21 passed, 2 failed (S06c, S06d)
and 10 skipped, the same as the executor's claim. S06c received the original dashboard's URL when the test expected
B's. S06d did the same. The committed defect screenshot shows the h1 on "HEL450 third board". The `red-*` proofs are
Playwright JSON reports written by the runner. Each shows the intended assertion failing: `.app-content` sideways,
markdown nested scroller, S05 byte-identical, and S07 back-from-Dashboards.

Hook skip (CON-185): the commit message discloses `--no-verify` and gives the reason. That is acceptable.

File sizes: the largest file is 352 lines, under budget. There is no dead code, `any` or TODO.

Issue:
- `e2e/device-plans/hel450-sizing.ts:21`: the doc comment says the rail and context list leave "about 560px
  (measured, results.md)". Both runs measured 611px (`landscapeMount.gridContainerWidth`), and results.md says 611.

### Phase 3: UI Review — N/A

No trigger path changed. The diff has no `frontend/**`, `ApiRoutes.scala`, `schemas/**` or `openspec/specs/**` file. The
devplan runner itself was nonetheless re-run end to end on the production build (Phase 2).

### Overall: FAIL

### Change Requests

1. `openspec/changes/android-chrome-emulation-test-run/results.md:133`: change D1's suspected file to
   `frontend/src/shared/chrome/usePickerSelection.ts:114` (dashboard `onSelect` dispatches `setSelectedDashboardId`
   only). Also name `frontend/src/features/dashboards/ui/DashboardRoute.tsx`, the HEL-1209 route that selects only on a
   route-id change. Drop `resourceNavigation.ts`, or keep it only as a separate path that navigates to bare
   `/dashboards`.
2. `results.md:128-130`: replace "landed on `about:blank` (history held no entry), so Back leaves the app" with the
   measured fact. The pick pushes no history entry and does not change the URL, so Back skips B. In the probe, A was
   the tab's first entry, so `about:blank` reflects the test setup and is not evidence that the app exits.
3. `results.md`, D1: add one line on intent. `DashboardRoute.tsx`'s doc comment records Redux-only sidebar selection as
   deliberate (HEL-1209), and the phone chip row navigates. The inconsistency between the two entry points is the
   defect, and the fix is a routing-design change.
4. `e2e/device-plans/hel450-sizing.ts:21`: change "about 560px" to "611px".
5. `results.md:114-115` (handoff item 7): state the hook outcome directly instead of "in the hand-back". The commit was
   made with `--no-verify` because repo-wide eslint fails on the gitignored rendered `scripts/concertino/**/*.cjs`
   (CON-313), while eslint on this change's files is clean. A results document that the owner reads should not point to
   a hand-back the owner never sees.

### Non-blocking Suggestions

- `hel450-android-chrome.devplan.ts` S02b fallback: on the no-button path, `status(info, "OBSERVED")` is pushed after
  `"EMULATED"`, so the test would carry two `status` annotations. Pushing the status once, after the branch, would keep
  the JSON unambiguous. The branch did not trigger in either run.
- Evidence nesting: `evidence/.concertino/scratch/HEL-450/final.json` resolves. It mirrors the scratch source path that
  was passed to `persist-evidence.sh`, which is odd but sound. Spelling out the full absolute path for `final.log` and
  `final-s06.log` instead of `.../` would make every ref copy-pasteable.
