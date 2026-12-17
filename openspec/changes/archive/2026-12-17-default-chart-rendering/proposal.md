## Why

A freshly placed chart looks unfinished: a one-entry legend repeats the panel title, a bar chart hides most of its
category labels at the half-width panel size, and a goal line at the top of the axis loses its label. The public landing
page shows real product screenshots, so these defaults are what visitors see.

## What Changes

- A chart with one series and no stored legend setting shows no legend, and the plot takes the freed room. The "vs"
  comparison overlay makes a second series, so it still brings the legend in.
- A bar chart with up to 8 categories shows every category label at the half-width panel size (wrapped to two lines, then
  shortened with an ellipsis; the bar's tooltip carries the full name).
- A reference line's label always has room above the line, at any panel height.
- A guard pins that the plot grows with the panel height (already true on main since HEL-2030).

- Added scope (owner, 2026-12-17): a partial appearance write through the REST API or helio-mcp no longer stores a
  legend nobody sent. `legend` becomes optional in the stored chart appearance; `legend: null` in a patch returns a panel
  to the automatic legend.

Existing stored data is not migrated: a panel whose stored `appearance.chart` contains a legend keeps rendering that legend.

## Capabilities

### New Capabilities

None.

### Modified Capabilities

- `echarts-chart-panel`: default legend visibility, bar category labels, plot height (delta applied by the first archive, 90091ce9e).
- `chart-reference-lines`: room for a reference line's label at the axis maximum (delta applied by the first archive, 90091ce9e).
- `panel-appearance-settings`: a stored chart appearance's legend is optional; partial writes do not invent one.

## Impact

Frontend chart option building (`frontend/src/features/panels/ui`, `frontend/src/theme/appearance.ts`,
`frontend/src/utils/chartAppearance.ts`), plus the stored appearance contract: backend `ChartAppearance` decoding and
merging, `schemas/panels/panel-appearance*.schema.json`, helio-mcp's appearance completion, and the api-contract skill.
No database migration. A release with this change cannot be rolled back to a backend that requires `legend`. Every chart surface (dashboard
grid, phone stack, fullscreen overlay, public viewer, Output editor preview, live Output, history view) goes through
`ChartPanel` -> `buildChartOption`, so all follow.

## Non-goals

- Series colours (HEL-498).
- Migrating stored legends: existing panels keep the legend they store.
- Bar charts with 9 or more categories, and line/scatter category axes: unchanged.
