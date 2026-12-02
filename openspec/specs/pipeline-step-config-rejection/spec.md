# pipeline-step-config-rejection Specification

## Purpose
Reject a step configuration the caller supplied but the system cannot represent, or that parses but is invalid (an unparseable compute expression, an unsupported aggregation function, an unsupported fillnull/window/pivot value), with a 422 naming the offending key or value and the expected shape, on every write surface (step create/update, single-call pipeline create, pipeline proposals, and patch-set apply and preview edits), so a misunderstood config can never be stored as a silent no-op that runs green while doing nothing.

## Requirements

### Requirement: A supplied step configuration that cannot be understood is rejected, never stored as a no-op
A supplied `join`, `union` or `lookup` configuration carrying a legacy flat secondary-source field (`rightDataSourceId`, `otherDataSourceId` or `referenceDataSourceId`) SHALL be rejected with a hard, named error identifying the invalid shape. It SHALL NOT be coerced into a `source`-kind `secondaryInput`, SHALL NOT be defaulted, and SHALL NOT be stored as a no-op. No read path SHALL remain that understands the legacy shape. An unrecognised `secondaryInput.kind`, or a `kind` paired with the wrong field, SHALL be rejected the same way.

This SHALL NOT be confused with an unset second input: `{"kind": "source", "dataSourceId": ""}` is a well-formed incomplete draft and SHALL be accepted. What is rejected is the legacy *field*, never an unset id inside the discriminated shape.

#### Scenario: Legacy union config is rejected
- **WHEN** a config `{"otherDataSourceId": "abc", "mode": "byPosition"}` is supplied
- **THEN** it is rejected with a named error identifying the invalid shape and is not stored

#### Scenario: Legacy join config is rejected
- **WHEN** a config carrying `rightDataSourceId` is supplied
- **THEN** it is rejected with a named error and is not stored

#### Scenario: Legacy lookup config is rejected
- **WHEN** a config carrying `referenceDataSourceId` is supplied
- **THEN** it is rejected with a named error and is not stored

#### Scenario: An empty dataSourceId in the new shape is NOT rejected
- **WHEN** a config `{"secondaryInput": {"kind": "source", "dataSourceId": ""}, "mode": "byPosition"}` is supplied
- **THEN** it is accepted and stored as a legal incomplete draft

#### Scenario: An unrecognised kind is rejected
- **WHEN** a config carrying `{"secondaryInput": {"kind": "other", "stepId": "x"}}` is supplied
- **THEN** it is rejected with a named error identifying the invalid `kind`

#### Scenario: A list-shaped cast config is rejected with 422
- **GIVEN** a pipeline owned by the caller
- **WHEN** the caller creates a `cast` step with config `{"casts":[{"field":"stats.adp_ppr","to":"float"}]}`
- **THEN** the response status is 422
- **AND** the message names `casts` and describes the expected object-of-string-to-string shape
- **AND** no step is created on that pipeline

#### Scenario: A cast config whose map values are not strings is rejected with 422
- **GIVEN** a pipeline owned by the caller
- **WHEN** the caller creates a `cast` step with config `{"casts":{"amount":123}}`
- **THEN** the response status is 422
- **AND** the message names `casts` and describes the expected object-of-string-to-string shape
- **AND** no step is created on that pipeline

#### Scenario: A list-shaped rename config is rejected with 422
- **GIVEN** a pipeline owned by the caller
- **WHEN** the caller creates a `rename` step with config `{"renames":[{"from":"a","to":"b"}]}`
- **THEN** the response status is 422
- **AND** the message names `renames` and describes the expected object-of-string-to-string shape
- **AND** no step is created on that pipeline

#### Scenario: A correctly-shaped cast config still succeeds
- **GIVEN** a pipeline owned by the caller
- **WHEN** the caller creates a `cast` step with config `{"casts":{"stats.adp_ppr":"double"}}`
- **THEN** the step is created successfully
- **AND** the stored configuration retains the supplied mapping rather than an empty map

#### Scenario: An omitted key is not rejected
- **GIVEN** a pipeline owned by the caller
- **WHEN** the caller creates a `cast` step with config `{}`
- **THEN** the step is created successfully with an empty cast map

#### Scenario: Updating a step with an unintelligible config is rejected
- **GIVEN** an existing `cast` step with a correctly-shaped configuration
- **WHEN** the caller updates that step with config `{"casts":["amount"]}`
- **THEN** the response status is 422
- **AND** the step's stored configuration is unchanged

