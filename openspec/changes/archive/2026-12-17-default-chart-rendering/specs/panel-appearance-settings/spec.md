## MODIFIED Requirements

### Requirement: Panel appearance chart merges partially
A payload `appearance.chart` object MUST merge over the panel's stored `chart` field-by-field, or — when the panel
has no stored `chart` — over `ChartAppearance.Default` **with `chartType` absent and `legend` absent**, so a chart patch
never stores a `chartType` or a `legend` the payload did not provide. A payload chart carrying only a subset of
`seriesColors`/`legend`/`tooltip`/`axisLabels`/`chartType` MUST be accepted and MUST leave every unlisted chart field
at its stored (or default) value. Each provided chart field replaces the stored field's value wholesale (no merge
inside `legend`/`tooltip`/`axisLabels` themselves). A `legend: null` in a chart patch MUST clear the stored legend to
absent, so the panel uses the automatic legend.

#### Scenario: Partial chart payload sets only the provided field
- **GIVEN** an existing chart panel with a stored `chart` carrying non-default `seriesColors`,
  `legend`, `tooltip`, and `axisLabels`
- **WHEN** a client PATCHes the panel with `{"appearance": {"chart": {"chartType": "bar"}}}`
- **THEN** the request returns 200 (not 400)
- **AND** the panel's stored `chart.chartType` becomes `"bar"`
- **AND** `seriesColors`, `legend`, `tooltip`, and `axisLabels` remain at their stored values

#### Scenario: Partial chart payload on a panel with no stored chart merges over the chart default
- **GIVEN** an existing panel with no stored `appearance.chart`
- **WHEN** a client PATCHes the panel with `{"appearance": {"chart": {"chartType": "pie"}}}`
- **THEN** the panel's stored `chart` becomes `ChartAppearance.Default` with `chartType` overridden
  to `"pie"` and no `legend`

#### Scenario: A chart patch without chartType on a chartless panel stores no chartType
- **GIVEN** an output panel with no stored `appearance.chart`, bound to a chart Output whose `config.chartType` is
  `"bar"`
- **WHEN** a client PATCHes the panel with `{"appearance": {"chart": {"legend": {"show": false, "position": "top"}}}}`
- **THEN** the panel's stored `chart` carries the patched `legend` and the default `seriesColors`/`tooltip`/
  `axisLabels`, with `chartType` absent
- **AND** the panel still renders as a bar chart (the Output's type), not line

#### Scenario: Explicit null on chartType within a chart patch clears it (does not reset to the line default)
- **GIVEN** an existing chart panel whose stored `chart.chartType` is `"bar"`
- **WHEN** a client PATCHes the panel with `{"appearance": {"chart": {"chartType": null}}}`
- **THEN** the panel's stored `chart.chartType` becomes absent (`None`), so the panel renders
  the bound Output's `config.chartType` (else line) — **not** reset to `ChartAppearance.Default.chartType`
  (`"line"`), which is the one field-level exception to the general "null resets to Default" rule

#### Scenario: Explicit null on legend returns the panel to the automatic legend
- **GIVEN** an existing chart panel whose stored `chart.legend` is `{"show": true, "position": "top"}`
- **WHEN** a client PATCHes the panel with `{"appearance": {"chart": {"legend": null}}}`
- **THEN** the panel's stored `chart` has no `legend`
- **AND** a single-series chart on that panel renders no legend

## ADDED Requirements

### Requirement: A stored chart appearance's legend is optional
`legend` SHALL be optional in a stored and in a requested chart appearance. No write path (panel create, PATCH, batch
update, duplicate, export/import, patch sets, proposals, helio-mcp tools) SHALL store a `legend` that its caller did not
send. A stored chart appearance that already has a `legend` SHALL be read, rendered and round-tripped unchanged; there
is no data migration.

#### Scenario: Creating a panel with a partial chart stores no legend
- **WHEN** a client creates a panel (single or batch create) whose `appearance.chart` carries `seriesColors`, `tooltip`,
  `axisLabels` and `chartType` and no `legend`
- **THEN** the stored chart has no `legend`

#### Scenario: Undoing an edit that added a legend removes it
- **GIVEN** a panel whose stored chart has no `legend`
- **WHEN** a patch set that sets its `legend` is applied and then undone (or rolled back)
- **THEN** the stored chart has no `legend` again

#### Scenario: helio-mcp sends no legend it was not given
- **WHEN** an agent calls helio-mcp's `update_panel_appearance`, `place_outputs` or `create_content_panel` with a chart appearance that has no legend
- **THEN** the request helio-mcp sends to the API carries no `legend`

#### Scenario: An existing stored legend is kept
- **GIVEN** a panel whose stored chart has `"legend": {"show": true, "position": "top"}`
- **WHEN** its background is patched, or its dashboard is duplicated or exported and imported
- **THEN** the stored legend is unchanged
