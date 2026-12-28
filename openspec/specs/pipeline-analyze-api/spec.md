# pipeline-analyze-api Specification

## Purpose

Provide schema-inference results for every step in a pipeline without running the pipeline.
The analyze endpoint returns the pipeline summary plus an ordered list of steps, where each step
carries its `inputSchema` and `outputSchema` (arrays of `{ name, type }` objects).  The
`sourceSchema` reflects the fields exposed by the bound DataSource.

## OpenAPI Operation

```yaml
paths:
  /api/pipelines/{id}/analyze:
    get:
      summary: Analyze pipeline schema
      operationId: analyzePipeline
      tags: [pipelines]
      parameters:
        - name: id
          in: path
          required: true
          schema:
            type: string
      responses:
        "200":
          description: Pipeline with per-step inferred schemas
          content:
            application/json:
              schema:
                $ref: "../../schemas/pipelines/pipeline-analyze-response.schema.json"
        "404":
          description: Pipeline not found
          content:
            application/json:
              schema:
                type: object
                required: [message]
                properties:
                  message:
                    type: string
        "500":
          description: Internal server error
```

## Requirements

### Requirement: GET /api/pipelines/:id/analyze returns pipeline with per-step schemas
The API SHALL expose `GET /api/pipelines/:id/analyze`. The response SHALL include the pipeline summary fields
(`id`, `name`, `sourceDataSourceName`, `outputDataTypeName`, and the retired `output_data_type_id` field), a `sourceSchema` array, and a
`steps` array. Each step SHALL include its `id`, `position`, `type` (discriminator), `config` (typed object
matching the discriminator), `inputSchema`, and `outputSchema` (CS2c-3a wire shape — `config` is no longer a
stringified JSON blob). Step 0's `inputSchema` SHALL equal `sourceSchema`. Step N's `inputSchema` SHALL equal
step N-1's `outputSchema`. If the pipeline is not found, the response SHALL be 404.

#### Scenario: Empty step list returns pipeline with empty steps and populated sourceSchema
- **WHEN** `GET /api/pipelines/:id/analyze` is called for a pipeline with no steps and a source Output
  with fields `[{name: "a", type: "string"}]`
- **THEN** the response is 200 with `sourceSchema: [{name: "a", type: "string"}]` and `steps: []`

#### Scenario: Select step filters outputSchema to chosen fields
- **WHEN** a pipeline has one select step with `config: {"fields": ["order_id", "amount"]}` and
  sourceSchema `[{name: "order_id", type: "string"}, {name: "amount", type: "number"}, {name: "created_at", type: "string"}]`
- **THEN** that step's `inputSchema` equals the sourceSchema and `outputSchema` is
  `[{name: "order_id", type: "string"}, {name: "amount", type: "number"}]`

#### Scenario: Rename step replaces field names per mappings
- **WHEN** a rename step has `config: {"mappings": [{"from": "order_id", "to": "id"}]}` applied to
  inputSchema `[{name: "order_id", type: "string"}, {name: "amount", type: "number"}]`
- **THEN** the step's `outputSchema` is `[{name: "id", type: "string"}, {name: "amount", type: "number"}]`

#### Scenario: Cast step changes field type using casts map
- **WHEN** a cast step has `config: {"casts": {"amount": "string"}}` applied to
  inputSchema `[{name: "amount", type: "number"}]`
- **THEN** the step's `outputSchema` is `[{name: "amount", type: "string"}]`

#### Scenario: Cast step with multiple fields changes each field type
- **WHEN** a cast step has `config: {"casts": {"qty": "integer", "price": "double"}}` applied to
  inputSchema `[{name: "qty", type: "string"}, {name: "price", type: "string"}]`
- **THEN** the step's `outputSchema` is `[{name: "qty", type: "integer"}, {name: "price", type: "double"}]`

#### Scenario: Filter step is identity
- **WHEN** a filter step is applied to inputSchema `[{name: "x", type: "integer"}]`
- **THEN** the step's `outputSchema` equals `[{name: "x", type: "integer"}]`

#### Scenario: Compute step appends declared output using unified config shape
- **WHEN** a compute step has `config: {"column": "total", "expression": "price * qty", "type": "number"}` applied to
  inputSchema `[{name: "price", type: "number"}, {name: "qty", type: "number"}]`
