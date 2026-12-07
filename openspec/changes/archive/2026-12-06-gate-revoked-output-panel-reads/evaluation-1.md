## Evaluation Report — Cycle 1 (evaluation-1.md)

Reviewed HEAD `8a4a0c79c20df5c03e3d70e0e047468d4038b25e` against the live-resolved base `74500902eeabe44a9c37c364fdc9b545434f459a`.

### Phase 1: Spec Review — FAIL

Passing:
- The AC is met through read-time gating (option (a), the owner ruling). Every path in design D2 is gated. I grepped
  `findByIdInternal`/`findByIdsInternal` under `api/routes/dashboards`, `services/dashboards`, `services/ask`,
  `infrastructure/persistence/dashboards` and `api/routes/panels` myself:
  - `PublicPanelOutputResolver.resolvePanelOutput` gates with `isLive` before `findByIdInternal`. Output-meta,
    provenance, history, insight, filter-capabilities and distinct-values inherit it. `panelIdsByOutput` filters too.
  - `PublicPanelRowsResolver.resolveRows` is gated, and `AskReads` goes through it.
  - `PublicPanelListResolver` marks non-live panels before calling `resolveDataAsOf`/`resolveOrphanedControlIds`.
  - `DashboardPanelStatusService` filters before `findByIdsInternal`.
  - `DashboardChangesRepository` puts the predicate in its SQL.
  - `AskAccess.resolve(DashboardScope)` filters. `AskAccess.loadOutput` is reached only through the filtered scope.
  - The remaining hits are not panel read paths: `PanelBindingChecks` (write-time sizing), `PanelPatchApplier`
    (panel, not Output) and the dashboard `findByIdInternal` calls.
- The predicate (`OutputStandingOps.scala:19-28`) is correct for each case:
  - owner: `o.owner_id = d.owner_id`.
  - editor: an EXISTS on `role = 'editor'` with `grantee_id = o.owner_id`.
  - viewer: excluded by `role = 'editor'`.
  - public grant: excluded by `grantee_id = o.owner_id`, which never matches NULL.
  - pipeline: owner, or an editor grant on the pipeline.
  - It runs on `withSystemContext` (C8).
- I probed the live app. After the revoke, a share-link holder gets: rows 200 with an empty page; output-meta,
  provenance, history, insight and filter-capabilities each 404. Panel-status and dashboard-changes omit the panel, its
  source and its Output.
- No migration (C1). Caller rules are unchanged (C4). Schema plus seam fixture are present (C5). No owner/grantee ids
  appear on the share-link list or the viewer list: I counted 0 `ownerId` on both, and the seam spec asserts none of the
  three user ids appears.
- The red backend commit `deac48653` contains only the specs and the red evidence. The implementation commit changed
  only `OutputHistoryQueryCountSpec` among the tests, so the red proof is for the shipped tests.

Issues:
1. Spec divergence. The spec requires (scenario "A write carrying the marker stores nothing") and design D3 says
   "A test pins that a create, PATCH and batch update carrying `outputAccess` store nothing". The spec tests only PATCH:
   `PanelOutputStandingRoutesSpec.scala:156-166`. Create (`POST /api/panels`) and batch update are not covered. See
   Change Request 2.
2. Deviation (4), phone stack without Rename. The spec says owner and editors see the state "with rename and delete".
   On a phone/tablet shell (<=768 px) the removed item offers Delete and Bind but no Rename. I accept this as consistent
   with the phone idiom: live stack cards have no inline rename either, and rename lives in the detail modal, which the
   removed panel must not open. It is still a literal shortfall against the spec sentence. Not blocking; flagged for
   the skeptic and the owner.

### Phase 2: Code Review — FAIL

Gates (my own fresh runs in `WORKTREE_PATH` after `npm ci` at root and in `frontend/`, lane DB `helio_hel1863`):
- `npm run lint`: clean.
- `npm run format:check`: clean.
- `npm run typecheck`: clean.
- `npm test`: root 127 suites / 1297 tests passed; frontend 1107 suites / 11436 tests passed, 3 workers.
- `npm --prefix frontend run build`: OK.
- `sbt testFull`, run as seven `nice -n 19 sbt -J-Xmx3g "testOnly ..."` shards covering every test package: 1044
  suites, 12162 tests, 0 failed, 0 aborted, and `hel1468-guard failed=0` on every shard.
  - touched packages plus `OutputHistoryQueryCountSpec`: 570
  - `domain`, `spark`, `testkit`, `eval`, `testsupport`: 4414
  - `api.routes.pipelines`: 1141
  - remaining `api`: 1584
  - `services.pipelines`: 982
  - remaining `services`: 2084
  - `infrastructure` plus leftover `api` root specs: 1387
  - There are 1043 `*Spec` classes in the tree, so this covers the packages the executor skipped (deviation 3).
