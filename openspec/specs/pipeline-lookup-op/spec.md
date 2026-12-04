# pipeline-lookup-op Specification

## Purpose
Enrich pipeline rows with a few named columns from a small reference DataSource via a constrained
single-key left-join, without exposing `JoinStep`'s full join semantics.

## Requirements

### Requirement: Lookup op enriches rows via a single-key left-join against a reference DataSource
The `lookup` step config SHALL contain `secondaryInput` (the discriminated object, exactly one of `{"kind": "source", "dataSourceId": "<id>"}` or `{"kind": "lane", "stepId": "<id>"}`) alongside `sourceKey`, `lookupKey` and `columns`. The legacy flat `referenceDataSourceId` field SHALL NOT be accepted. Enrichment behaviour SHALL be identical whether the reference rows come from a data source or from a referenced lane node's post-evaluation frame.

#### Scenario: A source-kind lookup enriches as before
- **WHEN** a lookup step with a `source`-kind `secondaryInput` is executed
- **THEN** the configured columns are merged onto matching current rows exactly as before

#### Scenario: A lane-kind lookup enriches from the referenced lane
- **WHEN** a lookup step declares `{"kind": "lane", "stepId": "<id>"}` and the referenced node's frame supplies matching rows on `lookupKey`
- **THEN** the configured columns are merged onto the current rows exactly as they would be from a data source

#### Scenario: The flat legacy field is rejected
- **WHEN** a lookup step config carrying `referenceDataSourceId` and no `secondaryInput` is decoded
- **THEN** decoding fails with a named error identifying the invalid config shape

#### Scenario: Matching row is enriched with only the named columns
- **WHEN** a lookup step with `{"secondaryInput": {"kind": "source", "dataSourceId": "<id>"}, "sourceKey": "code", "lookupKey":
  "code", "columns": ["label"]}` is executed against current rows `[{"code": "A", "qty": 5}]` where
  the reference source has rows `[{"code": "A", "label": "Apple", "price": 1.5}]`
- **THEN** the output rows are `[{"code": "A", "qty": 5, "label": "Apple"}]` — `price` is not
  brought in, since it is not in `columns`

### Requirement: Lookup op is a left join — unmatched rows are preserved with null-filled columns
Rows with no matching reference row SHALL be preserved in the output, with every field named in
`columns` set to `null`. No row is dropped by the lookup step (left-join cardinality is always
preserved for the "0 matches" case).

#### Scenario: Unmatched row is null-filled, not dropped
- **WHEN** a lookup step with `{"secondaryInput": {"kind": "source", "dataSourceId": "<id>"}, "sourceKey": "code", "lookupKey":
  "code", "columns": ["label"]}` is executed against current rows `[{"code": "B", "qty": 2}]` where
  the reference source has rows `[{"code": "A", "label": "Apple"}]` (no row with `code: "B"`)
- **THEN** the output rows are `[{"code": "B", "qty": 2, "label": null}]`

### Requirement: Lookup op resolves multiple reference matches by taking the first match
When more than one reference row matches a left row's `sourceKey` value, the engine SHALL use only
the first matching reference row's `columns` values (in the order rows were loaded from the
reference source) and SHALL NOT multiply the left row into multiple output rows.

#### Scenario: Duplicate reference keys use the first match, row count unchanged
- **WHEN** a lookup step with `{"secondaryInput": {"kind": "source", "dataSourceId": "<id>"}, "sourceKey": "code", "lookupKey":
  "code", "columns": ["label"]}` is executed against current rows `[{"code": "A"}]` where the
  reference source has rows `[{"code": "A", "label": "First"}, {"code": "A", "label": "Second"}]`
- **THEN** the output rows are `[{"code": "A", "label": "First"}]` — exactly one output row, using
  the first matching reference row

### Requirement: Lookup op analyze-inference appends the requested columns with best-effort typing
The `analyze_pipeline` endpoint SHALL infer, for a `lookup` step, an output schema equal to the
input schema with each surviving requested column appended, named by the same collision rule the runtime applies (a requested column colliding with an input field is appended as `right_<name>`, never replacing the input field), each typed `string` as a documented best-effort unless a `lane`-kind secondary schema supplies the type -- the reference source's actual schema is
not resolved at analyze time for `source`-kind inputs. This is a dedicated dispatch case (not the unknown-op fallback), so `analyze_pipeline`
SHALL NOT emit a `validationError` for a pipeline containing a `lookup` step solely because of the
op type.

#### Scenario: Analyze appends the requested columns typed string
- **WHEN** `analyze_pipeline` is called for a pipeline step `{"op": "lookup", "config":
  {"secondaryInput": {"kind": "source", "dataSourceId": "<id>"}, "sourceKey": "code", "lookupKey": "code", "columns": ["label",
  "category"]}}` whose input schema contains fields `code` (string) and `qty` (integer)