#### Scenario: A wrong-shape config is rejected on a step kind other than cast or rename
- **GIVEN** a pipeline owned by the caller
- **WHEN** the caller creates a `pivot` step whose `index` holds the string `"region"` rather than an array
- **THEN** the response status is 422
- **AND** the message names `index` and describes the expected array-of-strings shape
- **AND** no step is created on that pipeline

#### Scenario: The change-preview surface rejects a wrong-shape config
- **GIVEN** an existing `pivot` step owned by the caller
- **WHEN** a change previewing an update to that step supplies an `index` holding a string rather than an array
- **THEN** the preview is rejected rather than reported as a valid change
- **AND** the rejection names the offending key

#### Scenario: The proposal-apply surface rejects a wrong-shape config
- **GIVEN** a pipeline proposal containing a `window` step whose `partitionBy` holds a string rather than an array
- **WHEN** that proposal is applied
- **THEN** the request is rejected
- **AND** the rejection names the offending step and key
- **AND** no pipeline is created

#### Scenario: A draft with an empty required value is still accepted on write
- **GIVEN** a pipeline owned by the caller
- **WHEN** the caller creates a `compute` step with config `{"column":"","expression":""}`
- **THEN** the step is created successfully
- **AND** the incompleteness is instead reported when the pipeline is analyzed or run

### Requirement: A `compute` expression that cannot be parsed is rejected on the write path

A `compute` step configuration whose `expression` is non-empty but cannot be parsed under either the
strict `$`-prefixed grammar or the frozen legacy bare-identifier grammar SHALL be rejected with a 422
whose message carries the parser's own description of the problem, not a generic one. The rejection
SHALL apply at every write surface that validates step configuration — step create, step update,
pipeline-proposal apply, and patch-set apply — via the step kind's `validateRawConfig`, so no write
surface can accept what another rejects.

The predicate SHALL be parseability under the same grammar the run path uses to evaluate the
expression, so that exactly those expressions which could never produce a value for any row are
rejected. An expression that fails the strict grammar but parses under the legacy grammar SHALL be
accepted, because it still evaluates correctly at run time and existing pipelines depend on it.

An `expression` that is missing, empty, or whitespace-only SHALL NOT be rejected on the write path. An
unconfigured draft must remain saveable so a compute step can be added and configured later; that case
is governed by `pipeline-step-config-runtime-completeness` instead.

Expression validation SHALL NOT be performed on the read path. Loading a stored step whose expression
is unparseable SHALL return the step, because a read-path failure surfaces as an error backing every
read and would make the pipeline editor unopenable for exactly the steps a user needs to open to
repair them.

#### Scenario: Unparseable expression is rejected at step create
- **WHEN** a `compute` step is created with `{"column":"value_vs_adp","expression":"stats.adp_ppr - stats.pts_ppr"}`
- **THEN** the request is rejected with 422 and the message contains the parser's description of the problem

#### Scenario: Unparseable expression is rejected at step update
- **WHEN** an existing valid `compute` step is updated to an expression that parses under neither grammar
- **THEN** the request is rejected with 422 and the stored configuration is unchanged

#### Scenario: Empty expression remains saveable
- **WHEN** a `compute` step is created with `{"column":"","expression":""}`
- **THEN** the request succeeds and the step is stored

#### Scenario: A legacy bare-identifier expression remains acceptable
- **WHEN** a `compute` step is created with an expression that fails the strict grammar but parses under
  the legacy bare-identifier grammar
- **THEN** the request succeeds, because the expression still evaluates at run time

#### Scenario: A stored unparseable step still loads
- **WHEN** a `compute` step whose stored expression is unparseable is read back
- **THEN** the read succeeds and returns the step

### Requirement: Single-call pipeline create applies the same step-configuration rejection as every other write surface

Creating a pipeline together with its steps in one request SHALL reject any supplied step whose configuration the
step create/update surfaces would reject, for every step kind, with the same 422 status and a message that names the
offending step (by its client id) and carries the same rejection message those surfaces return. The whole request
SHALL fail atomically: no pipeline, root, step or Output from that request SHALL be persisted.

A pipeline proposal apply carrying such a step SHALL likewise fail with 422 and persist nothing. A patch-set
pipeline-create edit carrying such a step SHALL be rejected with a 422 response, naming the edit and the step, before
any edit in the patch set is applied, and previewing such a patch set SHALL be rejected the same way. A configuration that is not parseable at all keeps its existing 400 response. Server-generated
steps (first-run planning, shape templates) SHALL continue to be created successfully.

This requirement SHALL NOT introduce read-path or analyze-path validation: a stored step whose configuration would now
be rejected on write SHALL still load and still be analyzed exactly as before.

