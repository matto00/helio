# Measurements (HEL-2119)

## 1. Regular-row + disclosure band (D1)

Probe: a temporary, uncommitted Playwright spec (deleted afterwards), HEL-2110's method. A fresh guard user (`newCell`),
pipeline detail loaded through `gotoAndAwaitAppBoot` at 1300x900, then the viewport stepped in place (height 900,
250 ms settle). Per width: `.pipeline-detail-page--mobile` present; `.spine-body[data-live-layout]`; the
`.spine-body__spine` content-box inline size; `getComputedStyle(.spine-row__select).display` (`grid` = compact, `flex` =
regular); whether `.live-output__toggle` has a non-empty box. Steps: 10 px over 1040..1300, 2 px over 1050..1070 and
1240..1272.

| Width range (px) | `data-live-layout` | Content-box width | `.spine-row__select` | Toggle |
| ---------------- | ------------------ | ----------------- | -------------------- | ------ |
| 1040 .. 1064     | `disclosure`       | 217 .. 225        | `grid` (compact)     | yes    |
| 1066 .. 1262     | `disclosure`       | 226 .. 293        | `flex` (regular)     | yes    |
| 1264 .. 1300     | `column`           | 236 .. 246        | `flex`               | no     |

- Regular + disclosure band: **1066..1262 px** (the 2 px steps bracket the edges: compact at 1064, regular at 1066;
  disclosure at 1262, column at 1264). Matches HEL-2110's 1067..1249 at the lower edge; the upper edge is about 13 px
  higher than HEL-2110's coarse sample (1249 -> 1269 step), now bracketed to 1262/1264. Never mobile.
- Content-box width at the edges: 226 (1066), 293 (1262).

## 2. Chosen width

**1160 px, height 900** (content-box 258 px). Margins: 94 px above the compact edge (1066), 102 px below the
three-column switch (1263).

## 3. Findings

The unmutated cell passed in both themes on first run (no pre-existing invisible state at 1160 px, as loaded or open).
Ratios seen (light, `HEL_GUARD_LOG_RATIOS=1`): toggle hover 1.119 (as loaded and open); disclosure pane handle
1.502 (its hairline against the pane). Seeded pipelines have no Output, so the opened Output body is only the
"No Output yet" hint (no controls); the cell's open-state population is the handle and the toggle's expanded state.

## 4. Cost

- Open-pass scope: the first version re-probed all of `main` after opening (131 elements per cell, 37 s per cell, over
  the ~30 s budget, and `main` also exceeded MAX_ELEMENTS_PER_VIEW at 25). Reduced to the Output slot
  (`.spine-body__live-output`, the only subtree that changes on opening), partitioned over that slot: 85 elements per cell.
- Measured locally (lane backend, dev server, 2 workers, both cells in parallel): about 24.4-25.1 s wall per cell
  (single run 25.8 s wall); summed about 50 s. Budget ~30 s per cell: met. A cold first run (fresh `npm ci` / Vite
  compile) measured about 32 s per cell; the ~25 s figure is warm.
- `e2e/shard-weights.tsv` default for an unweighted file: 55 s (`node scripts/e2e-shard.mjs plan` "defaulted"), against
  about 50 s measured summed. The 14-leg plan stays balanced: legs 1,435 s to 1,442 s weighted (spread 7 s); the new
  file lands on leg 4. The next weight regeneration replaces the default.
- The combined run of the three guard parts: 1160 cells 24.7 s / 25.1 s; 1000 cells 23.9 s / 23.8 s.

