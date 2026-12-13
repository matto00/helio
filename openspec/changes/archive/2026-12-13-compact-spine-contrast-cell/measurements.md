# Measurements (HEL-2110)

## 1. Compact-spine interval (D1)

Probe: a temporary, uncommitted Playwright spec (`e2e/zz-hel2110-probe.spec.ts`, deleted afterwards). A fresh guard
user (`newCell`: one source, one pipeline, one `limit` step), pipeline detail loaded through `gotoAndAwaitAppBoot` at
1440x900, then the viewport stepped in place (height 900). At each width it recorded: `.pipeline-detail-page--mobile`
present; `.spine-body[data-live-layout]`; the `.spine-body__spine` content-box inline size (`clientWidth` minus
computed `padding-left`/`padding-right`); and the compact signal (`getComputedStyle(.spine-row__select).display`, `grid`
when the compact rule applies, `flex` otherwise). 20 px steps over 769..1429, then 2 px steps over 1049..1069 and
761..777.

| Width range (px) | Shell | `data-live-layout` | Content-box width | `.spine-row__select` display |
| ---------------- | ----- | ------------------ | ----------------- | ---------------------------- |
| <= 767 (768 is the phone shell by CSS) | mobile pipeline | n/a (no `spine-column`) | n/a | `flex` |
| 769 .. 1065 | desktop | `disclosure` | 147 (769) .. 207 (869..1009 plateau) .. 226 (1065) | `grid` (COMPACT) |
| 1067 .. 1249 | desktop | `disclosure` | 226 (1067; flips) .. 288 (1249) | `flex` |
| 1269 .. 1429 | desktop | `column` (three-column) | 237 (1269) .. 282 (1429) | `flex` |

- Phone shell: 767 mobile, 769 desktop (the 2 px step did not sample 768; the existing 768 cells are the phone shell).
- Exactly ONE compact interval: 769..1065 px. The three-column switch is at 1249 -> 1269 (somewhere in 1250..1268),
  far outside it, so the interval is not split. The compact flip is at 1065 (content 226, `grid`) -> 1067 (content 226
  fractional, `flex`): the signal flips where the content-box width crosses 226 px, as the `@container` query
  (`max-width: 226px`) predicts; no mismatch.
- The steps column at 769..808 is 147-152 px wide (clamp floor 180 less 33 of padding and border).

## 2. Chosen width (D1/D2)

**1000 px, height 900**, a new `NARROW_WIDTHS` entry (D2) with routes `["pipeline-detail"]` and `compactSpine: true`.
Margins: 65 px below the upper compact edge (1065), 231 px above the lower edge (769), 249 px below the three-column
switch (1249). 1000 sits on the 207 px plateau (869..1009). The existing 1100 entry is NOT compact (content 241 px), so
D2's "add pipeline-detail to 1100" alternative does not apply: a new width (and, per D4, a new part file) is needed.

## 3. Unselected row

With the seeded single `limit` step the only spine row is selected (`.spine-row:not(.spine-row--selected)` count 0), so
the HEL-2099 hunk (`:not(.spine-row--selected)`) has no target. The compact cell seeds a second step through the API
(compact cell only, so no other view's population changes).

## 4. The Output disclosure toggle (design D6)

The unmutated cell failed in both themes on `button "Output" [live-output__toggle]` (hover, no background, border,
outline or box-shadow change at all): `.live-output__toggle` had no `:hover` rule. It renders only in the "disclosure"
layout (desktop below about 1250 px), so no earlier guard cell measured it (`toggle-red-run.txt`).

Fix (`LiveOutputColumn.css`): under `@media (hover: hover)`, `.live-output__toggle:hover { background:
var(--app-surface-raised) }`, plus `padding: var(--space-1) var(--space-2)` with `margin-inline: calc(-1 *
var(--space-2))` and `border-radius: var(--app-radius-sm)` so the fill has room and the label does not move at rest
(the disclosure section's own `--space-4` side padding absorbs the 8 px overhang). Focus ring and vertical padding are
unchanged. The toggle sits on the page canvas (`--app-bg`), whose DESIGN.md rung is `--app-surface-raised`.
Ratios the guard reports with the fix (`HEL_GUARD_LOG_RATIOS=1`, threshold 1.10):

| Theme | Backdrop family / rung | Toggle hover ratio |
| ----- | ---------------------- | ------------------ |
| light | `--app-bg` / `--app-surface-raised` | 1.119 (table: 1.119) |
| dark  | `--app-bg` / `--app-surface-raised` | 1.187 (table: 1.161) |

The HEL-2099 trigger at the same width: light 1.179, dark 1.122 (table: 1.179 / 1.122). No other failure surfaced in
the cell's own surfaces (chrome, rail, spine, main).

## 5. Cost (task 3.3, D4)

- Measured locally (lane backend, dev server, 2 workers): each cell about 22 s wall (light 22.2 s, dark 22.4 s, run
  in parallel; both 23.0 s); the cells' summed duration is about 44.6 s. The layout-mutation run fails after about 6 s.
- `e2e/shard-weights.tsv`: 244 weighted files, median 48 s, total 15,745 s. The new file defaults to 48 s
  (`node scripts/e2e-shard.mjs plan`: "defaulted"), against about 44.6 s measured, so the median is a fair estimate.
- Leg effect: the 12-leg plan stays balanced, legs between 1,414 s and 1,419 s weighted (spread 5 s); the new file
  lands on leg 4 (23 files) and adds 48 s to the plan total, about 4 s per leg on average. The heaviest existing narrow
  part (1100-768, 161 s) is unchanged. The next weight regeneration replaces the default.
