# echarts-chart-panel Specification

## Purpose
Defines the ECharts-based chart panel: a chart Output (kind `chart`) rendered inside an `output` panel. Covers mounting, resizing, empty states, chart type rendering, and clean disposal.

## Requirements

### Requirement: Chart panel renders a live ECharts instance
The system SHALL mount an ECharts chart inside any `output` panel whose bound Output (`config.outputId`) is of kind `chart`. No panel kind is itself a chart or carries its own data binding; the chart's rows, `fieldMapping` and `aggregation` come from the bound Output (its config and materialized rows), and its chart type is resolved as below. The chart MUST fill the panel card body area not taken by its annotation or truncation footnote. The rendered chart type SHALL be the panel's stored `appearance.chart.chartType` when set, else the Output's `config.chartType` when it is a recognised chart type, else `line`. For `line`, `bar`, `scatter` and `pie`, when the Output's `fieldMapping.xAxis` is unset the first column SHALL be used as the x axis, and when `fieldMapping.yAxis` is unset every numeric column other than the x column SHALL be rendered as a series (a pie takes the first numeric column). `heatmap` and `histogram` do not use this fallback: they render only from their own required mappings (`heatmap`: x, series and y; `histogram`: x). When the Output's config carries an `aggregation` spec (`{ groupBy, agg, yField }`), the Output's own `config.chartType` is not a non-aggregating type, and the resolved chart type is `bar`, `line`, or `pie`, the chart SHALL instead group rows by `groupBy` and render one aggregate mark per group (see `panel-viz-aggregation`), taking precedence over the raw per-row rendering for that render. For `pie`, the aggregate renders as one `{name, value}` slice per group instead of the bar/line categories/values series shape. A non-aggregating resolved chart type (`scatter`, `heatmap`, `histogram`) never applies an `aggregation` spec even if one is present in the Output's config: backend Output-config validation rejects a non-aggregating Output `chartType` with an `aggregation` on write, but a legacy stored combination still renders raw rows, whatever panel-level `appearance.chart.chartType` override it carries, and so does a panel-level override to a non-aggregating type on an aggregating Output.

#### Scenario: Chart panel mounts an ECharts instance
- **WHEN** an `output` panel bound to a `chart` Output is displayed in the grid
- **THEN** an ECharts instance is rendered inside the panel card body

#### Scenario: Chart panel renders the stored chart type
- **WHEN** an `output` panel bound to a `chart` Output has `appearance.chart.chartType` set to a supported type
- **THEN** the ECharts instance renders that chart type (e.g. bar renders a bar chart), regardless of the Output's `config.chartType`

#### Scenario: An unrecognised Output chart type falls back to line
- **WHEN** the panel has no stored `appearance.chart.chartType`
- **THEN** the chart renders the Output's `config.chartType` if it is a recognised chart type, and a line chart otherwise (an unrecognised Output `config.chartType` renders a line chart without error)

#### Scenario: A chart Output with no rows shows a no-data state
- **WHEN** the bound `chart` Output's rows have loaded and there are none
- **THEN** the panel body shows "Not run yet" (with a Run pipeline action where available) when the Output has never been materialized, or "No data available" when it ran and returned zero rows, instead of a chart; an ECharts instance with an empty frame for the resolved chart type (empty category x axis and value y axis; no axes for a pie) is rendered only when loaded rows are narrowed to zero at render time (the client-side cross-filter fallback)

#### Scenario: Chart panel shows a loading state while the Output loads
- **WHEN** the bound Output's metadata or its first page of rows is still loading
- **THEN** the panel body shows the loading skeleton (`aria-label="Loading data"`) instead of a chart

#### Scenario: A chart Output with no yAxis mapping auto-detects numeric series
- **WHEN** the resolved chart type is `line`, `bar`, `scatter` or `pie` (not `heatmap`/`histogram`) and the bound `chart` Output's `fieldMapping` has no `yAxis`
- **THEN** the chart renders every numeric column other than the x column as a series, using the first column as the x axis when `xAxis` is also unset

#### Scenario: Chart fills the panel card body
- **WHEN** a chart panel is rendered
- **THEN** the ECharts canvas fills the full width and the card body height not taken by the annotation or truncation footnote

