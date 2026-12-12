## Evaluation Report — Cycle 1 (evaluation-1.md)

Reviewed HEAD `fb9ca6a736077d177977bfd8165a5e5a2ccdd790` against live base `a2eb694eabe5aae34a005e36ad8c80ccac61ef34`
(two commits: bc9a8fdaa red tests, fb9ca6a73 implementation).

### Fresh gate evidence (run by the evaluator, not taken from the executor)

| Gate | Result |
| --- | --- |
| `npm run lint` | green (zero warnings) |
| `npm run format:check` | green |
| `npm run typecheck` | green |
| `npm test` (root + frontend, lane DB, 3 workers) | 130 root suites / 1339 tests, 1176 frontend suites / 11992 tests, all green |
| `npm --prefix frontend run build` | green |
| `nice -n 19 sbt -J-Xmx3g testFull`, ALL six shards (`HELIO_TEST_SHARD_COUNT=6`, index 0..5) | 2208 + 2076 + 1916 + 2031 + 2764 + 1973 = 12968 tests, 0 failed, every shard "All tests passed" (the full backend suite, not only the dashboards shard the executor ran). The HEL-2083 specs ran in shards 0, 2, 3 and 4. |
| e2e `hel2083-image-background` + `hel2083-image-readability` (2 workers, lane DB, port 7515) | 10/10 passed |
| e2e `hel2029-*` + `hel1572-appearance*` regression (2 workers) | 101/101 passed |

### Live probes against the running app (port 7515, lane DB; my two throwaway users were deleted by exact id afterwards)

- Owner PATCH: a foreign upload and a missing upload both return `400` with the same fixed message. An upper-case id returns `400 canvas.uploadId must be ...`, an extra key returns `400 canvas.url is not a known field`, and the owner's own upload returns `200`.
- Editor grantee: its own upload is the fixed `400`. Re-sending the owner's stored upload with a different fit returns `200`.
- Cross-account import of an image-background export is the fixed `400`. Same-account duplicate (`201`, canvas copied exactly) and import (`201`) both work.
- The anonymous public `GET /api/dashboards/:id/panels` returns `dashboardBackground.canvas` with exactly `{fit, kind, uploadId}`.
- In the browser, the share-token viewer at 390 px in dark theme paints the image through `/api/uploads/image/:id`, with `data-dashboard-scrim` set. A card that straddles a black/white boundary stays readable.
- The editor's Image kind, upload preview and Cover / Contain control work. A Contain preview followed by Escape restores Cover, so cancel keeps the canvas.
- No unexpected console errors. The only errors were the two `400`s I triggered on purpose.

### Phase 1: Spec Review — FAIL

- AC1, AC2, AC4, AC5 and AC6 are met and proven: enumeration in `round-trips.md`, tests per row, and mutations M1-M4 are recorded. I re-checked the writer enumeration with grep. Every appearance write goes through `DashboardWrites.applyUpdate` (PATCH, patch-set forward, rollback, undo) or through `duplicate` / `importSnapshot`. `AutoLayoutService.writeFields` writes `appearance = None`, and `create` / `insertNew` always use the default. C19 is honored: the guard keys on `existing.ownerId` / `source.ownerId` / the importer.
- AC3 is met for cards: the composite pixel and the body, muted and tone text pass 4.5:1 at 1280 and 390 px, in both themes, over a black and a white image. I re-ran this.
- **Issue 1 (tasks marked done that were not done).** Task 4.2 is ticked, but the pinned-cell band was not measured. design.md D5 says it "is measured over a light and a dark image and recorded", and nothing is recorded there. The task's own mutation ("removing the image scrim rule turns it red") was not done in that form either: M5 mutated the resolver and failed at the attribute assertion first (mutations.md says so).
- **Issue 2 (D5 out-of-panel measurement incomplete).** D5 and task 3.3 require that e2e measure the out-of-panel text "over both hosts ... at 1280 and 390 px over a black and a white image in both themes". `hel2083-image-readability.spec.ts` measures only the APP host's `.ui-empty-state`. The phone `.dashboard-refresh-line` and `.dashboard-chip-row` plates (listed in round-trips.md, visible in `white-dark-390.png`) are never measured. The share host's `.public-dashboard-canvas .ui-empty-state` plate is never rendered or measured. The driver requirement on plate consistency across both hosts therefore has no evidence for the share host.
- No scope creep. The thunk change that surfaces server `400` text is in scope (D6 "A failed save shows the `400` message"), and it falls back to the old copy.

### Phase 2: Code Review — FAIL (minor, mechanical)