#### Scenario: Compute step calling an unknown function is rejected at single-call create
- **GIVEN** a data source owned by the caller
- **WHEN** the caller creates a pipeline in one request whose `compute` step has expression `$a + nosuchfn($b)`
- **THEN** the response status is 422
- **AND** the message names the step's client id, the unrecognised function `nosuchfn`, and the supported functions
- **AND** no pipeline is created

#### Scenario: A wrong-shape config of a non-compute kind is rejected at single-call create
- **GIVEN** a data source owned by the caller
- **WHEN** the caller creates a pipeline in one request with a `cast` step whose `casts` is an array
- **THEN** the response status is 422
- **AND** the message names `casts`
- **AND** no pipeline is created

#### Scenario: An invalid aggregation is rejected at single-call create
- **GIVEN** a data source owned by the caller
- **WHEN** the caller creates a pipeline in one request with an `aggregate` step using an unsupported `fn`
- **THEN** the response status is 422
- **AND** no pipeline is created

#### Scenario: A valid multi-step create still succeeds
- **WHEN** the caller creates a pipeline in one request with filter, aggregate (object-form `groupBy`), sort and select
  steps in their documented shapes
- **THEN** the pipeline and its steps are created

#### Scenario: An empty compute draft is still accepted at single-call create
- **WHEN** the caller creates a pipeline in one request with a `compute` step whose `column` and `expression` are empty
- **THEN** the pipeline is created
- **AND** the incompleteness is reported by analyze, not by the write

#### Scenario: A patch-set pipeline-create edit with an invalid step config is rejected
- **WHEN** a patch set containing a pipeline-create edit whose `compute` step calls an unknown function is applied
- **THEN** the apply response status is 422 and the message names the edit and the step
- **AND** no pipeline is created
- **AND** no other edit in that patch set is applied

#### Scenario: A legacy stored invalid step still reads and analyzes
- **GIVEN** a stored `compute` step whose expression calls an unknown function, written before this rejection existed
- **WHEN** the pipeline's steps are listed and the pipeline is analyzed
- **THEN** the step is returned
- **AND** analyze reports it as a step configuration problem rather than failing the request

### Requirement: Clearly invalid fillnull, window and pivot enum values are rejected on every write surface

Every surface that already applies the step-configuration rejection of this capability (step create, step update,
pipeline proposal validate/apply, patch-set step-create, step-update and pipeline-create edits on apply and preview, single-call
pipeline create) SHALL reject, with that surface's existing step-configuration rejection status (422 on the REST step
and pipeline routes):

- a `fillnull` configuration whose `strategy` is a non-empty value outside the supported strategies;
- a `window` configuration whose `function` is a non-empty value outside the supported functions;
- a `window` configuration whose `function` is `lag` or `lead` and whose `offset` is present and not positive;
- a `window` configuration whose `function` is a `rolling_*` function and whose `frameSize` is present and not an
  integer in 1..1000 (including a fractional value or one not representable as a 32-bit integer), whose `frameUnit` is
  present and not `rows`/`days`, or whose `frameUnit` is `days` with an `orderBy` that is non-empty and not exactly one
  ascending key;
- a `pivot` configuration whose `agg` is a non-empty value outside the supported aggregations.

The rejection message SHALL be the same message analyze and the run path report for that problem, naming the invalid
value and listing the supported values. Each such problem SHALL be reported by analyze exactly once.

An incomplete draft SHALL remain accepted: an absent or empty `strategy`, `function` or `agg`; a `constant` fillnull
with no `value`; a `running_sum`, `lag`, `lead` or `rolling_*` window with no `field`; a `lag`/`lead` window with no `offset`; a
`rolling_*` window with no `frameSize` or an empty `orderBy`; an `offset` on a function other than `lag`/`lead`; and a
`frameSize`/`frameUnit` on a function other than `rolling_*`. Such drafts keep being reported by analyze and refused at run as
before.

This requirement SHALL NOT introduce read-path validation: a stored step whose configuration would now be rejected
SHALL still load, still be analyzed (reporting the problem), and still fail at run with the existing error.

#### Scenario: Unknown fillnull strategy is rejected at step create
- **GIVEN** a pipeline owned by the caller
- **WHEN** the caller creates a `fillnull` step with config `{"columns":["a"],"strategy":"average"}`
- **THEN** the response status is 422
- **AND** the message names `average` and lists the supported strategies
- **AND** no step is created

#### Scenario: Unknown window function is rejected at step update
- **GIVEN** an existing `window` step owned by the caller
- **WHEN** the caller updates it with `function` `"ntile"`
- **THEN** the response status is 422
- **AND** the message names `ntile` and lists the supported functions
- **AND** the stored configuration is unchanged