- **THEN** the step's `outputSchema` is `[{name: "price", type: "number"}, {name: "qty", type: "number"}, {name: "total", type: "number"}]`

#### Scenario: Aggregate step produces groupBy fields plus aggregation aliases
- **WHEN** an aggregate step has `config: {"groupBy": ["region"], "aggColumn": "amount", "aggFunction": "sum", "alias": "total_amount"}`
  applied to inputSchema `[{name: "region", type: "string"}, {name: "amount", type: "number"}]`
- **THEN** the step's `outputSchema` is `[{name: "region", type: "string"}, {name: "total_amount", type: "number"}]`

#### Scenario: Limit step is identity
- **WHEN** a limit step is applied to any inputSchema
- **THEN** the step's `outputSchema` equals the inputSchema

#### Scenario: Sort step is identity
- **WHEN** a sort step is applied to any inputSchema
- **THEN** the step's `outputSchema` equals the inputSchema

#### Scenario: Renamed field cascades to downstream step inputSchema
- **WHEN** step 0 is a rename step that renames `order_id` to `id`, and step 1 is any step
- **THEN** step 1's `inputSchema` contains `id` (not `order_id`)

#### Scenario: Malformed config produces validationError and identity fallback
- **WHEN** a select step has a config that is not valid JSON or is missing the `fields` key
- **THEN** the step's response includes a non-null `validationError` string, and `outputSchema` equals `inputSchema`

#### Scenario: Pipeline not found returns 404
- **WHEN** `GET /api/pipelines/nonexistent-id/analyze` is called
- **THEN** the response is 404

### Requirement: Source schema derived from bound DataSource's registered DataType fields
Analyze SHALL derive a source schema **per root**, from that root's bound DataSource. The response SHALL
carry one source-schema entry per root, keyed by root id. Each entry SHALL name its root's data source
using the field `dataSourceName`, matching the spelling used by `PipelineRootSummaryResponse` on the
pipeline summary's `roots` array. The `source`-prefixed spelling `sourceDataSourceName` SHALL NOT appear
on any per-root response shape.

#### Scenario: A two-root pipeline analyzes both source schemas
- **WHEN** analyze is called on a pipeline with two roots bound to sources with different fields
- **THEN** the response carries a source schema for each root, keyed by that root's id

#### Scenario: Per-root entry names its data source as dataSourceName
- **WHEN** `GET /api/pipelines/:id/analyze` is called for a pipeline whose root is bound to a DataSource
  named `"Orders"`
- **THEN** the serialized JSON response body contains `sourceSchemas[0].dataSourceName` equal to `"Orders"`,
  and contains no `sourceDataSourceName` key

#### Scenario: Source DataType fields populate sourceSchema
- **WHEN** the source DataSource has a registered Output with fields `[{name: "col1", dataType: "string"}]`
- **THEN** `sourceSchema` in the analyze response is `[{name: "col1", type: "string"}]`

#### Scenario: Missing source DataType produces empty sourceSchema
- **WHEN** the source DataSource has no registered Output (no Output with matching sourceId)
- **THEN** `sourceSchema` is `[]` and the response is still 200

### Requirement: JSON Schema and OpenAPI spec for analyze response
A JSON Schema file SHALL be added at `schemas/pipeline-analyze-response.json` describing the analyze response
shape. The OpenAPI spec SHALL include the `GET /api/pipelines/{id}/analyze` operation. `npm run check:schemas`
SHALL pass after the change.

#### Scenario: check:schemas passes with new schema file
- **WHEN** `npm run check:schemas` is executed after adding `pipeline-analyze-response.json`
- **THEN** the command exits with code 0

### Requirement: Analyze response surfaces source-schema drift

The `GET /api/pipelines/:id/analyze` response SHALL include an optional `sourceSchemaDrift` object computed at
analyze time by diffing the current source schema against the pipeline's persisted `last_source_schema`
baseline. The field SHALL be absent when there is no baseline (no successful run yet) or no drift. When
present, it SHALL contain `addedColumns` and `removedColumns` (arrays of `{name, type}`) and
`typeChangedColumns` (array of `{name, previousType, currentType}`). The field SHALL be additive and optional
in `schemas/pipelines/pipeline-analyze-response.schema.json` (not in `required`) so existing consumers are unaffected. A
malformed persisted baseline SHALL be treated as no baseline (no drift reported, no error).

