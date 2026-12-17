## Evaluation Report — Cycle 2 (evaluation-2.md)

Reviewed HEAD `3dfb55dd9c4c868ce3c9434cdf2664ee968cc878` against live base `e8d8bc2b070d757793ae90ff8b84806c42fe6a66`.
The cycle-2 delta (`162685bef..3dfb55dd9`) changes `results.md`, one comment in `e2e/device-plans/hel450-sizing.ts`, and
adds `evaluation-1.md`. No product code changed.

### Phase 1: Spec Review — FAIL

Cycle-1 change requests:
1. D1 suspected file: done for the title sheet (`usePickerSelection.ts:114`, `DashboardRoute.tsx`; `resourceNavigation.ts`
   correctly ruled out). **Incomplete for the landscape list; see the new issue below.**
2. "Back leaves the app": done. results.md now states the measured fact and labels `about:blank` as a test-setup artifact.
3. HEL-1209 intent: done (the "Intent" bullet).
4. 611px comment: done (`hel450-sizing.ts:21`).
5. Hook outcome: done (`results.md:114-117`).

New issue, and it originates in my own cycle-1 report. Cycle 1 said "the title sheet and the context list select
through `usePickerSelection.ts:114`". The context list does not use that path. S06d clicks the landscape Dashboards
context list. That list is `ContextListBody.tsx:31` -> `DashboardList` -> `frontend/src/features/dashboards/ui/DashboardListRow.tsx:127`,
whose `onClick` calls `dispatch(setSelectedDashboardId(dashboard.id))` directly and does not navigate. `usePickerSelection`'s
`onSelect` is consumed only by `MobileShell.tsx:52` (the phone sheet). So results.md's D1 "Suspected file" line covers
S06c's entry point and misses S06d's. A fix-batch working from it would fix the sheet and leave the list broken. My
cycle-1 wording caused this, not the executor; the record still has to be correct before it goes to triage.

### Phase 2: Code Review — PASS

Fresh gate run on HEAD, with logs in `.concertino/scratch/HEL-450/eval2-*.log`:
- eslint on `e2e/device-plans` and `playwright.devplan.config.ts`: exit 0.
- prettier on the changed files: exit 0. Repo-wide `format:check`: exit 0.
- `check:e2e-types`, `check:e2e-evidence-paths`, `check:e2e-user-cleanup`, `check:e2e-guard-boot-wait` and
  `check:e2e-prod-build-projects`: exit 0.

The runner change is a comment only, so the cycle-1 full re-run still stands: 21 passed, 2 failed (S06c/S06d), 10 skipped.

Hook skip (CON-185): this commit also used `--no-verify`, and its message discloses that and gives the reason (the same
CON-313 eslint failure, limited to the gitignored rendered files). Acceptable.

### Phase 3: UI Review — N/A

No trigger path changed.

### Overall: FAIL

### Change Requests

1. `openspec/changes/android-chrome-emulation-test-run/results.md:139-142` (D1 "Suspected file"): add
   `frontend/src/features/dashboards/ui/DashboardListRow.tsx:127` as the S06d entry point. It is the Dashboards context-list
   row `onClick`, which dispatches `setSelectedDashboardId` and does not navigate. Keep `usePickerSelection.ts:114` as the
   S06c (title sheet, via `MobileShell.tsx:52`) entry point. One line; no other change needed.

### Non-blocking Suggestions

- `evaluation-1.md` is now committed and carries my incorrect "the title sheet and the context list" sentence. It is
  history, so leave it. This report supersedes it.