#### Scenario: Non-positive lag offset is rejected
- **GIVEN** a pipeline owned by the caller
- **WHEN** the caller creates a `window` step with `function` `"lag"`, a `field`, and `offset` `0`
- **THEN** the response status is 422
- **AND** the message states that `lag` requires a positive `offset`

#### Scenario: Unknown pivot agg is rejected at single-call create
- **GIVEN** a data source owned by the caller
- **WHEN** the caller creates a pipeline in one request with a `pivot` step whose `agg` is `"median"`
- **THEN** the response status is 422
- **AND** no pipeline is created

#### Scenario: Invalid enum values are rejected on proposal and patch-set surfaces
- **WHEN** a pipeline proposal, or a patch set's step-update or pipeline-create edit, carries a `fillnull`, `window` or
  `pivot` step configuration with one of the invalid values above
- **THEN** it is rejected with that surface's existing step-configuration rejection
- **AND** nothing from it is persisted

#### Scenario: Incomplete drafts are still accepted
- **WHEN** the caller creates a `fillnull` step `{"columns":[],"strategy":"constant"}` with no `value`, a `window` step
  `{"function":"lag","outputColumn":"prev"}` with no `field`, or a `pivot` step with no `agg`
- **THEN** each step is created
- **AND** analyze reports the incompleteness

#### Scenario: Offset on a non-lag/lead function is not rejected
- **WHEN** the caller creates a `window` step with `function` `"row_number"` and `offset` `0`
- **THEN** the step is created

#### Scenario: A legacy stored invalid config still reads and analyzes
- **GIVEN** a stored `fillnull` step whose `strategy` is `"average"`, written before this rejection existed
- **WHEN** the pipeline's steps are listed and the pipeline is analyzed
- **THEN** the step is returned
- **AND** analyze reports the unsupported strategy once rather than failing the request

#### Scenario: The step editors surface a rejected save
- **WHEN** a save of a `fillnull`, `window` or `pivot` step's configuration is rejected by the server
- **THEN** the step editor shows the server's rejection message

#### Scenario: Unrepresentable or out-of-range rolling frameSize is rejected, never stored as a draft
- **GIVEN** a pipeline owned by the caller
- **WHEN** the caller creates a `window` step with `function` `"rolling_avg"`, a `field`, an `orderBy`, and `frameSize`
  `0`, `1001`, `7.5` or `5000000000`
- **THEN** the response status is 422
- **AND** no step is created (the value is never silently dropped and stored as a draft without `frameSize`)

### Requirement: A patch-set pipelineStep create edit with a rejected config fails at resolve and preview

A patch-set `pipelineStep` create edit whose supplied configuration the REST step create surface would reject with 422
SHALL be rejected when the patch set is resolved, before any edit in it is applied: applying such a patch set SHALL
return a 422 response whose message is `edit <index>: ` followed by the same rejection message the step create surface
returns, and previewing it SHALL be rejected with the same 422 and message. No step SHALL be created and no other edit
in that patch set SHALL be applied. This is the same status and message shape a patch-set `pipelineStep` update edit
already returns for a rejected configuration. A configuration this surface accepts SHALL still apply, and an incomplete
draft that the step create surface accepts SHALL still be accepted.

#### Scenario: Step-create edit with an unknown compute function is rejected on apply
- **GIVEN** a pipeline owned by the caller and a patch set whose first edit updates that pipeline and whose second edit
  creates a `compute` step on it with expression `$a + nosuchfn($b)`
- **WHEN** the patch set is applied
- **THEN** the response status is 422 and the message starts with `edit 1: ` and names `nosuchfn`
- **AND** the first edit is not applied and no step is created

#### Scenario: Step-create edit with an unknown compute function is rejected on preview
- **WHEN** the same patch set is previewed
- **THEN** the response status is 422 and the message starts with `edit 1: `

#### Scenario: Step-create edit with a valid config still applies
- **WHEN** a patch set creating a `compute` step with a parseable expression is applied
- **THEN** the step is created and the response reports no failure

### Requirement: A filter configuration with an unknown operator or a wrong shape is rejected on every write surface

Every surface that writes a step configuration (step create, step update, step duplicate, single-call pipeline create,
pipeline proposal apply including the combined proposal, patch-set apply and preview, draft save, and any other
surface that persists a client-supplied step configuration) SHALL reject a `filter` configuration that:

- has a condition whose `operator` is not one of the operators the filter engine evaluates
  (`=`, `!=`, `>`, `>=`, `<`, `<=`, `contains`, `is null`, `is not null`), compared exactly;