#### Scenario: No console errors on mount
- **WHEN** a chart panel mounts
- **THEN** no JavaScript errors or warnings are emitted to the console

#### Scenario: No console errors on unmount
- **WHEN** a chart panel is removed from the grid (panel deleted or dashboard changed)
- **THEN** the ECharts instance is disposed cleanly with no console errors

#### Scenario: Aggregation spec takes precedence over per-row field mapping for bar/line/pie
- **WHEN** a bar-chart Output has both `fieldMapping.xAxis`/`yAxis` set AND a valid `aggregation` spec
- **THEN** the chart renders the grouped/aggregated series, not the raw per-row series

#### Scenario: Aggregation spec produces pie slices, not bar/line series data
- **WHEN** a pie chart (resolved chart type `pie`) is bound to an Output with a valid `aggregation` spec
- **THEN** the chart's rendered series is a pie series with one `{name, value}` datum per group,
  reshaped from the same categories/values aggregate bar/line consume

#### Scenario: A non-aggregating chart type ignores an aggregation spec
- **WHEN** a bound Output's config carries an `aggregation` spec and either the chart's resolved type or the Output's own `config.chartType` is `scatter`, `heatmap` or `histogram` (a legacy stored combination, or a panel-level `appearance.chart.chartType` override)
- **THEN** the chart falls back to its non-aggregated raw-row rendering path using `fieldMapping`

### Requirement: Chart panel resizes with the grid panel
The ECharts instance MUST reflow to match the panel card dimensions whenever the panel is resized
on the dashboard grid.

#### Scenario: Chart resizes when panel is resized
- **WHEN** the user drags a chart panel's resize handle to a new size
- **THEN** the ECharts canvas updates its dimensions to fill the new panel size without overflow or blank space

### Requirement: Chart appearance is settable through the dashboard-proposal apply path
`POST /api/dashboards/apply-proposal` SHALL accept, per chart panel, optional `chartType`
(`bar`|`line`|`pie`|`scatter`), `xAxisLabel`, `yAxisLabel` (strings), and `seriesColors` (array of CSS
color strings). When any of these are present, the created panel's `appearance.chart` SHALL be set to
reflect them (defaulting unspecified sub-fields the same way the manual chart-appearance editor does)
so the panel renders with that chart type/axes/colors immediately, without a follow-up manual edit.
Applying a proposal that omits all chart-appearance fields for a chart panel SHALL leave that panel's
appearance at the default (today's behavior: a line chart with unset axis titles).

#### Scenario: Proposal-created bar chart applies with its chart type and axis titles
- **WHEN** a dashboard proposal's chart panel specifies `chartType: "bar"`, `xAxisLabel: "Rating"`,
  `yAxisLabel: "Count"`
- **THEN** the applied panel's `appearance.chart.chartType` is `"bar"` and `axisLabels.x.label`/
  `axisLabels.y.label` are `"Rating"`/`"Count"`

#### Scenario: Proposal-created chart with series colors applies those colors
- **WHEN** a dashboard proposal's chart panel specifies `seriesColors: ["#ff0000", "#00ff00"]`
- **THEN** the applied panel's `appearance.chart.seriesColors` includes those values

#### Scenario: Proposal chart panel with no appearance fields keeps default appearance
- **WHEN** a dashboard proposal's chart panel specifies no `chartType`/axis/`seriesColors` fields
- **THEN** the applied panel's `appearance.chart` is unset (renders as today's default line chart)

#### Scenario: An invalid chartType is rejected before anything is created
- **WHEN** `POST /api/dashboards/apply-proposal` is called with a chart panel's `chartType` set to a
  value outside `bar|line|pie|scatter`
- **THEN** the response is 400 and no dashboard or panel is created

