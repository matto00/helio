## Evaluation Report — Cycle 2 (evaluation-2.md)

Reviewed HEAD `78616cdb3b9b40078f933847e619485452ddb193`. I re-read only the cycle-2 delta (`8a4a0c79c..78616cdb3`); the
planning artifacts are unchanged.

### Phase 1: Spec Review — PASS
Issues: none.
- Cycle-1 CR2 is resolved. `PanelOutputStandingRoutesSpec` now covers all three write paths:
  - PATCH: already covered in cycle 1.
  - Create: `POST /api/panels` sends a markdown panel carrying `"outputAccess":"removed"`.
  - Batch update: `POST /api/panels/updateBatch` sends a panel carrying the marker.
- Both new tests assert a 2xx, no marker on the next list, and `panelRowsMentioning("outputAccess") == 0`. Both pass in my
  run.
- Deviation 4 (no Rename on the phone stack) stands as accepted in cycle 1. It is still a judgment item for the skeptic.

### Phase 2: Code Review — FAIL

Gates, my own fresh runs after `npm ci` at the root and in `frontend/`, with the lane DB exported:
- `npm run lint`, `npm run format:check` and `npm run typecheck`: clean.
- Hook check scripts, all exit 0: repo-integrity, e2e-types, schemas, spec-structure, openspec, scala-quality,
  test-temp-dir-hygiene, e2e-evidence-paths, e2e-user-cleanup, no-credential-leak, eslint-ts-rules, tokens.
- `npm test`: root 127 suites / 1297 tests passed; frontend 1108 suites / 11440 tests passed, 3 workers.
- `npm --prefix frontend run build`: OK.
- Backend shard over everything the delta touches, run as `nice -n 19 sbt -J-Xmx3g "testOnly ..."`:
  - Packages: `api.routes.dashboards`, `services.ask`, `api.routes.ask`, `services.dashboards`, `api.routes.panels`,
    `infrastructure.persistence.dashboards`, plus `OutputHistoryQueryCountSpec`.
  - Result: 62 suites, 579 tests, 0 failed, `hel1468-guard failed=0`.
  - The main-code delta is only a re-indent of `PublicPanelListResolver` and a doc comment in
    `DashboardChangesRepository`. Cycle 1's full seven-shard `testFull` (12162 tests green) is otherwise unaffected.
- File length: the largest changed file is still `PanelDetailModal.tsx` at 381 lines. The new files are 56 lines (CSS)
  and 68 lines (test).

Verified fixed from cycle 1:
- CR1, shared confirm: `RemovedPanelStackItem.tsx` now uses `ConfirmInline` with `confirmAriaLabel={`Delete ${panel.title}`}`.
- CR1, button styling: the action buttons use the new `.mobile-panel-stack__removed-btn` (token-only CSS:
  `--control-sm`, `--space-*`, `--text-sm`, `--weight-medium`, `--app-*`; `check:tokens` resolves every var). Measured
  live at 390 px: 28 px tall, 14 px font, 16 px gap, a 44 px `::after` expander under
  `@media (max-width: 768px), (pointer: coarse)`.
- CR1, jest coverage: `RemovedPanelStackItem.test.tsx` covers Delete -> Confirm dispatching the delete, Cancel,
  role-gated actions, and `expectTapExpander` for both selectors.
- The non-blocking items are addressed:
  - the dead `panel-grid-card--removed` class was dropped;
  - the stale `DashboardChangesRepository` doc comment was updated;
  - `PublicPanelListResolver` was re-indented;
  - the `null` argument is now documented in `AskAccessStandingSpec`;
  - the evidence counts are fixed.

Issues:
1. [mechanical] DESIGN.md §3 "Expander tiling" (HEL-772). The confirm state's hit regions overlap the Bind button's, so
   the later-painted Bind steals taps.
   - `RemovedPanelStackItem.css:8-9` sets `gap: var(--space-4)` (16 px) on the claim "rows are --control-sm (28px) tall
     ... so a 16px gap tiles the expanders exactly".
   - That holds for the idle state only. In the confirm state the first row is `ConfirmInline`'s buttons, which measure
     **25 px** tall (`ConfirmInline`'s own 4px/8px padding at 12 px font). A 25 px button needs `2 x (44-25)/2 = 19 px` to
     tile against the next 28 px row's expander.
   - Measured live (owner, 390x844, dark), bisecting with `elementFromPoint` at 0.25 px steps through Confirm's
     horizontal centre:
     - Confirm's hit region runs from y=649.41 to 691.91, i.e. **42.5 px**, below the §3 threshold of
       `44 - 0.25 = 43.75`;
     - from y=691.91 down, the point resolves to "Bind to another Output";
     - Cancel measures the same.
   - Only owners see Bind, so an editor's confirm row is unaffected.
   - Evidence:
     `/home/matt/Development/helio/.concertino/runs/HEL-1863/evidence/.concertino/scratch/HEL-1863/eval/c2-phone-390-dark-confirm.png`
     and `.../eval/c2-phone-390-light-confirm.png`.

### Phase 3: UI Review — PASS (objective checks)

The servers ran on 7295/10202 with the lane DB. I seeded owner, editor and viewer, revoked the editor, and checked the
phone removed item at 390x844 in light and dark (the visual check the executor did not take):
- Both states render as consistent token-styled outline buttons under the EmptyState, in both themes.
- Delete opens the shared `ConfirmInline` row (red Confirm, outline Cancel), and Cancel restores the idle state.
- No console errors.
- Afterwards I deleted the seeded users by exact id with `buildUserDeleteSql` (0 remaining), stopped the servers with
  `stop-servers.sh`, and removed the cookie jars. The worktree is clean.

Evidence:
- `/home/matt/Development/helio/.concertino/runs/HEL-1863/evidence/.concertino/scratch/HEL-1863/eval/c2-phone-390-dark.png`
- `.../eval/c2-phone-390-light.png`
- `.../eval/c2-phone-390-dark-confirm.png`
- `.../eval/c2-phone-390-light-confirm.png`

The only UI defect is the tap-target tiling above, which is graded in Phase 2.

### Overall: FAIL

### Change Requests
1. `frontend/src/features/panels/ui/removed/RemovedPanelStackItem.css:8-9`: make the column gap tile against the 25 px
   `ConfirmInline` row as well as the 28 px buttons.
   - Simplest fix: `gap: var(--space-5)` (20 px >= 19 px), and correct the comment to state the 25 px confirm-row case.
   - Alternative: give `.mobile-panel-stack__removed-actions .ui-confirm-inline button` `min-height: var(--control-sm)`
     so every row is 28 px and 16 px tiles.
   - Re-measure Confirm/Cancel with `elementFromPoint` in the owner's confirm state and record the result in the evidence.
   - Optionally add a jest assertion pinning the gap token next to the existing `expectTapExpander` checks.

### Non-blocking Suggestions
- For the skeptic (judgment items carried from cycle 1):
  - no Rename on the phone/tablet removed item;
  - the lock icon on the share view's generic "Unavailable";
  - the EmptyState sits low in a tall desktop card.
