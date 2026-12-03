## MODIFIED Requirements

### Requirement: place_outputs and create_content_panel MCP tools
The MCP server SHALL expose `place_outputs(dashboardId, [{outputId, title?, w?, h?, appearance?}])`, replacing
`create_panel`/`create_panels`/`bind_panel`/`create_bound_panel`, and `create_content_panel` for
non-Output (text/markdown/image/divider/form) panels. A `place_outputs` item's `appearance` SHALL have the same shape
as `update_panel_appearance`'s and SHALL be sent with that item in the single `POST /api/panels/batch` request, so the
created panel carries it with no follow-up appearance call. The tool SHALL NOT set the placement's chart type
unless the caller's `appearance.chart.chartType` supplies it, so an omitted chart type keeps the Output's chart type. `create_content_panel` with `type: "form"` SHALL create a form panel
through `POST /api/panels`; the form binding is `config.dataSourceId`. An invalid form config SHALL return an error tool result that
names the error class and the backend's HTTP status (400 for an invalid config, 404 for an unknown or unowned source)
and carries the backend's reason, and SHALL create no panel.

#### Scenario: Agent places multiple Outputs on a dashboard in one call
- **WHEN** an agent calls `place_outputs` with a `dashboardId` and an array of `{outputId}` entries
- **THEN** the tool creates one placement per entry and returns the created panels

#### Scenario: Placement carries its appearance in the same call
- **WHEN** an agent calls `place_outputs` with an item carrying `appearance`
- **THEN** the tool sends one batch request whose item carries that appearance, makes no follow-up appearance call,
  and the returned panel carries the appearance

#### Scenario: Placement appearance never invents a chart type
- **WHEN** an agent places an Output whose chart type is `bar` with an `appearance.chart` that has no `chartType`
- **THEN** the created panel stores no chart type of its own and renders with the Output's `bar` chart type

#### Scenario: Items without appearance are unchanged
- **WHEN** an agent calls `place_outputs` with items that carry no `appearance`
- **THEN** the batch request items carry no `appearance` key, exactly as before

#### Scenario: Agent creates a form panel
- **WHEN** an agent calls `create_content_panel` with `type: "form"` and a valid form config bound to a dataset
  source it owns
- **THEN** the tool creates the form panel and returns it

#### Scenario: Invalid form config returns a typed error
- **WHEN** an agent calls `create_content_panel` with `type: "form"` and a config the backend rejects
- **THEN** the tool returns an error result naming the error class and status 400 with the backend's reason, and no
  panel is created

#### Scenario: Form bound to an unknown source
- **WHEN** an agent calls `create_content_panel` with `type: "form"` and a `config.dataSourceId` that does not exist or
  that it does not own
- **THEN** the tool returns an error result naming the error class and status 404, and no panel is created
