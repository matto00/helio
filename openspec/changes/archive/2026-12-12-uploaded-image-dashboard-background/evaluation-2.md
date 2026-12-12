## Evaluation Report — Cycle 2 (evaluation-2.md)

Reviewed HEAD `8e88062c709ac43715e49ce0bea22d56a122eae8`. The live base is `a2eb694eabe5aae34a005e36ad8c80ccac61ef34`, and the
cycle-2 delta is `fb9ca6a73..8e88062c7`.

### Fresh gate evidence (all run by the evaluator in this cycle; no pipes or redirects on any test run)

| Gate | Result |
| --- | --- |
| `cd frontend && npm ci`, then `npm run lint`, `npm run format:check` and `npm run typecheck` | all green |
| `npm --prefix frontend run build` | green. The executor did not re-run this; I did. |
| `npm test` (lane DB, 3 workers) | 1339 root tests and 11992 frontend tests, all green |
| `nice -n 19 sbt -J-Xmx3g testFull`, shard 4 of 6 | 2768 tests, 0 failed. This shard holds `DashboardCanvasPathsSpec` and `DashboardBackgroundSeamSpec`. Its count is up by 4 from cycle 1's 2764, which is the new image case running through the spec's 4 path assertions. The only other cycle-2 change in `backend/src/main` is a doc comment. All six shards (12968 tests) were green in cycle 1. |
| e2e (2 workers, lane DB, port 7515): all `hel2083-*`, all `hel2029-*`, plus every spec that touches `.dashboard-refresh-line`, `.dashboard-chip-row` or `.ui-empty-state` (`hel1583-mobile-dashboard`, `hel1583-refresh-line-no-shift`, `hel1646-skeleton-refresh-slot`, `hel1782-viewer-shell`, `hel1786-shared-dashboard-freshness-viewer-phone`, `hel773-top-anchored-mobile-nav-sheet-anchor-and-tap-targets`, `hel813-mobile-touch-target-floor`) | 187 passed, 0 skipped, 0 failed. This includes the full `hel2029-*` set the executor did not re-run after the CSS change, and the refresh-slot specs that guard the new 0-vertical-padding rule. |
| e2e `hel1759-popover-keyboard-focus` | 16 passed, 6 skipped (see below) |

### The executor's "1 of 114 skipped"

The executor's own log shows the skipped test was
`e2e/hel1759-popover-keyboard-focus.spec.ts:125` › "HEL-1759 phone {light,dark} › appearance editor: a failed keyboard
save keeps it open...". The skip is the spec's own `test.skip(vp.name === "phone", PHONE_EDITOR_REASON)`. It has been
there since before this branch, and git log shows no HEL-2083 commit touching the spec. The phone has no appearance editor
trigger (HEL-2029 D7), so the skip is intended. A sibling test asserts that the trigger is hidden. When I ran the whole
spec, 6 phone editor cases were skipped for the same reason.

The desktop variants matter for this PR, because the save-error path changed. They mock a `500 {}` and assert the old
copy "Failed to save dashboard appearance.", and both themes passed. So the `extractErrorMessage` fallback keeps the
HEL-1759 behaviour.

### Cycle-1 change requests, verified

1. **Pinned band.** `e2e/hel2083-image-plates.spec.ts` measures a pinned body cell against the cell beside it, over a black
   and a white image, in both themes, at 1280 and 390 px. It asserts the pinned cell is the theme base (within 3 levels) and
   that the band is within 4 of the scrim's 18% figure. My own run reproduced design.md D5's numbers: black image, light
   theme, 1280 px gave a delta of 43.96 against an expected 43.2, and white image, dark theme, 390 px gave 43.67 against
   42.84. The figures are in the run's `pinned-*.json` files. VERIFIED.
2. **Plates.** At 390 px, the refresh line and chip row each assert an opaque `--app-bg` plate, text contrast of at least
   4.5:1 on the plate (a chip's text is measured against its own surface), and the pixel under the plate. The share view's
   `.ui-empty-state` gets the same checks at 1280 and 390 px, over both images, in both themes. All 16 cases passed in my
   run. VERIFIED.
3. **M6.** This mutation keeps `data-dashboard-scrim` set and scopes the scrim fill away from image canvases. The executor
   recorded it going red at the composite check (`Received: 195.16`). I did not re-apply it, because evaluators never modify
   code. The assertion it targets is the direct pixel-composite check that I re-ran green, and the mutation is shaped to
   pass the attribute assertion. ACCEPTED as recorded.
4. **Doc.** `DashboardCanvas.scala:9-10` now names three kinds. VERIFIED.
5. **`DashboardCanvasPathsSpec` image case.** The case is added and runs green in shard 4, which gained 4 tests.
   VERIFIED.
6. **Plate selector scope.** The selector is now `.ui-empty-state:not(.panel-grid-card .ui-empty-state)`. The test "an
   in-panel empty state on an image dashboard gets no plate" passed: a `GroupRenderer` empty group shows no 12 px padding
   and a transparent background. M7 is recorded as red. VERIFIED.
7. **Refresh-line padding.** `padding: 0 var(--space-3)` keeps the fixed-height slot. `hel1583-refresh-line-no-shift` and
   `hel1646-skeleton-refresh-slot` both passed. VERIFIED.

### Phase 1: Spec Review — PASS

Issues: none. All six acceptance criteria are addressed and proven. Tasks 4.2 and 3.3 now match what was implemented, and
design.md D5 records the measurement. The diff contains no scope creep. The workflow-state constraints are honoured:
C16 holds because the new spec is 228 lines, and C19 is unchanged.

### Phase 2: Code Review — PASS

Issues: none blocking. The cycle-2 delta is test, CSS-scope and doc work. The new e2e spec reuses the `hel2029-*` support
helpers, and it has no dead code or magic numbers beyond the named 18% scrim figure.

### Phase 3: UI Review — PASS

Issues: none. The objective checks are covered by the 187 passing e2e tests and the cycle-1 live probes. The new
`phone-plates-white-dark-390.png` shows the plates rendering without layout breakage. Whether the dark chip-row band and
the pinned-column band over a white image look cohesive is a subjective call, and it stays with the skeptic. The band is
now measured at about 44 of 255 levels, as predicted.

### Overall: PASS

### Non-blocking Suggestions

- Reuse one upload-error constant between `DashboardImageBackgroundEditor.tsx` and `ImageEditor.tsx`. This was carried over
  from cycle 1.