### Requirement: Chart panel applies persisted per-type display options
The chart panel SHALL apply `config.chartOptions` entries for the active chart type
(the stored `appearance.chart.chartType`, else the bound Output's `config.chartType`, else `line`) to the rendered ECharts option via real ECharts
constructs:
- Line: `smooth` → `series.smooth`; `showPoints` → `series.showSymbol`; `areaFill` → `series.areaStyle`.
- Bar: `orientation: "horizontal"` → category/value axis roles swapped; `stacking: "stacked"` →
  `series.stack`; `stacking: "normalized"` → `series.stack` plus per-category percent-share values with a
  0–100 "%" value axis; `barGapPct` → `series.barCategoryGap`.
- Pie: `donutHolePct` → `series.radius: [<hole>%, <outer>%]`; `showPercentLabels` → `series.label` with a
  percentage formatter.
- Scatter: `sizeField` → a third data dimension driving `series.symbolSize`; `colorField` → one series
  per distinct field value with legend entries.

Options stored under other chart types MUST NOT affect the render. Entries absent within the active
type's options fall back to the current defaults. The aggregate render path (bar/line) MUST apply the
same active-type options. Mobile `compact` behavior (HEL-301) is unchanged and applied after options.

#### Scenario: Line options render
- **WHEN** a line chart panel has `chartOptions.line = { smooth: true, showPoints: false, areaFill: true }`
- **THEN** the built ECharts series has `smooth: true`, `showSymbol: false`, and an `areaStyle`

#### Scenario: Horizontal stacked bars render
- **WHEN** a bar chart panel has `chartOptions.bar = { orientation: "horizontal", stacking: "stacked" }`
- **THEN** the category axis is the y-axis and every series carries the same `stack` value

#### Scenario: Normalized stacking renders percent shares
- **WHEN** a bar chart panel has `chartOptions.bar.stacking = "normalized"` with multiple series
- **THEN** each category's rendered values sum to 100 and the value axis is labeled as percentages

#### Scenario: Donut with percentage labels renders
- **WHEN** a pie chart panel has `chartOptions.pie = { donutHolePct: 50, showPercentLabels: true }`
- **THEN** the pie series has a non-zero inner radius and labels including the `{d}` percentage

#### Scenario: Scatter size and color fields render
- **GIVEN** a bound scatter panel with `chartOptions.scatter = { sizeField: "population", colorField: "region" }`
- **WHEN** the chart renders
- **THEN** symbol sizes vary with the size field and one legend/series entry exists per distinct region

#### Scenario: Inactive type's options are ignored
- **WHEN** a line chart panel also has `chartOptions.pie` stored
- **THEN** the rendered line chart is unaffected by the pie entry

### Requirement: Chart panel supports an optional static annotation

Chart panel config SHALL accept an optional `annotation` string. When `annotation` is a non-blank
string, the chart panel SHALL render it as a subtitle/footnote beneath the chart title area (distinct
from the chart's axis titles). When `annotation` is absent, null, empty, or whitespace-only, no
annotation element SHALL be rendered (the chart appears exactly as today). The annotation text SHALL
scale with the panel and wrap or truncate gracefully (clamped with an ellipsis) rather than overflowing
or shrinking the chart canvas out of view.

#### Scenario: Chart panel with an annotation renders a subtitle
- **WHEN** a chart panel has `config.annotation: "Source: Bureau of Labor Statistics"`
- **THEN** the panel renders the chart with a subtitle/footnote showing that text

#### Scenario: Chart panel without an annotation renders none
- **WHEN** a chart panel has no `annotation` (absent, null, empty, or whitespace-only)
- **THEN** the panel renders only the chart with no annotation element

#### Scenario: A long annotation truncates rather than overflowing
- **WHEN** a chart panel's `annotation` is longer than the panel width
- **THEN** the annotation is clamped within the panel body and does not overflow or collapse the chart

### Requirement: Chart panel annotation round-trips through the panel API

The `PATCH /api/panels/:id` endpoint SHALL accept an optional `annotation` field (string or null) on
chart panels and persist it. Absent `annotation` SHALL leave the stored value unchanged; a `null`,
empty, or whitespace-only `annotation` SHALL clear it (stored as SQL `NULL`). A chart panel response's
`config` SHALL include `annotation` when it is set and SHALL omit `annotation` when it is unset,
following the in-repo spray-json `None`-omission convention (fields are absent, not `null`; see
`collection-panel-type`). Because the panel response carries a per-subtype nested `config`, panels of
other types carry no `annotation` field at all. The annotation SHALL be carried through panel
duplication and dashboard export/import.

#### Scenario: PATCH sets an annotation on a chart panel
- **WHEN** a PATCH request is sent with `annotation: "Preliminary data"` on a chart panel
- **THEN** the response `config` includes `annotation: "Preliminary data"`

#### Scenario: PATCH without an annotation leaves it unchanged
- **WHEN** a PATCH request omits the `annotation` field on a chart panel with an existing annotation
- **THEN** the panel's existing `annotation` is preserved in the response `config`

#### Scenario: PATCH with null annotation clears it
- **WHEN** a PATCH request is sent with `annotation: null` on a chart panel that had an annotation
- **THEN** the response `config` omits `annotation`

#### Scenario: A non-chart panel config carries no annotation field
- **WHEN** a panel whose type is not `chart` is retrieved
- **THEN** its `config` contains no `annotation` field

#### Scenario: Duplicating a chart panel copies its annotation
- **WHEN** a chart panel with `annotation: "Fig. 2"` is duplicated
- **THEN** the duplicate's `annotation` is `"Fig. 2"`

### Requirement: Chart panel config editor exposes the annotation field

The Chart panel's config/display editor SHALL offer a control for the `annotation` that lets the user choose
the annotation **source**: fixed text or a bound DataType field, using the shared field-or-literal control
(`BoundOrLiteralField`). In "Fixed text" mode the control is a text input persisting `config.annotation`; in
"Bind to field" mode it is a DataType field dropdown persisting `fieldMapping.annotation`. Selecting one mode
SHALL clear the other side (Fixed text clears `fieldMapping.annotation`; Bind to field clears
`config.annotation` to null). The "Bind to field" mode SHALL be available only when a DataType is bound. The
mode SHALL default to "Fixed text" when `config.annotation` is set, otherwise to "Bind to field" when
`fieldMapping.annotation` is set. Saving SHALL persist the choice via `PATCH /api/panels/:id`; clearing the
control SHALL clear the corresponding stored value.

#### Scenario: Editing a fixed-text annotation persists it

- **WHEN** a user keeps the Annotation control in "Fixed text" mode, types "Source: internal", and saves
- **THEN** `PATCH /api/panels/:id` is called with `config.annotation` set to that text and the panel
  re-renders showing the annotation

#### Scenario: Binding the annotation to a field persists the slot

- **WHEN** a user switches the Annotation control to "Bind to field", selects the "note" column, and saves
- **THEN** `PATCH /api/panels/:id` is called with `fieldMapping.annotation: "note"` and `config.annotation`
  cleared, and the panel re-renders showing the bound value

#### Scenario: Bind-to-field is unavailable without a bound DataType

- **WHEN** a chart panel has no DataType bound and the Annotation control is opened
- **THEN** the "Bind to field" mode is not offered (only fixed text is available)

#### Scenario: Clearing the annotation control clears the stored annotation

- **WHEN** a user empties the annotation control on a chart panel that had a fixed-text annotation and saves
- **THEN** `PATCH /api/panels/:id` clears the annotation and the panel re-renders with no annotation

### Requirement: Chart annotation may be sourced from a bound DataType field

A chart panel's annotation SHALL be sourceable from a bound DataType field as an alternative to static
text. The bound source SHALL be expressed as the reserved `fieldMapping.annotation` slot referencing a
column key of the chart's bound DataType. When `fieldMapping.annotation` is set, the chart SHALL render the
value of that column from the current row snapshot (the first / single row) as the annotation, and the
rendered annotation SHALL update when the underlying data changes. When `fieldMapping.annotation` is absent,
the static `config.annotation` behavior is unchanged. When both are present, the static `config.annotation`
literal SHALL win (mirroring the Metric literal-wins resolution). No new persisted column or chart domain
field is introduced — the bound slot lives in the existing `fieldMapping` object, which is already stored,
round-tripped, and included in the panel query.

#### Scenario: Chart with a bound annotation renders the field value

- **WHEN** a chart panel has `fieldMapping.annotation: "note"`, no static `config.annotation`, and its bound
  DataType's first row has `note = "Preliminary — revised weekly"`
- **THEN** the panel renders the annotation element showing "Preliminary — revised weekly"

#### Scenario: Bound annotation updates when the data changes

- **WHEN** a chart panel's bound annotation column value changes after a new pipeline run and the panel's
  data refreshes
- **THEN** the rendered annotation reflects the new column value without an edit to the panel config

#### Scenario: Static annotation still renders and wins over a bound slot

- **WHEN** a chart panel has both `config.annotation: "Fixed note"` and `fieldMapping.annotation: "note"`
- **THEN** the panel renders "Fixed note"

#### Scenario: A bound annotation column is fetched by the panel query

- **WHEN** a chart panel sets `fieldMapping.annotation` to a column not otherwise mapped to an axis
- **THEN** that column is included in the panel's selected fields so its value is available to render

#### Scenario: Bound annotation round-trips through the panel API

- **WHEN** a PATCH sets `fieldMapping` including `annotation: "note"` on a chart panel, and the panel is
  re-read and duplicated
- **THEN** the stored and duplicated `config.fieldMapping.annotation` is `"note"`

### Requirement: Chart tooltip uses themed shadow, radius, and mono value font
The chart tooltip SHALL apply the app's shadow (`--app-shadow-soft`) and
radius (`--app-radius-md`) tokens, and SHALL render its value text in the
app's monospace font (`--font-mono`), in addition to the already-themed
background/border/base-text-color.

#### Scenario: Tooltip box carries shadow and radius
- **WHEN** a chart panel's tooltip is shown
- **THEN** the tooltip's rendered box carries the app's soft-shadow and
  medium-radius styling

#### Scenario: Tooltip values render in the mono font
- **WHEN** a chart panel's tooltip is shown
- **THEN** the numeric value text uses the app's monospace font family

### Requirement: Multi-series charts show an axis-trigger tooltip
Bar and line charts with more than one series sharing a category x-axis
SHALL show an axis-trigger tooltip listing every series' value at the
hovered x. Bar and line charts with exactly one series, and pie and scatter
charts (which have no shared category axis), SHALL keep an item-trigger
tooltip (unchanged).

#### Scenario: Hovering a shared-x point on a multi-series bar/line chart
- **WHEN** the user hovers a category on a bar or line chart with more than
  one series
- **THEN** the tooltip lists every series' name and formatted value at that
  category

#### Scenario: Pie, scatter, and single-series bar/line charts keep item-trigger tooltips
- **WHEN** the user hovers a pie slice, a scatter point, or a point on a
  bar/line chart with exactly one series
- **THEN** the tooltip shows only that slice's or point's own value, not an
  axis-wide comparison

### Requirement: Tooltip values honor the chart's existing number formatting
Tooltip values SHALL use the same number-formatting convention the chart's
axis labels already use, with no separate unit/label-format system.

#### Scenario: Tooltip value matches axis-label formatting
- **WHEN** a chart tooltip renders a numeric value
- **THEN** that value is formatted identically to how the same number would
  render on the chart's own axis label

### Requirement: Hover emphasis is subtle and respects reduced motion
Series/point hover SHALL show a subtle highlight (series emphasis / point enlarge). When reduced motion is in effect,
the emphasis SHALL apply with no animated transition. "Reduced motion in effect" means the user saved Motion = Off, or saved no motion choice while the OS reports `prefers-reduced-motion: reduce` (appearance-preferences). A saved Full or Subtle choice is not reduced motion, whatever the OS reports.

#### Scenario: Hovering a series or point shows subtle emphasis
- **WHEN** the user hovers a series or a data point
- **THEN** that series/point is visibly, subtly highlighted (e.g. slightly enlarged or brightened) relative to its
  resting state

#### Scenario: Reduced-motion preference suppresses the emphasis transition
- **WHEN** the user's browser reports `prefers-reduced-motion: reduce` and the user saved no motion choice, or the user
  saved Motion = Off
- **THEN** the hover emphasis still applies but with no animated transition

#### Scenario: An explicit Full keeps the emphasis transition
- **WHEN** the user saved Motion = Full and the browser reports `prefers-reduced-motion: reduce`
- **THEN** the hover emphasis animates as for a user without reduced motion

### Requirement: Tooltip, axis-trigger, and hover-emphasis styling re-resolve on theme or accent change
Tooltip and hover-emphasis colors SHALL reflect the live theme (light/dark)
and accent color at all times, without requiring the chart to remount.

#### Scenario: Tooltip colors update after a light/dark toggle
- **WHEN** the user toggles between light and dark theme while a chart panel
  is mounted
- **THEN** the next tooltip shown uses the newly active theme's colors,
  without the chart remounting

#### Scenario: Hover emphasis color updates after an accent change
- **WHEN** the user changes the active accent color while a chart panel is
  mounted, with no theme toggle
- **THEN** the next hover emphasis shown uses the newly active accent color,
  without the chart remounting

### Requirement: A chart panel with no stored chart appearance renders with the default chart appearance
When a chart panel's stored appearance has no `chart` sub-object (absent or cleared), the rendered chart SHALL
apply the default chart appearance so its tooltip, axes, gridlines, fonts, series colors and hover emphasis are themed
exactly as for a panel that stores that default explicitly, in both light and dark themes. Its legend SHALL follow the
automatic legend rule instead of a stored setting. The stored appearance SHALL NOT be modified by rendering. A panel
that does store a `chart` sub-object SHALL render from its stored values unchanged.

#### Scenario: Chart-less panel gets the themed tooltip
- **WHEN** a chart panel with no stored `appearance.chart` is rendered
- **THEN** its tooltip is shown with the app's themed background, border, shadow, radius and mono value font

#### Scenario: Chart-less panel matches an explicitly-defaulted panel
- **WHEN** one chart panel with several series has no stored `appearance.chart` and another identical panel stores the
  default chart appearance explicitly
- **THEN** both render the same chart option (tooltip, axes, gridlines, fonts, legend, series colors, hover
  emphasis) in light theme and in dark theme

#### Scenario: Stored tooltip-disabled appearance still hides the tooltip
- **WHEN** a chart panel stores `appearance.chart` with `tooltip.enabled: false`
- **THEN** the tooltip is not shown

#### Scenario: Rendering does not write appearance
- **WHEN** a chart panel with no stored `appearance.chart` is rendered and the dashboard is reloaded
- **THEN** the panel's stored appearance still has no `chart` sub-object

### Requirement: Chart text with an inherited panel colour resolves to the panel's theme text colour
When a chart panel's `appearance.color` is `"inherit"`, absent, or empty, the rendered chart's axis tick labels, axis
names, legend text and global text style SHALL use the same text colour the panel card's body text resolves to: the
live `--app-text` theme token, on untinted and tinted panels alike. The card's contrast flip is applied defensively
(chart and card share one rule), but it does not trigger for an inherited colour at the current tint strength, so the
token is what renders. This SHALL hold for line, bar, scatter and pie charts in both light and dark themes, and the resolved
colour SHALL measure at least 4.5:1 (WCAG 2.x SC 1.4.3 AA, normal text) against the panel surface it renders on. When
`appearance.color` is an explicit colour value, the chart SHALL use that colour unchanged.

#### Scenario: Default panel in dark theme gets readable axis labels
- **WHEN** a line, bar or scatter chart panel with `appearance.color: "inherit"` renders in dark theme
- **THEN** its axis tick labels, axis names and legend text use the dark theme's `--app-text` colour
- **AND** that colour measures at least 4.5:1 against the rendered panel surface

#### Scenario: Default pie panel legend is themed
- **WHEN** a pie chart panel with `appearance.color: "inherit"` renders in light or dark theme
- **THEN** its legend text uses that theme's `--app-text` colour

#### Scenario: Panel with no stored colour behaves like inherit
- **WHEN** a chart panel's appearance has no `color` value
- **THEN** its chart text resolves exactly as for `appearance.color: "inherit"`

#### Scenario: Tinted panel chart text equals the card text and stays readable
- **WHEN** a chart panel with `appearance.color: "inherit"` has a background tint
- **THEN** the chart text equals the colour the panel card's body text resolves to (currently the `--app-text` token)
- **AND** it measures at least 4.5:1 against the tinted surface (dark `#514611`: 8.19, light `#fdf3be`: 14.94)

#### Scenario: Explicit panel colour is honoured
- **WHEN** a chart panel has `appearance.color` set to an explicit colour such as `"#336699"`
- **THEN** its axis labels, axis names and legend text use `"#336699"`

### Requirement: Pie slice labels use the chart's resolved text colour
A pie chart panel's slice labels SHALL render in the same resolved text colour as the chart's legend: the live `--app-text` theme token when the panel's `appearance.color` is `"inherit"`, absent or empty, and the explicit colour unchanged when one is set. Slice labels SHALL NOT carry a contrasting outline that substitutes for the text colour's own contrast. With an inherited colour, the slice label text SHALL measure at least 4.5:1 (WCAG 2.x SC 1.4.3 AA, normal text) against the panel surface it renders on, in both light and dark themes. Slice label placement and content (including the optional percent formatter) are unchanged.

#### Scenario: Default pie panel slice labels in dark theme
- **WHEN** a pie chart panel with `appearance.color: "inherit"` renders in dark theme
- **THEN** its slice labels use the dark theme's `--app-text` colour
- **AND** that colour measures at least 4.5:1 against the rendered panel surface

#### Scenario: Default pie panel slice labels in light theme
- **WHEN** a pie chart panel with `appearance.color: "inherit"` renders in light theme
- **THEN** its slice labels use the light theme's `--app-text` colour

#### Scenario: Percent labels keep the resolved colour
- **WHEN** a pie chart panel has percent labels enabled
- **THEN** the slice labels show percentages and still use the resolved text colour

#### Scenario: Explicit panel colour applies to slice labels
- **WHEN** a pie chart panel has `appearance.color` set to an explicit colour such as `"#336699"`
- **THEN** its slice labels use `"#336699"`

### Requirement: Value-axis labels never overprint on a short chart

A cartesian chart panel SHALL NOT draw value-axis labels that overlap one another, however short its rendered canvas.
When the canvas is too short for the default number of value-axis ticks, the chart SHALL show fewer labels (at least
the axis minimum and maximum when two labels fit) rather than overprinting them. Category-axis label behaviour (HEL-1512)
is unchanged.

#### Scenario: short canvas shows fewer, non-overlapping labels
- **WHEN** a bar chart renders into a canvas 48px to 100px tall on the desktop grid
- **THEN** no two value-axis labels overlap vertically, at least one value-axis label is drawn, and when two labels fit the axis minimum and maximum are both labelled

#### Scenario: tall canvas is unchanged
- **WHEN** a bar chart renders into a canvas at least 180px tall
- **THEN** its value axis shows the same labels it did before this change

### Requirement: Chart entrance motion uses a token duration and plays once
A chart's entrance animation SHALL run over the standard motion-token duration, set explicitly rather than inherited
from the charting library's default, and SHALL play only when the chart first renders data. A later option or data
change SHALL NOT replay the entrance. Under Motion = Subtle the chart SHALL render without an entrance animation while
keeping its hover-emphasis colour fade; under Off (including OS reduce with no saved choice) it SHALL render with no
animation at all.

#### Scenario: First render animates at the token duration
- **WHEN** a chart panel first renders its data with Motion = Full
- **THEN** its entrance runs over the standard motion duration, not 1000ms

#### Scenario: A data refresh does not replay the entrance
- **WHEN** a mounted chart receives a new option (data refresh or config edit)
- **THEN** the chart updates without replaying its entrance animation

#### Scenario: The entrance is not cut short by an early rebuild
- **WHEN** a new chart's option is rebuilt within its entrance (a theme sync frame or the first size measurement)
- **THEN** the entrance still runs for about the standard motion duration

#### Scenario: Off renders charts statically
- **WHEN** Motion = Off
- **THEN** the chart renders with no entrance animation

### Requirement: A single-series chart without a legend setting shows no legend
A chart with no stored `appearance.chart.legend` that draws at most one series (reference marks not counted, a drawn "vs"
comparison series counted) SHALL render no legend and SHALL NOT reserve room for one. A pie chart SHALL keep its legend, because
it names the slices. A chart that draws several series, and any chart whose stored appearance carries a legend setting
(including one equal to the default), SHALL render its legend as before. Every chart surface SHALL follow the same rule.

#### Scenario: One series, nothing stored
- **WHEN** a line, bar, scatter, histogram or heatmap chart with one series and no stored chart appearance renders in a 5-row panel
- **THEN** no legend is shown and the plot starts at the top inset

#### Scenario: Comparison overlay
- **WHEN** the same line or bar chart draws the "vs" comparison series
- **THEN** the legend is shown with both names and the plot leaves room for it

#### Scenario: Stored legend setting
- **WHEN** a single-series chart's stored appearance carries `legend: {"show": true, "position": "top"}`
- **THEN** the legend is shown

#### Scenario: Several series
- **WHEN** a chart draws two or more series and stores no chart appearance
- **THEN** the legend is shown at the top

### Requirement: A bar chart with up to 8 categories shows every category label
On a bar chart whose category axis has 1 to 8 categories, every category SHALL have a label at the half-width panel size (496 px
canvas, at 4 rows or more), including when the panel stores an x-axis name, a y-axis name (up to half its width is room taken
from the plot) or a legend on the left or right, and when bars are stacked with values of both signs (the value labels are
sized for the positive and the negative total, not their sum). A label that does not fit its bar's slot SHALL wrap onto a second line and, if it still does not fit, be
shortened with an ellipsis; labels SHALL NOT overlap or be cut off by the canvas edge. A single word longer than a line SHALL first
be tried at the compact 10 px size and SHALL be split only when it is longer than a 10 px line too. Where a word is split, the break SHALL be marked with a hyphen (counted in the line limit, between two letters, at least 2 letters before it and 3 on the next line), never left unmarked; a run of digits is shortened with an ellipsis instead and CJK text breaks without a hyphen. The split is decided on a conservative estimate of the plot, so a word that would just fit the real slot MAY still be split, with a hyphen. The tooltip, click selection and cross-filter SHALL
use the full category. Horizontal bars SHALL keep one line per label and cap its width so the plot keeps most of the panel. On
a plot too narrow for 5 characters per label (for example beside a long axis name), on one so close to that width that the chart's 32 px width step cannot tell whether it holds them, and on charts with more than 8 categories, labels MAY be thinned as before.
Resizing a panel SHALL NOT rebuild the chart option on every frame.

#### Scenario: Five endpoints in a half-width panel
- **WHEN** a bar chart with the categories `POST /checkout`, `GET /feed`, `POST /login`, `GET /search`, `PATCH /habits` renders in a half-width panel
- **THEN** all five labels are shown in full, on up to two lines

#### Scenario: Eight long names
- **WHEN** a bar chart with 8 categories whose names do not fit two lines renders in a half-width panel
- **THEN** all 8 labels are shown, shortened with an ellipsis, none overlaps another, and hovering a bar shows the full name

#### Scenario: A stack of opposite signs
- **WHEN** a stacked bar chart with 8 short categories and two series of 1000000 and -1000000 renders in a half-width panel
- **THEN** all 8 labels are shown

#### Scenario: A stored y-axis name
- **WHEN** a bar chart with 8 short categories stores the y-axis name "Response time p95 (ms)" and a hidden legend and renders in a half-width panel
- **THEN** all 8 labels are shown and the name is drawn

#### Scenario: A word longer than a 12 px line
- **WHEN** a bar chart with 8 categories, each one 7-letter word, renders in a 480 px canvas
- **THEN** the labels are drawn at 10 px, each whole on one line, with no mid-word break

#### Scenario: Nine categories
- **WHEN** a bar chart has 9 or more categories
- **THEN** its category axis is built as before

### Requirement: The plot fills the panel at every height
A cartesian chart's plot SHALL grow with the panel height, leaving only its axis labels, names, legend (when shown) and insets between the
plot and the canvas edges.

#### Scenario: Four, five and nine rows
- **WHEN** the same chart renders in panels 4, 5 and 9 rows tall
- **THEN** in each the axis labels end at the canvas bottom inset, and between 5 and 9 rows the plot height grows by the canvas height difference