- `CONTRIBUTING.md` file-size budgets hold: `DashboardAppearanceEditor.tsx` is 369 lines, `dashboardCanvas.ts` 279 and `App.dashboardCanvas.css` 251. No new file is over about 400 lines.
- Security is sound: strict decode, a canonical-UUID check on both the server and the client, and a fail-closed resolver with a hostile-id unit test. The allow-list public encoder is mutation-proven (M4). The fixed message is not an existence oracle, and a viewer gets `403` before the guard runs.
- **Issue 3 (stale doc).** `backend/src/main/scala/com/helio/domain/model/DashboardCanvas.scala:8-9` still says "A sealed trait of two kinds: a soft gradient ... and a subtle texture". There are three kinds now. The executor already knew about this and did not fix it.
- **Issue 4 (path coverage gap).** `backend/src/test/scala/com/helio/services/patchsets/DashboardCanvasPathsSpec.scala:25-26`: the `cases` list covers gradient, texture and none, but not image. That spec is the HEL-2029 D2 proof that the undo inverse, apply rollback, the undo conflict-check equality, the target fingerprint and the preview projection keep the canvas exactly. The image kind is the one new case those paths must carry. The executor already knew about this and did not fix it.
- Non-blocking: `App.dashboardCanvas.css:236-243` uses the selector `[data-dashboard-canvas="image"] .ui-empty-state`. That matches every `.ui-empty-state` inside `.app-shell`, including in-panel empty states (`RemovedPanelState`, `GroupRenderer`), not only the canvas-level ones round-trips.md lists. See the suggestions.
- Non-blocking: the string `"Upload failed. Please choose a different image."` is duplicated from `features/panels/ui/editors/ImageEditor.tsx:77`. The CSS was appended with `cat >>`, which deviates from C2's process but leaves no defect in the result.

### Phase 3: UI Review — PASS (objective checks)

- Happy path (upload, cover/contain, reload), share-token view, editor-grantee copy, cancel restoring the canvas, keyboard focus on the fit radios, and no console errors: all verified live and in e2e.
- Breakpoints 1280 and 390 render without breakage (live and in the evidence screenshots). Subjective visual-cohesion calls belong to the skeptic: the dark full-width chip-row plate band over a white image at 390 px, and the pinned-header band.
- The anonymous public BROWSER view of `/dashboards/:id/panels` shows the "This link isn't available" page without a token. That is the share viewer's existing behaviour, not a regression. The anonymous caller is proven at the API and seam level.
- Evidence screenshots exist: 19 files in the worktree's `e2e-evidence/HEL-2083/`. My own are in `/home/matt/Development/helio/.concertino/scratch/HEL-2083/eval-*.png`. They are supporting material only, and no verdict rests on them.

### Overall: FAIL

### Change Requests

1. **Record the pinned-cell band (task 4.2 / D5).** In `e2e/hel2083-image-readability.spec.ts`, over the black and white images in both themes, sample a pinned table body cell and the scrimmed card pixel beside it, and log or assert the delta. Record the measured numbers in design.md D5. Do this, or untick 4.2 and say why it is not done.
2. **Measure every out-of-panel plate in both hosts (D5, task 3.3).** At 390 px, assert that `.dashboard-refresh-line` and `.dashboard-chip-row` each paint the theme `--app-bg` plate and that their text meets 4.5:1 against it, for both images and both themes. Add a share-view case: an empty shared dashboard with an image canvas, `.public-dashboard-canvas .ui-empty-state` measured the same way at 1280 and 390 px.
3. **Prove the pixel check, not the attribute.** Add a mutation that keeps `data-dashboard-scrim` set but stops the scrim from painting on image cards (for example, scope the scrim fill rule away from `[data-dashboard-canvas="image"]`). Show that the "scrim composite" assertion goes red, and record it in `mutations.md`.
4. **Fix the stale doc.** `DashboardCanvas.scala:8-9`: "two kinds" becomes three, naming the image kind.
5. **Extend `DashboardCanvasPathsSpec`** (`cases` at :25-26) with an `"image" -> Some(DashboardCanvas.Image(<uuid>, "contain"))` case, so the undo inverse, rollback, conflict-check, fingerprint and preview paths are pinned for the image kind.

### Non-blocking Suggestions

- Scope the plate selector to canvas-level elements, for example `.app-content > ... .ui-empty-state` or `:not(.panel-grid-card .ui-empty-state)`. That keeps an in-panel empty state on an image dashboard from gaining a second opaque plate and padding inside its scrimmed card.
- Reuse one upload-error constant shared with `ImageEditor.tsx`.