- Hook checks, all exit 0: `check:repo-integrity`, `check:e2e-types`, `check:helio-mcp-types`, `check:schemas`,
  `check:spec-structure`, `check:openspec`, `check:scala-quality`, `check:test-temp-dir-hygiene`,
  `check:e2e-evidence-paths`, `check:e2e-user-cleanup`, `check:no-credential-leak`, `check:eslint-ts-rules`,
  `check:tokens`.
- File length: nothing created or grown past ~400 lines. The largest is `PanelDetailModal.tsx` (361 -> 381).
  `PanelProtocol.scala` (349 -> 355) and `OutputRepository.scala` are under 400 (soft-budget warnings only).
- `OutputHistoryQueryCountSpec` bound 9 -> 10 is justified. The public history route now runs exactly one more
  statement: the single `isLive` standing query in `resolvePanelOutput`. The spec's real assertion is independence
  from point count (3 vs 150 points), and that still holds and passes.

Issues:
1. [mechanical] DESIGN.md §6, "Use these; do not hand-roll equivalents", which names `ConfirmInline` as the inline
   confirm/cancel for destructive row actions. `frontend/src/features/panels/ui/removed/RemovedPanelStackItem.tsx:37-56`
   hand-rolls a Delete -> "Confirm delete" / "Cancel" pair with raw `<button>`s instead of
   `ConfirmInline`.
2. [mechanical] DESIGN.md §3, "The 44px touch floor", and §4 type/spacing tokens. The phone item's action buttons
   ("Delete panel", "Bind to another Output", "Cancel") have no class and no styles. The wrapper class
   `mobile-panel-stack__removed-actions` (`RemovedPanelStackItem.tsx:36`)
   has no CSS rule anywhere. Measured live at 390x844: each button is 22 px tall with no hit expander, browser-default
   16 px font (not a `--text-*` token), `padding: 1px 6px`, and the wrapper is `display: block` with no `--space-*` gap.
   It renders as bare text next to the polished EmptyState in both themes (screenshots below).
3. Minor: `panel-grid-card--removed` (`RemovedPanelCard.tsx:81`) has no CSS rule either, so
   it is a dead modifier class. Either style it or drop it.

Otherwise: no new `any`; DRY is fine (one `isOutputRemoved` predicate and one SQL predicate string shared by both
queries); error handling degrades to the existing unresolvable-Output shapes; tests are meaningful. The executor's
mutation log (M1-M5) matches what the assertions would catch:
- M3 (viewer) is caught by the downgrade test.
- M4 (public grant) is caught by the public-plus-revoke test.
- M5 (caller context) is caught by `TwoUserRlsApiFixture`'s NOBYPASSRLS app pool.

### Phase 3: UI Review — FAIL

Servers were started with `start-servers.sh` (7295/10202, lane DB) and stopped with `stop-servers.sh`.
- Playwright `e2e/hel1863-revoked-creator-output-panel.spec.ts` (2 workers): 1 passed. It cleaned up its 3 users.
- Manual run against the app with my own seeded owner/editor/viewer, all deleted afterwards by exact id with
  `buildUserDeleteSql`:
  - Desktop 1440, dark and light: the removed card shows "Access removed" with owner copy. The menu offers exactly
    Rename / Delete / Bind to another Output. There is no Refresh and no Fullscreen.
  - Rename keeps the marker.
  - Bind opens "Swap output" with only the owner's own Outputs. Choosing one renders live rows, so the marker is
    dropped on rebind.
  - No network request named the removed panel's id or its Output id at any point (filtered request log).
  - No console errors.
  - Share view at 390 light and 1100 dark: "Unavailable / This panel is unavailable.", with no text mentioning access.
  - 768 dark: the phone shell renders the removed item.
