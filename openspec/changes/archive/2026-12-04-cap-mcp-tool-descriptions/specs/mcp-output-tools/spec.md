## MODIFIED Requirements

### Requirement: compare is documented on every Output config write tool

The optional `config.compare` key SHALL be documented once, in the `get_output_history` description (the tool that
resolves it): its accepted values (`previous_run`, `1d`, `7d`, `30d`, `custom:<ISO-8601 duration>`, or null for none),
what each resolves to, and that the backend rejects anything else with a 400. The descriptions of `add_output`,
`update_output`, `create_pipeline` and `propose_pipeline` SHALL name `compare` and point at `get_output_history` for
it. `place_outputs` SHALL NOT document or accept `compare`. The MCP layer SHALL NOT validate `compare` itself;
`config` remains a pass-through record.

#### Scenario: Write tools document compare

- **WHEN** the registered tool list is read
- **THEN** `get_output_history`'s description lists `previous_run`, `1d`, `7d`, `30d`, `custom:<ISO-8601 duration>`
  and null, and states that anything else is a 400
- **AND** the descriptions of `add_output`, `update_output`, `create_pipeline` and `propose_pipeline` each mention
  `compare` and name `get_output_history`
- **AND** `place_outputs`' description does not mention `compare`

#### Scenario: compare passes through unvalidated

- **WHEN** `add_output` is called with `config: {compare: "7d"}`
- **THEN** the create request body carries `config.compare` equal to `"7d"`, unchanged

### Requirement: Output config write tools document the known-key set and aggregation shapes
The `add_output` description SHALL document the per-kind known Output config keys, the chart `{ groupBy, agg, yField }`
and metric `{ agg }` (with `fieldMapping.value`) or `{ value, agg }` aggregation shapes, and that an unknown key or
malformed aggregation is rejected with 400 naming the key. Every other helio-mcp tool that writes an Output's `config`
(`update_output`, `create_pipeline`, any pipeline-proposal tool that carries Output config, and `apply_patch_set` for
its `output` update edits) SHALL state that unknown keys are rejected with a 400 and point at `add_output`'s
description for the key set and aggregation shapes. No tool description SHALL claim a deep merge of `legend`,
`tooltip`, `seriesColors` or `axisLabels`.

#### Scenario: Tool description lists the keys
- **WHEN** the `add_output` tool's description is read
- **THEN** it lists the per-kind known config keys and both aggregation shapes, and does not mention a legend/tooltip
  deep merge

#### Scenario: Other config-writing tools point at the key set
- **WHEN** the `update_output`, `create_pipeline`, `propose_pipeline`, `analyze_pipeline_proposal`,
  `apply_pipeline_proposal`, `apply_combined_proposal` or `apply_patch_set` description is read
- **THEN** it states that unknown Output config keys are rejected with 400 and names `add_output` as where the
  accepted keys are listed

#### Scenario: apply_patch_set documents Output-edit keys
- **WHEN** the `apply_patch_set` tool's description is read
- **THEN** its `output` edit `patch.config` guidance states unknown keys are rejected with 400 and names
  `add_output` as where the per-kind known config keys are listed

### Requirement: Output config write tools document conditionalFormats
The `add_output` description's known-key list SHALL list `conditionalFormats` among the metric, table and collection
keys. The `update_output` description SHALL document the rule shape: an ordered list of
`{op, value, value2?, tone, label?, column?, target?}` rules where the first matching rule wins; `op` is one of `gt`,
`gte`, `lt`, `lte`, `between`, `eq`, `neq`; `tone` is one of `success`, `warning`, `error`; `column` is required on
table rules and not allowed on metric or collection rules; `target` is `cell` or `row` on table rules only; rules
compare the raw (unformatted) value; and `null` or `[]` clears all rules. `add_output`'s description SHALL point at
`update_output` for the rule shape.

#### Scenario: Tool descriptions list the key
- **WHEN** a client lists tools
- **THEN** `add_output`'s description lists `conditionalFormats` under metric, table and collection

#### Scenario: add_output documents the rule shape
- **WHEN** the `add_output` tool's description is read
- **THEN** it lists `conditionalFormats` and documents the rule shape by naming `update_output` as where the rule
  shape is

#### Scenario: update_output documents the rule shape
- **WHEN** the `update_output` tool's description is read
- **THEN** it names every operator, every tone, the first-match rule, the table-only `column`/`target` fields and how
  to clear the rules

### Requirement: Output-writing tools accept the insight kind

Every helio-mcp tool that takes an Output kind (`add_output`, `add_outputs_from_shape`, `create_pipeline`,
`propose_pipeline`, `analyze_pipeline_proposal`, `apply_pipeline_proposal`, `apply_combined_proposal`) SHALL accept `insight` alongside the
existing kinds, and every helio-mcp kind enum SHALL equal the kind enum of the backend's
`create-pipeline-transactional-output-request` schema. The insight config keys (`preset`, `prompt`, `reads`,
`refresh`, `maxSentences`, `maxChars`, `model`, empty `fieldMapping`, no `compare`/`historyPayloads`) SHALL be listed
in `add_output`'s known-key list and documented in full in `update_output`'s description, with the backend as the sole
validator; `update_output`'s docs SHALL say `reads.outputs` names stored ids of other non-insight Outputs of the same
pipeline and that creating an insight does not render it immediately, and `add_output`'s description SHALL point at
`update_output` for the insight config. The pipeline-creating and proposal tools SHALL say any non-empty
`reads.outputs` is rejected (a new pipeline has no stored Output to read).

#### Scenario: Adding an insight Output
- **WHEN** an agent calls `add_output` with `kind: "insight"` on an existing pipeline node
- **THEN** the input passes schema validation and one `POST /api/pipelines/<id>/outputs` is issued with that kind

#### Scenario: Kind enum drift
- **WHEN** the backend schema's kind enum gains or loses a kind that a helio-mcp enum does not mirror
- **THEN** the drift test fails naming the enum

#### Scenario: place_outputs is kind-agnostic
- **WHEN** an agent places an insight Output with `place_outputs`
- **THEN** the panel batch request carries only that `outputId`, exactly as for any other kind

#### Scenario: Create-time reads rule is documented
- **WHEN** an agent reads the `create_pipeline` or `propose_pipeline` description
- **THEN** it states that a non-empty insight `reads.outputs` is rejected on a brand-new pipeline
