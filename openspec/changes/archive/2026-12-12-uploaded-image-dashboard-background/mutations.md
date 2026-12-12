# Mutations (HEL-2083)

Each mutation was applied to the implementation, the named spec files run in full, the result recorded, and the mutation
reverted (`grep MUTATION-` over `backend/src` and `frontend/src` finds no leftover).

| # | Mutation | Run | Result |
| --- | --- | --- | --- |
| M1 | `DashboardWrites.applyUpdate`: guard call replaced by `Right(())` | `ApiRoutesDashboardImageCanvasSpec`, `DashboardImageCanvasRestoreSpec` | RED: "refuse a foreign and a missing upload", "refuse an editor's own upload...", and the rollback/undo test failed |
| M2 | `DashboardService.duplicate`: guard call replaced by `Right(())` | same run | RED: "duplicate keeps an owned image and is refused over a seeded foreign canvas" failed |
| M3 | `DashboardSnapshotImport.importSnapshot`: guard call replaced by `Right(())` | same run | RED: "import: own upload round-trips, a foreign upload is 400..." failed |

M1-M3 were applied together in one run (5 failures, one per row above, all distinct tests); the guard tests that must
stay green on a pass-through (own upload stored, invalid fit/URL `400`, viewer `403`, "succeed for an owner's upload") did.

| # | Mutation | Run | Result |
| --- | --- | --- | --- |
| M4 | D3: `PublicDashboardBackground` delegates to `DashboardCanvas.encode` and `Image`'s encode gains an extra key `leak` | `DashboardBackgroundSeamSpec` | RED: "be exactly {color, gridColor, canvas?} ... (image)" failed on the exact canvas key set; flat, gradient, texture, none stayed green |
| M5 | `resolveImagePaint` returns `scrim: false` | `dashboardCanvasImage.test.ts` (jest) and `hel2083-image-readability.spec.ts` ("white image, dark theme, 1280px") | RED in both: jest 2 failed, 8 passed; e2e failed at `data-dashboard-scrim` |

Note on M5: the e2e failed at the earlier `data-dashboard-scrim` attribute assertion, before it reached the pixel
composite check, so M5 alone did not prove the pixel assertion. M6 does (cycle 2).

| # | Mutation | Run | Result |
| --- | --- | --- | --- |
| M6 | `App.dashboardCanvas.css`: the card scrim fill rule is scoped away from image canvases (`[data-dashboard-scrim]:not([data-dashboard-canvas="image"])`, both selectors); `data-dashboard-scrim` stays set | `hel2083-image-readability.spec.ts`, "white image, dark theme, 1280px" | RED at the pixel check: `scrim composite`, `Expected: <= 4, Received: 195.16` (the attribute assertion before it passed) |
| M7 | the plate selector loses `:not(.panel-grid-card .ui-empty-state)` | `hel2083-image-plates.spec.ts`, "an in-panel empty state on an image dashboard gets no plate" | RED: `the plate's --space-3 padding is not applied inside a panel`, expected not `12px` |

| M8 | the `.cross-filter-indicator` plate rule's selector is broken | `hel2083-image-tinted-rows.spec.ts`, "black image, light, 1280" and "white image, dark, 1280" | RED: `cross-filter indicator: opaque base plus tint`, expected <= 45, received 232 and 235 (the row pixel was the image) |
| M9 | the `.panel-list > .status-message--error` plate rule's selector is broken | same two cases | RED: `panel-list error state: opaque base plus tint`, expected <= 45, received 234 and 234 |

M8 and M9 also reproduce the skeptic's finding: without the rules the row's pixel is the image, so the theme text sits on
it (dark theme over white: pixel `[250,237,227]`).

Both reverted (`grep MUTATION-` over `frontend/src` and `backend/src` finds nothing but the four unrelated pre-existing
`MUTATION-FAILABLE` test comments).
