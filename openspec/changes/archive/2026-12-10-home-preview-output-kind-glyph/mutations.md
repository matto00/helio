# HEL-2048 mutation results (each applied to the finished tree, run, reverted)

| # | Mutation | Spec run | Result |
|---|----------|----------|--------|
| a | `PublicPanelListResolver`: `outputKind = None` (revert the resolver change) | PanelListOutputKindSpec, SharedDashboardPanelsSeamSpec, PanelListUndecodableKindSpec | RED: 6 failed (kinds, literal key sets, removed/live, write-ignored, seam shape, control) |
| b | `IconThumbnail`: kind glyph lookup replaced by `ChartColumn` | IconThumbnail.test.tsx | RED: 2 of 4 failed (per-Output-kind glyph and table-vs-metric) |
| c | `isRemoved` requires a decodable kind (decode failure marks removed) | PanelListUndecodableKindSpec | RED: `Some("removed") was not equal to None` |
| d | a second batched statement (`liveOutputIds` then `liveOutputKinds`) | PanelListStatementCountSpec | RED: `2 was not equal to 1` (standing statement), total priv=35 vs pinned 34 |

Statement counts (12 live Output panels, anonymous public viewer, both pools, after warm-up):
- base (dd7ea5b03): app=0 priv=34, standing statement once
- head: app=0 priv=34, standing statement once (the guard passes with the same pins)

Running app (own ports 7480/10387, lane DB helio_hel2048): hel2048 spec 4 passed (1280 and 390 px, light and dark);
`e2e/hel1578-home-changed-dot.spec.ts` 5 passed with a zero-line diff to that file. Screenshots:
`/home/matt/Development/helio/.concertino/runs/HEL-2048/evidence/glyphs-{1280,390}-{light,dark}.png`.