- **THEN** the inferred output schema is exactly `code` (string), `qty` (integer), `label`
  (string), `category` (string) — and no `validationError` is present in the response

### Requirement: Lookup op is persisted via the standard pipeline_steps op CHECK constraint
The `pipeline_steps.op` column CHECK constraint SHALL accept `'lookup'` as a valid value, additive
to the existing set of accepted op strings. Existing pipeline steps and their persisted `op`
values SHALL be unaffected by this migration.

#### Scenario: A lookup step persists successfully
- **WHEN** a pipeline step with `op: "lookup"` is created via the pipeline steps API
- **THEN** the row is inserted successfully and round-trips on read

### Requirement: Frontend StepCard renders a lookup config editor and lookup is offered in the add-step picker
When a pipeline step has `op: "lookup"` and the step card is expanded, the frontend SHALL render an
editor with a reference-source picker (`secondaryInput`), a `sourceKey` field selector
(sourced from the current step's input schema), and `lookupKey` / `columns` inputs for the
reference source's field names. Changing any control SHALL PATCH the step's persisted config with
the updated values. Like `union` and unlike `join`, `lookup` SHALL appear in the add-step picker
(`OP_TYPES`), since this change ships both a full editor and the symmetric ACL check for `lookup`'s
second-source reference.

#### Scenario: Editing the reference-source picker updates the step config
- **WHEN** the user selects a different data source in the reference-source picker for a lookup
  step
- **THEN** the step config is patched with the updated `secondaryInput`, other fields
  unchanged

#### Scenario: Adding a column to bring in updates the step config
- **WHEN** the user adds a column name to the `columns` list for a lookup step
- **THEN** the step config is patched with the updated `columns` array

#### Scenario: Lookup is offered in the add-step picker
- **WHEN** the user opens the add-step picker to add a new pipeline step
- **THEN** `lookup` appears among the offered op choices

### Requirement: Lookup step reference-source reference must be caller-owned on creation and update
The backend SHALL verify that a `lookup` step's `config.secondaryInput`, when it is `source`-kind with a non-empty `dataSourceId`, refers to a data source owned by the authenticated caller, on both creation and update. If the source does not exist or is not owned by the caller, the response SHALL be `404 Not Found` and the step SHALL NOT be persisted/updated. An empty `dataSourceId` is an incomplete draft and SHALL NOT trigger the ownership check or the `404`. A `lane`-kind `secondaryInput` SHALL NOT be routed into this check.

#### Scenario: Cross-user lookup step creation returns 404
- **WHEN** user A creates a `lookup` step whose `source`-kind `secondaryInput` names a data source owned by user B
- **THEN** the response is `404 Not Found` and no step row is persisted

#### Scenario: Empty dataSourceId remains an incomplete draft
- **WHEN** a lookup step is created with `{"kind": "source", "dataSourceId": ""}`
- **THEN** creation succeeds with the reference source unset and no ownership check runs

#### Scenario: Own-source lookup step creation succeeds
- **WHEN** user A calls `POST /api/pipelines/:id/steps` with `type: "lookup"` and
  `config.secondaryInput` (source-kind) set to a data source owned by user A
- **THEN** the response is `201 Created` with the persisted step

#### Scenario: Cross-user lookup step update returns 404
- **WHEN** user A calls `PATCH /api/pipeline-steps/:id` on their own lookup step with
  `config.secondaryInput` (source-kind) set to a data source owned by user B
- **THEN** the response is `404 Not Found`
- **THEN** the step's persisted config is unchanged

#### Scenario: Lookup step creation with the picker's empty-default reference source succeeds
- **WHEN** a `lookup` step is created via `POST /api/pipelines/:id/steps` with
  `config.secondaryInput` set to `{"kind": "source", "dataSourceId": ""}` (the add-step picker's default, unselected value)
- **THEN** the response is `201 Created` with the persisted step, `secondaryInput` left as an unset source-kind input

#### Scenario: Clearing a lookup step's reference source back to empty on update stays allowed
- **WHEN** user A calls `PATCH /api/pipeline-steps/:id` on their own lookup step, setting
  `config.secondaryInput` (source-kind) to `""`
- **THEN** the response is `200 OK` with the persisted config's `secondaryInput` set to `{"kind": "source", "dataSourceId": ""}`

### Requirement: MCP add_pipeline_step tool supports the lookup op
The `add_pipeline_step` MCP tool SHALL list `lookup` as a valid `op` value in its description and point at
`describe_step_type`, and `describe_step_type({type: "lookup"})` SHALL document its config shape (`secondaryInput`,
`sourceKey`, `lookupKey`, `columns`), so agent-driven pipeline construction can add enrichment steps without direct
API knowledge.

#### Scenario: MCP tool schema includes lookup
- **WHEN** an MCP client inspects the `add_pipeline_step` tool's description and calls
  `describe_step_type({type: "lookup"})`
- **THEN** `lookup` appears among the step types in the description, and the lookup result documents its config shape

### Requirement: Lookup op fails descriptively on an unresolvable secondary input
The engine SHALL fail execution with a descriptive error when a `source`-kind `secondaryInput` has a `dataSourceId` that is empty, invalid, or unresolvable, naming the unresolved id; and when a `lane`-kind `secondaryInput` has a `stepId` that is empty, not a node of this pipeline, or unresolvable, naming the unresolved id.

#### Scenario: An unset source-kind input fails at execute time
- **WHEN** a lookup step configured with `{"secondaryInput": {"kind": "source", "dataSourceId": ""}, "sourceKey": "code", "lookupKey": "code", "columns": ["label"]}` is executed
- **THEN** execution fails with a descriptive error identifying the empty data source id

#### Scenario: An unresolvable source-kind input fails at execute time
- **WHEN** a lookup step configured with `{"secondaryInput": {"kind": "source", "dataSourceId": "does-not-exist"}, "sourceKey": "code", "lookupKey": "code", "columns": ["label"]}` is executed
- **THEN** execution fails with a descriptive error naming `does-not-exist` as not found

#### Scenario: An unresolvable lane-kind input fails at execute time
- **WHEN** a lookup step configured with `{"secondaryInput": {"kind": "lane", "stepId": "does-not-exist"}, "sourceKey": "code", "lookupKey": "code", "columns": ["label"]}` is executed
- **THEN** execution fails with a descriptive error naming `does-not-exist` as not a node of this pipeline

### Requirement: A lookup never overwrites a left column with a brought-in column
When a requested `columns` name equals a left-row column (other than the duplicate key, below), the lookup SHALL keep the left column under its original name and value, and expose the looked-up value under a deterministic prefixed name (`right_<name>`, then `right_<name>_2`, ... until free, colliding names processed in ascending code-point order, per the shared `JoinColumnNaming` rule). It SHALL NOT raise an error and SHALL NOT drop either value. Unmatched left rows carry `null` under the (renamed) brought names and keep every left value unchanged.

#### Scenario: Same-named column
- **WHEN** a lookup with `sourceKey` `code`, `lookupKey` `code`, `columns` `["qty"]` runs on rows `[{"code":"A","qty":5}]` against reference rows `[{"code":"A","qty":99}]`
- **THEN** the output rows are `[{"code":"A","qty":5,"right_qty":99}]`

#### Scenario: Unmatched row keeps the left value
- **WHEN** the same lookup runs on `[{"code":"Z","qty":5}]`
- **THEN** the output is `[{"code":"Z","qty":5,"right_qty":null}]`

#### Scenario: Several and pre-existing prefixed names
- **WHEN** left rows carry `{code, a, b, right_a}` and `columns` is `["a","b"]`
- **THEN** the brought `a` is exposed as `right_a_2` and `b` as `right_b`, independent of the order of `columns`

### Requirement: The duplicate lookup key keeps a single copy
When `sourceKey` equals `lookupKey`, that name is a requested column, and the left rows carry it, the brought copy SHALL be dropped (the left value is kept, on matched and unmatched rows alike). When `sourceKey` differs from `lookupKey`, a requested column named like `lookupKey` is an ordinary requested column and follows the collision rule.

#### Scenario: Key only
- **WHEN** `sourceKey` = `lookupKey` = `code`, `columns` = `["code"]`, left `[{"code":"A"}]`
- **THEN** the output is `[{"code":"A"}]` with no `right_code`

### Requirement: Lookup runtime and analyze-time column names agree
For a lookup, the column-name set of the analyzed output schema SHALL equal the column-name set of the runtime rows (the requested columns are config-declared, so analyze and runtime see the same names), including prefixed names.

#### Scenario: Parity
- **WHEN** a lookup with collisions is both analyzed and executed over the same inputs
- **THEN** the analyzed output column names equal the runtime row column names

### Requirement: Lookup editor controls have per-step-unique ids
Each lookup step's editor SHALL give its "Reference match field" input an `id` that is unique on the page, and that field's `<label>` SHALL reference that id, so that when several lookup steps are expanded at once no two elements share an id and each label resolves to its own card's input.

#### Scenario: Two lookup cards expanded together
- **WHEN** two lookup step editors are rendered on the same page
- **THEN** their "Reference match field" inputs have different `id` values, no other element shares either id, and each card's "Reference match field" label is associated with that card's own input