Drift SHALL be computed as the pipeline's OWNER sees it, whoever calls analyze: both the baseline and the current
primary-root source schema it is diffed against SHALL be read in the owner's view, so a grantee (viewer or editor)
with access to the pipeline receives exactly the `sourceSchemaDrift` the owner's analyze returns at the same moment.
This SHALL NOT change any other part of the response, which stays in the caller's own view.

#### Scenario: No baseline yields absent field
- **WHEN** `GET /api/pipelines/:id/analyze` is called for a pipeline that has never run successfully
- **THEN** the 200 response contains no `sourceSchemaDrift` member

#### Scenario: Drift since last successful run is reported
- **WHEN** a pipeline last ran successfully with source schema `[{a, string}, {b, number}]` and the source's
  current schema is `[{a, string}]`
- **THEN** the analyze response includes `sourceSchemaDrift.removedColumns: [{name: "b", type: "number"}]`

#### Scenario: Unchanged schema yields absent field
- **WHEN** a pipeline's current source schema equals its persisted baseline
- **THEN** the 200 response contains no `sourceSchemaDrift` member

#### Scenario: A grantee sees the owner's drift
- **WHEN** a pipeline whose primary root is a source owned by the pipeline's owner last ran successfully with schema
  `[{a, string}, {b, number}]`, that source's schema is now `[{a, string}]`, and an editor or viewer grantee who does
  not own the source calls analyze
- **THEN** the grantee's response includes `sourceSchemaDrift.removedColumns: [{name: "b", type: "number"}]`, equal
  to the owner's analyze response's `sourceSchemaDrift`

#### Scenario: A grantee sees no spurious drift for a source only the owner can see
- **WHEN** a grantee calls analyze on a pipeline whose baseline equals the owner-visible source's current schema
- **THEN** the grantee's response contains no `sourceSchemaDrift` member

### Requirement: Analyze projects a schema per node, including every tail
Analyze SHALL project a schema for every node in every lane across every root. A root-level node's input schema SHALL be its own root's source schema.

#### Scenario: Nodes in both roots' lanes are projected
- **WHEN** analyze is called on a pipeline with a lane under each of two roots
- **THEN** every node in both lanes carries a projected schema derived from its own root's source schema

#### Scenario: Analyze works at a node in a non-first lane
- **WHEN** analyze is requested for a node in the second of two sibling lanes
- **THEN** a schema is projected for that node
- **THEN** no structural-validation error is raised

#### Scenario: Rejoin schema is projected from both lanes
- **WHEN** analyze is requested for a `union` step whose parent lane projects columns `{a, b}` and whose `lane`-kind secondary input's referenced node projects `{a, c}`
- **THEN** the projected schema reflects both inputs per the configured mode, rather than the parent lane alone

#### Scenario: A source-kind secondary input falls back to best-effort projection
- **WHEN** analyze is requested for a `union` step whose `secondaryInput` is `source`-kind and the data source's schema cannot be resolved (empty `dataSourceId`, missing or invisible source, or no inferred schema)
- **THEN** the projected schema is the parent lane's schema unchanged, and no validation error is raised

