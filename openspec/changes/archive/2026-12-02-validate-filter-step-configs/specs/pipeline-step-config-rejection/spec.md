## ADDED Requirements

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
