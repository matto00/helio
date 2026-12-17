## MODIFIED Requirements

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

## ADDED Requirements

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
