# HEL-1566: Default chart rendering: drop single-series legends, keep category labels, fill the panel

## Description

Found while capturing real Helio rendering for the landing page (HEL-1562). The marketing pages show genuine screenshots,
so the app's default chart rendering is what visitors see. Defaults that make a freshly placed chart look unfinished
(reproduced with outputs created through helio-mcp `create_pipeline` + `place_outputs`, no appearance overrides, light and dark):

1. Single-series legend: a chart with one series still renders a legend that repeats the panel title and takes space.
2. Hidden category labels: a 5-category bar chart in a half-width panel at 1440x720 shows only every other label.
3. Empty panel space: in a 5-row panel the plot uses roughly the top half.
4. Clipped reference-line label: a line at the value-axis maximum has its label cut off at the top of the plot.

Series colour is out of scope (HEL-498).

## Acceptance criteria

- [ ] AC1 A chart with exactly one series and no explicit `appearance.chart.legend` setting renders no legend. Multi-series charts and explicit legend settings are unchanged.
- [ ] AC2 A category-axis bar chart with up to 8 categories shows every category label at the default half-width panel size: labels wrap, truncate with a tooltip, or rotate instead of being skipped. Covered by a unit test on the built ECharts option.
- [ ] AC3 The plot area grows with the panel height. At 5 grid rows the plot fills the body down to the footer, with no empty band (checked by screenshot in light and dark).
- [ ] AC4 A reference line or band at the value axis maximum shows its full label: the axis gets headroom, or the label is placed inside the plot. Covered by a unit test on the built option.
- [ ] AC6 (added 2026-12-17, owner choice "fix-here-keep-existing", escalation HEL-1566-1797489557884-2cd9a1) A partial
  appearance write (REST create, PATCH, batch update, and every helio-mcp tool that writes a panel appearance) stores no
  `chart.legend` the caller did not send; `legend` is optional in the stored contract (schema, backend decoder, helio-mcp,
  api-contract skill). Existing stored legends stay exactly as they are; there is no data migration.
- [ ] AC5 Existing chart option tests stay green, and the unchanged-path snapshot is updated only for these deliberate changes.

## Premise check (2026-12-16, main d39464a79)

1, 2 and 4 reproduce. 3 was already fixed by HEL-2030 (`tightenGridEdges`); AC3 needs a regression guard only.