#### Scenario: A resolved source-kind secondary input is projected
- **WHEN** analyze is requested for a `union` step whose `secondaryInput` is `source`-kind and the data source has an inferred schema `{a, c}` while the parent lane projects `{a, b}`
- **THEN** the projected schema is `{a, b, c}` (the parent lane's fields followed by the source-only fields), on the persisted analyze, node-capabilities, proposal-analyze and transactional-create paths alike

#### Scenario: A pipeline with one tail has two node projections
- **WHEN** `GET /api/pipelines/:id/analyze` is called on a pipeline with a trunk and one tail
  branching from it
- **THEN** the response includes a projected schema for the trunk's final step and a separate
  projected schema for the tail's final step

#### Scenario: Per-node projection reflects that node's own step chain only
- **WHEN** a tail applies a `select` step dropping a column present on the trunk
- **THEN** the tail's node projection excludes that column while the trunk's projection still
  includes it

### Requirement: Analyze offers a concise per-node mode
Analyze SHALL offer a concise mode, selected by an explicit request parameter and never the default,
whose response is a flat array with one entry per node in the pipeline, each carrying that node's
runtime graph path, its op kind, and its validation error if it has one. The concise entry SHALL NOT
carry projected schemas, sample rows, or step configs — omitting them is the whole point of the mode.

The runtime graph path SHALL be the ordered list of ids from the node's originating root to the node
inclusive, joined by `" > "`, with the root rendered as `root:<rootId>`. A node reachable from more
than one root SHALL be addressed by the path through its lowest-positioned originating root, so the
rendering is deterministic.

A node with no validation error SHALL omit the error field rather than carry an empty or null value.

#### Scenario: Concise mode returns one entry per node with its path
- **WHEN** analyze is requested in concise mode for a pipeline with two roots and four steps
- **THEN** the response carries six entries, one per node including each root, each with a path, and
  each step entry with its op kind

#### Scenario: A node's path names its own root
- **WHEN** analyze is requested in concise mode for a pipeline whose second root carries a lane
- **THEN** that lane's nodes carry paths beginning `root:<the second root's id>`, not the first root's

#### Scenario: A rejoin node reachable from two roots takes the lowest-positioned root's path
- **WHEN** a `join` node's parent lane descends from the second root and its `lane`-kind secondary
  input descends from the first
- **THEN** that node's path begins with the first root's id

#### Scenario: A validation error is reported against its node's path
- **WHEN** one step in a lane has a config that fails structural validation
- **THEN** that node's concise entry carries the validation error and no other node's entry does

#### Scenario: Concise mode is materially smaller than the full response
- **WHEN** analyze is requested in both modes for a pipeline of twelve nodes over a forty-column
  source schema
- **THEN** the concise response is smaller than the full response by a margin that holds because
  concise mode carries no projected schemas, and it fits within the MCP result cap while the full
  response does not

#### Scenario: The default response is unchanged
- **WHEN** analyze is requested without the concise parameter
- **THEN** the response is the full per-node projection, byte-identical to what it returned before
  concise mode existed

### Requirement: Analyze projects a real output schema for a groupby step

`GET /api/pipelines/:id/analyze` MUST NOT report a `validationError` for a `groupby`
step whose config is valid, and MUST project that step's real output schema rather than
an identity passthrough of its input.

The projected schema is the step's `groupBy` key fields, in config order, followed by a
single aggregate column named `<aggFunction>_<aggColumn>` — matching what
`GroupByStep.apply` emits at run time. `GroupByConfig` carries no alias field, so no
caller-supplied alias participates.

The aggregate column's type is determined by the aggregation FUNCTION, not by the input
column's type: `count` yields `integer` and `sum` yields `float`, even when the input
column is of some other type. Group-key field types are resolved from the step's input
schema by field name.

#### Scenario: valid groupby reports no validationError

- **WHEN** a pipeline containing a `groupby` step with a valid config is analyzed
- **THEN** that step's `validationError` is absent

#### Scenario: groupby projects group keys plus the aggregate column

- **WHEN** a `groupby` step groups by `order_id` and applies `sum` to a `float` column `amount`
- **THEN** its `outputSchema` is `order_id` (typed from the input schema) followed by `sum_amount` typed `float`

#### Scenario: the aggregate column's type follows the function, not the input column

- **WHEN** a `groupby` step applies `count` to a `float` column `amount`
- **THEN** the projected `count_amount` column is typed `integer`, not `float`

#### Scenario: a group-key field absent from the input schema degrades best-effort

- **WHEN** a `groupby` step names a `groupBy` column that is not present in its input schema
- **THEN** that step's `validationError` is absent and the key field is projected using the documented best-effort fallback type

### Requirement: Analyze never reports Unknown op for a registered step kind

`PipelineAnalyzeService.inferOutputSchema` MUST have a dispatch branch for every kind
registered in `PipelineStep.Registry`. No kind present in the registry may fall through
to the `Unknown op` fallback arm, which is reserved for genuinely unregistered ops.

This invariant MUST be enforced by an automated guard whose expected set is derived from
`PipelineStep.Registry` itself and whose actual coverage is established by invoking
`inferOutputSchema` DIRECTLY for each kind — not by comparing against a second
hand-maintained list, which would only assert that two lists agree with each other, and
not by routing the probe through the `analyze` entry points, which short-circuit on
`validateStepConfig` and never reach inference when a config is rejected. A probe that
validation intercepts establishes nothing and MUST NOT count as coverage. When the guard
fails it MUST name the specific uncovered kind. Any kind legitimately exempt MUST be
exempted by explicit name with a stated reason, never by a pattern match that could
silently absorb a future kind.

#### Scenario: every registered kind has an inference branch

- **WHEN** the coverage guard invokes `inferOutputSchema` directly for every kind in `PipelineStep.Registry`, with a fully valid config per kind
- **THEN** no invocation reports any validationError at all, so no kind can be certified as covered by a probe that validation intercepted before inference ran

#### Scenario: a newly registered kind without an inference branch is caught by name

- **WHEN** a kind is added to `PipelineStep.Registry` with no corresponding `inferOutputSchema` branch
- **THEN** the coverage guard fails and its message names that specific kind

### Requirement: Analyze response carries a deny-by-default cost verdict
`GET /api/pipelines/:id/analyze` (non-concise) SHALL include a `costVerdict` object with `autoRunnable`, optional
`estimatedRows`, `stepCount` (enabled steps), `reasons`, and `canRun`. `autoRunnable` SHALL be true if and only if
`reasons` is empty. `canRun` SHALL be true if and only if BOTH the requesting user is the pipeline's owner or holds an
editor grant on it — the same check `POST /api/pipelines/:id/run` enforces — AND no enabled step in the response's
`steps` carries a `validationError`; this holds regardless of `autoRunnable`. Every enabled step whose
`validationError` is present SHALL contribute exactly one reason with code `step-config-invalid`, `stepId` set to
that step's id, and `detail` equal to that step's `validationError` text. The verdict SHALL deny with a distinct
reason code for: an enabled AI step (`analyzewithai`, `generatetext`) as `ai-step`; a `rest_api`/`sql` root or a
URL-backed root as `remote-fetch`; an estimate above the row threshold as `rows-above-threshold`; an enabled step
count above the bound as `steps-above-bound`; a write-back step as `writeback-step`; an enabled content-conversion
step (`convertformat`) as `content-conversion`; an enabled step with a configuration `validationError` as
`step-config-invalid`. Anything the estimator cannot classify SHALL be denied: an op outside the cheap allowlist
(`unclassified-op`), an unresolvable or unknown root source (`unclassified-source`), no available row estimate
(`row-estimate-unavailable`), or no roots (`no-roots`). A disabled step SHALL never contribute a
`step-config-invalid` reason nor affect `canRun`.

#### Scenario: Pipeline with an AI step is denied
- **WHEN** a pipeline has an enabled `analyzewithai` step over a small dataset root
- **THEN** `costVerdict.autoRunnable` is false and `reasons` contains a reason with code `ai-step` naming that step

#### Scenario: Small local pipeline is allowed
- **WHEN** a pipeline has one dataset root with a known row count below the threshold and only allowlisted enabled steps
- **THEN** `costVerdict.autoRunnable` is true and `reasons` is empty

#### Scenario: Unclassifiable op is denied
- **WHEN** a pipeline has an enabled step whose op is not in the cheap allowlist and not a named deny op
- **THEN** `costVerdict.autoRunnable` is false with reason code `unclassified-op`

#### Scenario: Content-conversion step is denied
- **WHEN** a pipeline has an enabled `convertformat` step over a small dataset root
- **THEN** `costVerdict.autoRunnable` is false and `reasons` contains a reason with code `content-conversion` naming that step

#### Scenario: Remote source is denied
- **WHEN** a pipeline root is a `rest_api` source
- **THEN** `costVerdict.autoRunnable` is false with reason code `remote-fetch`

#### Scenario: The owner viewing their own denied pipeline can run it
- **WHEN** the pipeline owner requests `/analyze` for their own pipeline, `autoRunnable` is false, and no enabled
  step has a `validationError`
- **THEN** `costVerdict.canRun` is true

#### Scenario: A viewer grantee cannot run a denied pipeline
- **WHEN** a user holding only a viewer grant requests `/analyze` for a pipeline they don't own,
  and `autoRunnable` is false
- **THEN** `costVerdict.canRun` is false

#### Scenario: A step configuration error blocks the run and names the step
- **WHEN** the pipeline owner requests `/analyze` and an enabled step's `validationError` is present
- **THEN** `costVerdict.canRun` is false, `costVerdict.autoRunnable` is false, and `reasons` contains a reason with
  code `step-config-invalid`, `stepId` equal to that step's id, and `detail` equal to that step's `validationError`

#### Scenario: Every misconfigured step is named
- **WHEN** two enabled steps each carry a `validationError`
- **THEN** `reasons` contains one `step-config-invalid` reason per such step, each naming its own step

#### Scenario: A disabled misconfigured step does not block the run
- **WHEN** the only step whose configuration is invalid is disabled, and the owner requests `/analyze`
- **THEN** `reasons` contains no `step-config-invalid` reason and that step does not by itself make `canRun` false

### Requirement: A compute step's output type hint is optional in analyze

A `compute` step's `type` config key is an optional output-type hint. Analyze SHALL NOT report a configuration error
because it is absent. When the expression validates, the appended column's type SHALL be the type inferred from the
expression, exactly as when `type` is present. When the expression does not validate (or its type cannot be inferred),
the step's `validationError` SHALL be that specific expression problem — never the generic `compute config error` —
and the appended column SHALL carry the `type` hint when one is present, or `string` when none is.

#### Scenario: Compute step without type and a valid expression
- **WHEN** a compute step has `config: {"column": "total", "expression": "$price * $qty"}` applied to inputSchema
  `[{name: "price", type: "float"}, {name: "qty", type: "integer"}]`
- **THEN** the step has no `validationError` and its `outputSchema` ends with a `total` field of the inferred numeric type

#### Scenario: Compute step without type referencing an unknown field
- **WHEN** a compute step has `config: {"column": "total", "expression": "$nope * 2"}` and the input has no `nope` field
- **THEN** the step's `validationError` names `nope` and is not `compute config error`
- **AND** its `outputSchema` ends with a `total` field of type `string`

### Requirement: Analyze response names the caller's access role

The full (non-concise) `GET /api/pipelines/:id/analyze` response SHALL carry a required top-level `callerRole` field
whose value is `owner` when the caller owns the pipeline, `editor` or `viewer` when the caller holds that grant, and
which depends on permission only (never on step validity, cost, or run budget). The committed analyze response schema
SHALL declare it, and both server and client SHALL validate against that schema.

#### Scenario: Editor on a pipeline with an invalid step
- **WHEN** an editor grantee analyzes a shared pipeline one of whose enabled steps has a validation error
- **THEN** `callerRole` is `editor` while `costVerdict.canRun` is false

#### Scenario: Owner and viewer
- **WHEN** the owner and a viewer grantee analyze the same pipeline
- **THEN** their `callerRole` values are `owner` and `viewer`

### Requirement: Analyze judges a pipeline by its definition for every admitted caller

For every caller `GET /api/pipelines/:id/analyze` admits (owner, editor grantee, viewer grantee), the response's `costVerdict` and each step's `validationError` SHALL be computed from the pipeline's root data sources as the pipeline owner sees them (real source kind, the owner's root schema), not from the caller's own ownership. A root the caller does not own SHALL NOT be reported as `unclassified-source`, and a step valid for the owner SHALL NOT carry a `validationError` or a `step-config-invalid` reason for a grantee. `costVerdict.reasons` codes and `autoRunnable` SHALL equal the owner's for the same pipeline; for a non-owner, `estimatedRows` SHALL be the pipeline's last-run row count, or absent when there is no last run; `canRun` keeps its permission semantics (false for a viewer, otherwise equal to the owner's). A caller with no access SHALL still receive `404`.

#### Scenario: Editor on a pipeline whose CSV root they do not own
- **WHEN** an editor grantee requests analyze for a pipeline whose root is a CSV source owned by the pipeline owner
- **THEN** `costVerdict.reasons` contains no `unclassified-source` entry, and the reason codes, `autoRunnable` and `canRun` equal the owner's

#### Scenario: Grantee on a never-run dataset pipeline gets no row estimate
- **WHEN** an editor or viewer grantee requests analyze for a never-run pipeline whose root is a dataset with rows
- **THEN** `costVerdict.estimatedRows` is absent, while the owner's equals the dataset's row count

#### Scenario: Grantee on a valid pipeline with a compute step that names a root column
- **WHEN** an editor or viewer grantee requests analyze for a pipeline whose compute step references a column of a root they do not own, and the step is valid for the owner
- **THEN** no step carries a `validationError`, there is no `step-config-invalid` reason, and an editor's `canRun` is true

#### Scenario: Viewer gets the owner's reason codes with canRun false
- **WHEN** a viewer grantee requests analyze for the same pipeline
- **THEN** the reason codes and `autoRunnable` equal the owner's and `canRun` is false

#### Scenario: Stranger still gets 404
- **WHEN** a signed-in user with no grant requests analyze for the pipeline
- **THEN** the response is `404`

### Requirement: Analyze sends a grantee no new source detail

The change SHALL NOT add data about a source to a non-owner's analyze response. `sourceSchemas`, every step's input and output schema, and `warnings` SHALL be computed exactly as before (from the caller's own view). For a non-owner caller, every cost reason produced by the cost estimator SHALL carry a fixed neutral `detail` per code that names no source kind, URL-backedness or count; owners SHALL receive the existing `detail` unchanged. A `step-config-invalid` reason's `detail` and a step's `validationError` SHALL name nothing (column, type, source) the non-owner does not already receive from the step's own configuration. The response's wire shape SHALL be unchanged.

#### Scenario: Grantee response fields outside the verdict are unchanged
- **WHEN** a grantee's analyze response is compared with the response the same grantee received before this change
- **THEN** `sourceSchemas`, step schemas and `warnings` are identical

#### Scenario: Grantee reason detail is neutral
- **WHEN** a viewer grantee requests analyze for a pipeline with a SQL or URL-backed root, or a dataset root above the row threshold
- **THEN** each estimator reason's `detail` contains no source kind, no URL wording and no digits, while the owner's `detail` is unchanged

### Requirement: Analyze and the auto-run trigger agree for a grantee

For an editor grantee, the auto-run trigger's evaluation of a dataset write SHALL reach the same eligibility as analyze reports to that editor, for every pipeline whose steps are valid for the owner and for every pipeline the trigger's schema-independent config gate rejects. Where analyze's schema-aware validation is stricter than the trigger's config gate, the difference SHALL be the same for owner and grantee.

#### Scenario: Editor dataset write on a valid compute pipeline
- **WHEN** an editor writes to a dataset feeding a valid pipeline with a compute step over a root they do not own
- **THEN** the trigger evaluates the pipeline as eligible with the same estimator reason codes analyze reports to that editor

### Requirement: Concise analyze judges a grantee's steps by the owner's schema

For every caller `GET /api/pipelines/:id/analyze?concise=true` admits, each node's `validationError` SHALL be computed
the same way the full analyze response computes a step's `validationError` for that caller: from the pipeline's root
schemas as the pipeline owner sees them, and, for a non-owner, carrying only the schema-independent config problem, an
error identical to the caller-view one, or the fixed neutral sentence. A step valid for the owner SHALL NOT carry a
`validationError` for a grantee. A node's `path`, `op` and `warnings` SHALL be computed exactly as before. The response
SHALL carry no row count and no column name or type a non-owner did not already receive, and its wire shape SHALL be
unchanged. A caller with no access SHALL still receive the same not-found result.

#### Scenario: Grantee on a valid pipeline whose root they do not own
- **WHEN** an editor or viewer grantee requests concise analyze for a pipeline whose compute step references a column
  of a root owned by the pipeline owner, and the step is valid for the owner
- **THEN** no node carries a `validationError`

#### Scenario: Grantee on a step invalid only against the owner's schema
- **WHEN** a grantee requests concise analyze for a pipeline whose step is invalid against the owner's root schema
- **THEN** that node carries a `validationError` naming no root column or type, while the owner's names the types

#### Scenario: Concise and full analyze agree for a grantee
- **WHEN** a grantee requests both modes for the same pipeline
- **THEN** each enabled step's concise `validationError` equals its full-mode `validationError`

#### Scenario: Stranger still gets not-found
- **WHEN** a signed-in user with no grant requests concise analyze for the pipeline
- **THEN** the result is the same not-found as before this change

### Requirement: The cost verdict denies a joined billed source

The analyze response's cost verdict SHALL carry the reason `remote-fetch`, with the step's id, for every enabled join,
union or lookup step that reads a source of a kind declared `billedPerRead`.

#### Scenario: Dataset joined with BigQuery
- **WHEN** a pipeline with a dataset root and an enabled join with a BigQuery source is analyzed
- **THEN** `autoRunnable` is false and the reasons name that join step with code `remote-fetch`