- has a condition with no `operator`; or
- carries any top-level key other than `combinator` and `conditions` (for example the flat `{field, operator, value}`
  shape).

The rejection SHALL use the status the surface already uses for a strict step-configuration rejection: 422 for step
create, update and duplicate, single-call create, proposal apply and patch-set apply and preview, and 400 for draft
save (its existing status, unchanged). It SHALL name the offending field path (for example `conditions[1].operator`). The message SHALL NOT echo request input
other than the offending operator token, which SHALL be bounded in length. `neq` and other aliases SHALL NOT be
accepted. Well-formed incomplete drafts SHALL still be accepted: an empty `conditions` array, a missing `combinator`,
a condition whose `field` is empty, and a unary operator with no `value`. A surface that re-saves a stored step
configuration unchanged (draft save of an untouched step, a step update that does not supply `config`) SHALL NOT
reject it, and neither SHALL a step update whose supplied config, as parsed JSON, is identical to the stored one (compared
without normalising either side). Restoring previously
stored state SHALL NOT be refused by this check: patch-set undo, patch-set apply rollback and draft-save undo SHALL
write back a stored filter configuration even when it would now be rejected. A step duplicate creates a new step and
SHALL apply the check. Server-generated filter steps (first-run planning, shape templates) SHALL continue to be created
successfully.

#### Scenario: Unknown operator rejected at step create
- **WHEN** the caller adds a `filter` step with conditions `[{"field":"status","operator":"neq","value":"x"}]`
- **THEN** the response status is 422
- **AND** the message names `conditions[0].operator`, the operator `neq`, and the supported operators
- **AND** no step is stored

#### Scenario: Flat shape rejected at single-call create
- **WHEN** the caller creates a pipeline in one request with a `filter` step whose config is
  `{"field":"status","operator":"!=","value":"x"}`
- **THEN** the response status is 422
- **AND** the message states that the filter config must be `{combinator, conditions}` without echoing `status` or `x`
- **AND** no pipeline is created

#### Scenario: Invalid filter rejected at proposal apply
- **WHEN** a proposal apply carries a `filter` step with an unknown operator
- **THEN** the response status is 422, the message names the step and the field path, and nothing is persisted

#### Scenario: Invalid filter rejected at draft save
- **WHEN** a draft save carries a new or changed `filter` step with an unknown operator
- **THEN** the response status is 400, the message names the step and the field path, and nothing is persisted

#### Scenario: Undo restores a legacy invalid filter
- **GIVEN** a stored `filter` step with operator `neq`, written before this rejection existed, that a later patch set
  edited or deleted
- **WHEN** that patch set is undone
- **THEN** the step is back with its `neq` configuration
- **AND** the undo reports the edit as `restored` when the patch set edited it, or `recreated` when it deleted it

#### Scenario: Draft-save undo restores a legacy invalid filter
- **GIVEN** a stored `filter` step with operator `neq` that the owner changed to `!=` (or deleted) in a draft save
- **WHEN** the owner undoes that save
- **THEN** the step's `neq` configuration is restored

#### Scenario: Apply rollback never loses a legacy invalid filter
- **GIVEN** a patch set that deletes a stored `neq` filter step and contains a later edit that fails
- **WHEN** the patch set is applied and rolls back
- **THEN** the deleted step is re-created with its `neq` configuration and no edit is reported unrecoverable

#### Scenario: Unchanged config echoed on update is accepted
- **GIVEN** a stored `filter` step with operator `neq`
- **WHEN** a step update sends `enabled: false` together with the step's stored config unchanged
- **THEN** the update succeeds

#### Scenario: A flat config sent to update an empty filter is rejected
- **GIVEN** a stored `filter` step whose config is `{"combinator":"AND","conditions":[]}`
- **WHEN** a step update sends the config `{"field":"status","operator":"!=","value":"x"}`
- **THEN** the response status is 422 and the stored config is unchanged

#### Scenario: Duplicating a legacy invalid filter is refused
- **GIVEN** a stored `filter` step with operator `neq`
- **WHEN** the step is duplicated
- **THEN** the response status is 422 naming `conditions[0].operator`

#### Scenario: Untouched stored invalid filter does not block a draft re-save
- **GIVEN** a stored `filter` step whose config uses operator `neq`, written before this rejection existed
- **WHEN** the owner saves a draft of that pipeline that changes a different step and leaves the filter untouched
- **THEN** the save succeeds and the stored filter config is unchanged

#### Scenario: Editor drafts are still accepted
- **WHEN** a `filter` step is written with `{"combinator":"AND","conditions":[{"field":"","operator":"=","value":""}]}`
- **THEN** the write succeeds