- Visual cohesion (deviation 5): the desktop card and both share layouts are consistent with the app in both themes.
  The phone/tablet removed item is not: its actions are unstyled raw buttons (Phase 2 issues 1-2).
- Evidence (durable refs):
  - `/home/matt/Development/helio/.concertino/runs/HEL-1863/evidence/.concertino/scratch/HEL-1863/eval/owner-desktop-1440.png`
  - `.../eval/owner-desktop-1440-light.png`
  - `.../eval/owner-bind-picker.png`
  - `.../eval/owner-after-rebind.png`
  - `.../eval/owner-phone-390-light.png` (the unstyled action buttons)
  - `.../eval/owner-phone-390-light-confirm.png` (the hand-rolled confirm)
  - `.../eval/owner-768-dark-b.png`
  - `.../eval/share-phone-390-light.png`
  - `.../eval/share-1100-dark.png`
  - All are under `/home/matt/Development/helio/.concertino/runs/HEL-1863/evidence/.concertino/scratch/HEL-1863/eval/`.

### Overall: FAIL

### Change Requests
1. `frontend/src/features/panels/ui/removed/RemovedPanelStackItem.tsx`: make the phone actions use the shared
   primitives and the touch floor.
   - Replace the hand-rolled Confirm/Cancel pair with `ConfirmInline` (`shared/ui/ConfirmInline.tsx`). Use
     `onConfirm` to dispatch `deletePanel` and `onCancel` to clear `confirming`, with a per-panel `confirmAriaLabel`
     such as `Delete ${panel.title}`.
   - Give "Delete panel" and "Bind to another Output" a styled button recipe the stack already uses. Add a
     `.mobile-panel-stack__removed-actions` CSS rule: flex, `gap: var(--space-*)`, `--text-*` font size, padding from
     `--space-*`. Each button needs the §3 `::after` 44 px hit expander under
     `@media (max-width: 768px), (pointer: coarse)`, with a gap that tiles the expanders.
   - Add a jest assertion with `expectTapExpander()` (or the existing tap-target guard) for those buttons, and a
     test that phone Delete -> Confirm dispatches the delete.
2. `backend/src/test/scala/com/helio/api/routes/dashboards/PanelOutputStandingRoutesSpec.scala` ("a panel write
   carrying outputAccess"): add the create and batch-update cases the spec scenario and design D3 require.
   - Send a `POST /api/panels` body with `"outputAccess":"removed"` and a batch update carrying it on a live panel.
   - Assert 2xx, `panelRowsMentioning("outputAccess") shouldBe 0`, and that the next list shows no marker while the
     creator is live.

### Non-blocking Suggestions
- Remove or style the dead `panel-grid-card--removed` modifier (`RemovedPanelCard.tsx`).
- `DashboardChangesRepository.scala`, class doc: "the inner join to `outputs` only drops a panel bound to a deleted
  Output" is now stale. It also drops a non-live Output via the HEL-1863 predicate, which adds two EXISTS probes. Update
  that sentence.
- `PublicPanelListResolver.scala`: `def isRemoved` and the extra closing `}` sit unindented inside the new
  `liveOutputIds(...).flatMap { live =>` block. Indent them for readability.
- `AskAccessStandingSpec.scala:21` passes `null` for `pipelineService`. A small stub, or a comment saying the
  dashboard-scope path never touches it, would be safer.
- `evidence/green-and-mutations.txt` says the three specs hold 12 tests, but the mutation lines say "of 11". Make the
  counts consistent.
- For the skeptic (judgment, not graded here):
  - the lock icon on the share view's generic "Unavailable" may hint at access;
  - the removed EmptyState sits low in a tall desktop card;
  - there is no phone Rename (Phase 1 issue 2).
- Disclosed deviations:
  - (1) The red frontend evidence exists only as `.txt` inside the implementation commit. That is allowed by C12, and
    the described failures are consistent with the tests.
  - (2) Playwright never ran red. I accept this because backend and jest reds cover the behavior.
  - (6) The heredoc edit is process only and had no code impact.
- Out of scope, pre-existing: a title rename staged for auto-save and then a "Swap output" before saving shows the old
  title after the swap's `fetchPanels` refetch. That happens for any panel, not just removed ones.
