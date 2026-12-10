# Opaque `--app-bg` / `--panel-surface` painters over the canvas (task 3.3)

Recorded from the tree at the HEL-2030 cycle-2 commit. Command (from `frontend/src`):

```
grep -rnE "background(-color)?:\s*var\(--(app-bg|panel-surface)[,)]" --include=*.css .
```

Mechanism: `--canvas-fill-layer` / `--canvas-fill-size` (defined in `app/App.canvas.css`) are laid over the fill as
`background-image` / `background-size`. Dots and Grain define it; Plain and Tonal leave it unset (`none`/`auto`). The
guard is `frontend/src/app/App.canvas.test.ts`, which re-greps every stylesheet and fails if a painter is neither
layered nor on its exclusion list, and which fails (verified by mutation) when a layered site loses its layer.

| Site | Painter | Dots / Grain | Tonal |
| --- | --- | --- | --- |
| `features/audit/ui/AuditEventTable.css:44` | sticky `th` of the Settings audit table | layered | flat (see below) |
| `features/connectors/ui/ConnectorsPage.css:175` | overflow-pinned actions column | layered | flat |
| `features/settings/ui/ApiTokensSection.css:199` | overflow-pinned actions column | layered | flat |
| `features/pipelines/ui/spine/PipelineSpine.layout.css:245` | step number badge | layered | flat |
| `features/pipelines/ui/spine/PipelineSpine.rowMenu.css:195` | row menu chip | layered | flat |
| `shared/ui/DataGrid.frame.css:213` | pinned body cell base (`--panel-surface`) | layered | flat |
| `features/panels/ui/renderers/TableRenderer.css` (6 rules: tone success / warning / error, each as a row rule and a cell rule, pinned cells) | wash gradient over `--panel-surface` | **layered now** (fill layer between the wash and the colour) | flat |
| `app/shell/AppRail.css:12` | the rail | excluded: outside `.app-content`, the canvas style does not paint there | |
| `landing/landing.nav.css:67`, `features/auth/ui/auth.css:8` | landing nav, sign-in screen | excluded: no canvas style | |
| `theme/theme.base.css:22` | the body's canvas colour | excluded: it is the base the layers sit on | |
| `features/settings/ui/CanvasStylePicker.css:49` | swatch tile base | excluded: the tile paints the option itself over its base | |
| `features/panels/ui/grid/PanelGrid.layout.css:91,105,112` | edit/drag/resize card (`--panel-surface` = a card surface) and the `--panel-surface` definition | excluded: a card, not the canvas | |

Also now cleared under a user-chosen dashboard background (`.app-shell[style*="--dashboard-background-override"]`),
where the canvas paints nothing, so no layer is laid there either (cycle 1 laid grain regardless).

## Tonal: an owner-accepted known gap

Owner ruling 2026-12-09 (ticket.md, Owner Rulings): the tonal canvas residual is accepted. Flat sticky and pinned fills on
the tonal gradient may be about 1-2% off in light (less in dark); ship it as a known gap, call it out in the PR, file a
follow-up. No `background-attachment: fixed`, and no change to the gradient. No tonal code change is made.

Why it cannot be closed by a constant: Tonal is a vertical gradient over the visible area, so the colour behind an opaque
surface depends on where that surface sits on screen, which CSS cannot know. Measured on the running app (headless
Chromium, Settings audit table, `canvas=tonal` saved through the preferences route; pixels read from a screenshot,
header cell vs the canvas beside it):

| Fill | Header at y=247 (420px-tall window) | Header at y=727 (900px-tall window) |
| --- | --- | --- |
| flat `--app-bg` (what Tonal has, unchanged) | light: 244,242,237 vs canvas 246,244,240 (2-3 levels) | light: exact (canvas 244,242,237) |
| gradient's top stop over `--app-bg` (tried, rejected) | light: 251,248,245 vs 246,244,240 (5 levels, wrong way) | not measured |
| gradient's 35% value over `--app-bg` (tried, rejected) | light: 248,246,242 vs 246,244,240 (2 levels) | light: 248,246,242 vs 244,242,237 (4-5 levels, wrong way) |

Dark, the same positions: flat 15,14,13 vs 17,16,15 (2 levels) at y=247, exact at y=727; the 35% fill gave 19,18,17 vs
17,16,15 and 19,18,17 vs 15,14,13. The evaluator's own reading (header 244,242,237 vs canvas 248,246,242) is the same effect
nearer the top. A constant tint only moves the error between positions, so Tonal keeps the flat `--app-bg`. Exact
alternatives, not taken (owner ruling): `background-attachment: fixed` on the gradient and every such surface (takes the
app's scroll container off the compositor and does not hold inside the panel grid's transformed cards), or shortening the
gradient to a top band (changes how the option looks). Follow-up to file: revisit Tonal's fill with one of those.

Dots and Grain are not affected by this gap. Both are position independent, so a fill that repeats them leaves no flat hole. Grain is a noise tile and matches the canvas for practical purposes. Dots are close but not identical: a sticky header's dot pattern starts at the cell's own corner, so it can sit slightly off the page's dot grid. That is a small phase offset of 1px dots, not a hole.
