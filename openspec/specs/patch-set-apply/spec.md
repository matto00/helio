# patch-set-apply Specification

## Purpose
Applies a reviewed `PatchSet` (HEL-403) atomically — pre-validating every edit's target access and
embedded cross-resource references before any mutation, applying each via the existing
per-resource services only, and rolling back every already-applied edit on failure — the mutation
primitive the conversational-refinement diff-preview and undo work builds on.

## Requirements

### Requirement: PatchSetApplyService applies edits atomically
A pipeline `create` edit target SHALL carry `roots` in place of a scalar `sourceDataSourceId`. Prior-state and resulting-state capture for such an edit SHALL record the full root set, so an undo restores every root rather than a single source binding.

#### Scenario: Undo of a two-root pipeline create removes both roots
- **WHEN** a patch set that created a two-root pipeline is undone
- **THEN** the pipeline, both roots, and their steps and Outputs are removed

#### Scenario: A mixed patch set applies cleanly
- **WHEN** `apply` is called with a panel-update edit, a panel-delete edit, and a dashboard-update
  edit, all pre-validating successfully
- **THEN** all three edits are applied in order and the response reports each as `applied`

#### Scenario: An invalid edit changes nothing
- **WHEN** `apply` is called with a patch set whose second edit targets a nonexistent or
  not-accessible resource
- **THEN** no edit is applied — every resource named in the patch set is unchanged

#### Scenario: An editor grantee's update edit is accepted, matching the real PATCH route
- **WHEN** `apply` is called with a panel-update edit targeting a panel on a dashboard the caller
  has Editor (not Owner) access to
- **THEN** pre-validation accepts the edit — the same outcome `PATCH /api/panels/:id` would give
  that caller

#### Scenario: An editor grantee's dashboard-delete edit is rejected, matching the real DELETE route
- **WHEN** `apply` is called with a dashboard-delete edit targeting a dashboard the caller has
  Editor (not Owner) access to
- **THEN** pre-validation rejects the edit — dashboard delete is owner-only, unlike dashboard
  update, and `DELETE /api/dashboards/:id` would reject that same caller with the same access
  denial

### Requirement: Pre-validation also authorizes resources referenced inside a patch, not only the top-level target
Pre-validation SHALL also authorize a SECOND, separately-owned resource referenced from inside an
edit's `patch`/`createPatch`, wherever its real create/update path also authorizes one — not defer
that check to forward-apply time. This covers: `panel` `create` (`dashboardId`), `pipeline`
`create` (`sourceDataSourceId`), `panel` `update`/`create` (`outputId`/`metricId`, when present
in the config patch), and `pipelineStep` `update` **and `create`** (a
`JoinConfig`/`UnionConfig`/`LookupConfig`'s `secondaryInput`, when it is `source`-kind and
present). `create` is enumerated here on the same footing as `update`: the check does not become
optional, or move to forward-apply time, because the referencing step does not exist yet.

For a `pipelineStep` `update` or `create`, "present" SHALL mean a `source`-kind `secondaryInput` with a non-empty `dataSourceId`, uniformly across all three config types. An empty `dataSourceId` is an incomplete draft rather than a reference to an inaccessible resource, and SHALL NOT trigger the ownership lookup or its `404` — matching the create/update route behavior these checks exist to mirror. A `lane`-kind `secondaryInput` references a node in the same pipeline and SHALL NOT trigger a data-source ownership lookup at all; it SHALL instead be validated for same-pipeline membership and acyclicity. The legacy flat fields SHALL NOT appear in this contract, and a patch set supplying one SHALL be rejected with a named error rather than coerced.

#### Scenario: A pipelineStep-update edit referencing a foreign-owned source-kind input is rejected
- **WHEN** a patch set includes a `pipelineStep` update edit whose `secondaryInput` is `source`-kind naming a data source the caller does not own
- **THEN** pre-validation rejects the whole patch set before any edit mutates anything

#### Scenario: A pipelineStep-update edit with an empty dataSourceId is not rejected
- **WHEN** a patch set includes a `pipelineStep` update edit whose `source`-kind `secondaryInput` has an empty `dataSourceId`
- **THEN** pre-validation performs no ownership lookup for that id and does not reject the patch set on its account

#### Scenario: A lane-kind secondary input performs no data-source lookup
- **WHEN** a patch set includes a `pipelineStep` update edit whose `secondaryInput` is `lane`-kind naming a step in the same pipeline
- **THEN** pre-validation performs no data-source ownership lookup and does not reject the patch set on that account

#### Scenario: A patch set carrying a legacy flat field is rejected
- **WHEN** a patch set supplies a `pipelineStep` edit whose config contains `rightDataSourceId`
- **THEN** apply fails with a named error identifying the invalid config shape, and no step is created or updated

#### Scenario: A panel-create edit referencing an inaccessible dashboard is rejected pre-apply
- **WHEN** a patch set includes a panel-create edit whose decoded `dashboardId` names a dashboard
  the caller has no ownership or sharing grant on
- **THEN** pre-validation rejects the whole patch set, and no other edit in the set is applied —
  including a preceding panel-delete edit that would otherwise have already succeeded

#### Scenario: A panel-update edit binding to an owned companion DataType is rejected pre-apply
- **WHEN** a patch set includes a panel-update edit whose config patch sets `outputId` to a
  DataType the caller OWNS but which is a companion (non-pipeline-output) type
- **THEN** pre-validation rejects the whole patch set before any edit mutates anything — mirroring
  `rejectCompanionBinding`'s real rule exactly: a foreign-owned or nonexistent `outputId` is NOT
  rejected by this specific check (it passes through unchanged, matching
  `PanelService.update`'s own documented behavior); only an OWNED companion-type binding is

#### Scenario: A panel-update edit referencing a foreign-owned metricId is rejected pre-apply
- **WHEN** a patch set includes a panel-update edit whose config patch sets `metricId` to a metric
  the caller does not own (or that doesn't resolve at all)
- **THEN** pre-validation rejects the whole patch set before any edit mutates anything — unlike
  `outputId`, `rejectUnresolvableMetric` DOES actively reject a foreign/nonexistent reference

#### Scenario: A pipelineStep-update edit referencing a foreign-owned join right-source is rejected
- **WHEN** a patch set includes a `pipelineStep` update edit whose `JoinConfig.secondaryInput` is source-kind
  naming a data source the caller does not own
- **THEN** pre-validation rejects the whole patch set before any edit mutates anything

#### Scenario: A pipelineStep-update edit with an empty second-source id is not rejected
- **WHEN** a patch set includes a `pipelineStep` update edit whose `JoinConfig`/`UnionConfig`/`LookupConfig`
  `secondaryInput` is source-kind with an empty `dataSourceId`
- **THEN** pre-validation performs no ownership lookup for that id and does not reject the patch
  set on its account

#### Scenario: A pipelineStep-create edit referencing a foreign-owned source-kind input is rejected
- **WHEN** a patch set includes a `pipelineStep` create edit whose `secondaryInput` is `source`-kind naming a data source the caller does not own
- **THEN** pre-validation rejects the whole patch set before any edit mutates anything, rather than deferring the refusal to the step-creation call

#### Scenario: A pipelineStep-create edit with an empty dataSourceId is not rejected
- **WHEN** a patch set includes a `pipelineStep` create edit whose `source`-kind `secondaryInput` has an empty `dataSourceId`
- **THEN** pre-validation performs no ownership lookup for that id and does not reject the patch set on its account

### Requirement: A failure rolls back every already-applied edit
When an edit fails partway through an otherwise-pre-validated apply, `PatchSetApplyService` SHALL
walk the edits already applied, in reverse order, compensating each: a `create` is undone by
deleting the created resource; an `update` is undone by reapplying its captured full prior state
as a complete inverse update through the same per-resource service; a `delete` is compensated per
the per-kind rollback requirement below.

#### Scenario: A mid-set failure rolls back a mixed panel/dashboard patch set
- **WHEN** a patch set applies a panel update, then a panel delete, then a dashboard update that
  fails
- **THEN** the panel's earlier update is reverted, the deleted panel's content is recreated (under
  a new id — see the per-kind rollback requirement below), and the dashboard is unchanged, so
  every touched resource's CONTENT matches its state before `apply` was called

### Requirement: Create is rejected pre-validation where no viable path exists
`create` SHALL be rejected at pre-validation for `dataType` (no direct create API exists) and for
`output` (this change adds `EditTarget.parentId`, which makes an `output` create representable, but
does not implement or test one — an untested op is worse than a documented absence). A
dashboard-create edit whose decoded `patch` sets `ifExists` SHALL also be rejected — this contract
only ever creates, never idempotently returns an existing dashboard.

`pipelineStep` is **no longer** in this rejection list. The reason it was there — that no field on
`EditTarget` carried the new step's parent pipeline id — is resolved by `EditTarget.parentId` (see
`patch-set-contract`), so the premise of the rejection no longer holds and retaining it would reject
a path that now exists.

#### Scenario: A create edit targeting dataType is rejected
- **WHEN** `apply` is called with an edit whose `target.kind` is `dataType` and `op` is `create`
- **THEN** pre-validation rejects the whole patch set with a message naming the unsupported
  combination, and nothing is mutated

#### Scenario: A create edit targeting output is rejected
- **WHEN** `apply` is called with an edit whose `target.kind` is `output` and `op` is `create`
- **THEN** pre-validation rejects the whole patch set with a message naming the unsupported
  combination, and nothing is mutated

#### Scenario: A create edit targeting pipelineStep is accepted
- **WHEN** `apply` is called with an edit whose `target.kind` is `pipelineStep`, `op` is `create`,
  and `target.parentId` names a pipeline the caller may write
- **THEN** pre-validation accepts it and the step is created

#### Scenario: A pipelineStep create with no parentId is rejected
- **WHEN** `apply` is called with a `pipelineStep` create edit carrying no `target.parentId`
- **THEN** pre-validation rejects the whole patch set naming the missing parent, and nothing is mutated

#### Scenario: A dashboard create edit requesting ifExists is rejected
- **WHEN** `apply` is called with a dashboard-create edit whose `patch` includes
  `ifExists: "return"`
- **THEN** pre-validation rejects the whole patch set, and nothing is mutated

### Requirement: Delete-rollback is per-kind, and never silently overclaims success
Rolling back a `delete` edit for `panel` or `pipelineStep` SHALL recreate the resource's content
via the existing create path, reported as `recreated` with the new id (the original id is not
restored — no existing API accepts a caller-specified id). For `dashboard`/`dataSource`/
`dataType`/`pipeline`, delete-rollback SHALL be reported `unrecoverable` — no recreate is
attempted, since doing so would either be impossible (`dataType`) or require duplicating another
service's own multi-step composition rather than genuinely restoring cascaded state.

#### Scenario: A recreated delete-rollback reports the new id
- **WHEN** a panel delete is rolled back due to a later failure
- **THEN** the response marks that edit `recreated` and includes the newly-created panel's id,
  distinct from the original

#### Scenario: An unrecoverable delete rollback is reported, not hidden
- **WHEN** a patch set deletes a dataType, then a later edit fails, triggering rollback
- **THEN** the response marks the dataType-delete edit `unrecoverable` and includes the original
  failure — it never claims the dataType was restored

### Requirement: Prior-state capture is emitted in a shape a future undo path can consume
For every `update`/`delete` edit, `EditOutcome.priorState` SHALL carry the resource's full
pre-mutation state, serialized using that kind's EXISTING response shape (`PanelResponse`/
`DashboardResponse`/`DataSourceResponse`/`DataTypeResponse`/`PipelineSummaryResponse`/
`PipelineStepResponse`) — never a new, undo-specific format. `create`-op edits carry
`priorState = None`. This SHALL be populated independent of the edit's final `status`, including
for an `unrecoverable` delete-rollback, so a future undo path has the raw material to work from
even where this ticket's own rollback cannot fully restore the resource itself.

#### Scenario: An update edit's prior state matches the resource's existing response shape
- **WHEN** a panel-update edit is applied
- **THEN** its `EditOutcome.priorState` equals the same `PanelResponse` JSON shape
  `GET`/`PATCH /api/panels/:id` already returns, populated with the panel's state before the update

#### Scenario: A create edit has no prior state
- **WHEN** a panel-create edit is applied
- **THEN** its `EditOutcome.priorState` is absent/`None` — nothing existed before a create

#### Scenario: An unrecoverable delete's prior state is still captured
- **WHEN** a dataType-delete edit's rollback is reported `unrecoverable`
- **THEN** its `EditOutcome.priorState` still carries the dataType's pre-delete `DataTypeResponse`
  — prior-state capture does not depend on whether this ticket's own rollback can restore it

#### Scenario: A pipeline edit's prior state uses the joined summary shape
- **WHEN** a pipeline-update edit is applied
- **THEN** its `EditOutcome.priorState` equals the joined `PipelineSummaryResponse` shape
  (including `sourceDataSourceName`/`outputDataTypeName`), not merely the bare `Pipeline`
  id-only fields the ACL check alone would have read

### Requirement: Resulting-state capture is emitted for create/update and recreated-delete edits
`EditOutcome.resultingState` SHALL carry the resource's full post-mutation state for every
successful `create`/`update` edit and for a `recreated` delete-rollback, using the SAME per-kind
response shapes `priorState` uses. A plain (non-rolled-back) `delete`, and an `unrecoverable`
delete-rollback, SHALL carry `resultingState = None`.

#### Scenario: A create edit's resulting state includes the new resource
- **WHEN** a panel-create edit is applied
- **THEN** its `EditOutcome.resultingState` equals the created panel's `PanelResponse`, including
  its newly-minted id

#### Scenario: A plain delete edit has no resulting state
- **WHEN** a panel-delete edit is applied and never rolled back
- **THEN** its `EditOutcome.resultingState` is absent/`None` — the panel no longer exists

#### Scenario: A recreated delete-rollback's resulting state is the recreated resource
- **WHEN** a panel-delete edit is rolled back and reported `recreated`
- **THEN** its `EditOutcome.resultingState` equals the newly-recreated panel's `PanelResponse`

### Requirement: POST /api/patch-sets/apply
The backend SHALL expose `POST /api/patch-sets/apply`, accepting a `PatchSet` body and returning a
`PatchSetApplyResponse` with a per-edit outcome. The route SHALL be RLS-enforced: an edit targeting
a resource the caller cannot access is rejected during pre-validation, identically to the
corresponding existing PATCH/DELETE endpoint's own access rule.

#### Scenario: A cross-owner, no-grant edit is rejected pre-apply
- **WHEN** a patch set includes an edit targeting a resource the caller has no ownership or
  sharing grant on
- **THEN** the request is rejected before any mutation, with the same access-denial behavior the
  resource's own existing PATCH/DELETE route would give

### Requirement: A successful patch-set application SHALL be journaled with its prior state
`PatchSetApplyService.apply` SHALL persist an owner-scoped application record — every applied edit's
target kind, op, prior state, and resulting state — whenever the response reports no `failure`, and
SHALL persist nothing when a `failure` is present. The response SHALL carry an additive
`applicationId` field, present exactly when a record was journaled.

#### Scenario: A fully successful apply is journaled
- **WHEN** `POST /api/patch-sets/apply` returns a response with no `failure`
- **THEN** the response includes a new `applicationId`, and an owner-scoped application record
  exists containing every edit's target/op/prior/resulting state

#### Scenario: A partially rolled-back apply is not journaled
- **WHEN** `POST /api/patch-sets/apply` returns a response with a `failure` present (a mid-set edit
  failed and prior edits were compensated)
- **THEN** the response's `applicationId` is absent, and no application record is created

#### Scenario: A caller that ignores applicationId sees no behavior change
- **WHEN** `POST /api/patch-sets/apply` is called by a client that does not read the new
  `applicationId` field
- **THEN** every other field and every existing status code the response already returns is
  byte-for-byte unchanged from before this change

### Requirement: A journaled panel edit SHALL also capture a raw, unmaterialized config snapshot, journal-only
The journal SHALL, for a `panel` `update` edit only, additionally capture the panel's raw
(unmaterialized) post-apply config — the same value a bare, non-metric-resolving read of that panel
would return — distinct from the materialized `resultingState` already captured for every kind. This
raw config SHALL exist only in the journal, never as a field on `EditOutcome` or anywhere in the
`POST /api/patch-sets/apply` response body.

#### Scenario: A metric-bound panel's journaled raw config differs from its materialized response
- **WHEN** a panel edit updates a `OutputPanel` bound to `metricId`
- **THEN** the journal's raw config for that edit carries the panel's own stored field values, not
  the bound metric's currently-effective values that the same edit's materialized `resultingState`
  carries

#### Scenario: The raw config never appears on the apply response
- **WHEN** `POST /api/patch-sets/apply` successfully applies a panel update edit
- **THEN** the response's corresponding `EditOutcome` has exactly the same fields it had before this
  change — no raw-config field is present anywhere in the response body

### Requirement: Applying a pipeline-step patch preserves PipelineStep.enabled
Applying a patch-set operation that adds, removes, or modifies a `PipelineStep` SHALL preserve
that step's `enabled` field exactly as specified by the operation, with no implicit default —
fixing HEL-766, where `PatchSetApplyRollback`'s inverse builders (`fullPipelineStepInverse`,
`pipelineStepCreateRequestFromPrior`) omitted `enabled`, silently falling through to
`CreatePipelineStepRequest.enabled`'s `None` default.

#### Scenario: Modify-patch on a disabled step keeps it disabled after apply
- **WHEN** a patch-set modifies a `PipelineStep` that is currently `enabled: false` without an
  explicit `enabled` change
- **THEN** the step remains `enabled: false` after the patch is applied

### Requirement: A proposed patch set carries a server-minted proposalId

A patch set returned by refinement (`POST /api/refinements` and its continuation turns) and by the assistant's `propose_patch_set` tool
SHALL carry an optional top-level `proposalId`: a fresh UUID minted by the server for that proposal and stored with it
(refinement: the stored working patch set; assistant: the persisted `propose_patch_set` tool result, which the review
hand-off reads in place of any model-written value), so re-opening the same proposal (the refinement dialog, a reloaded
assistant conversation) yields the same id. A `proposalId` supplied by the model SHALL be discarded and replaced, and
SHALL never cause `propose_patch_set` to fail. The patch-set schema SHALL accept `proposalId` as an
optional string; a patch set without it SHALL remain valid.

#### Scenario: Refinement and the assistant mint a proposalId
- **WHEN** refinement returns a patch set, or the assistant's `propose_patch_set` captures one
- **THEN** that patch set carries a UUID `proposalId`, and the stored copy carries the same id

#### Scenario: The assistant hand-off uses the server-minted id after a reload
- **WHEN** an assistant conversation whose `propose_patch_set` call wrote its own `proposalId` is reloaded and its
  proposal is handed off to the review page
- **THEN** the handed-off patch set carries the server-minted `proposalId` from the stored tool result

#### Scenario: A model-supplied proposalId is replaced
- **WHEN** the model emits a patch set that already contains a `proposalId`
- **THEN** the returned patch set carries a different, server-minted `proposalId`

### Requirement: Apply refuses a proposal the caller already applied

When `POST /api/patch-sets/apply` receives a patch set with a `proposalId`, the server SHALL claim that id for the caller
before the first write, and SHALL refuse a later apply of a patch set with the same `proposalId` by
the same caller with HTTP 409, code `PATCH_SET_ALREADY_APPLIED`, applying and journaling nothing. Two concurrent applies
of the same `proposalId` SHALL result in at most one applied. An apply refused before any write (400/403/404/409 stale) or
whose every applied edit rolled back cleanly SHALL release the id; an apply that left any write in place (an
unrecoverable or recreated rollback, an error after a write) SHALL keep it. A `proposalId` that is not a UUID SHALL be rejected with 400. A patch set without a
`proposalId` SHALL be applied exactly as before. Undoing an application SHALL NOT release its `proposalId`: re-applying
requires a new proposal.

#### Scenario: A create-only proposal cannot be applied twice
- **WHEN** a create-only patch set with a `proposalId` is applied successfully and then applied again by the same user
- **THEN** the second apply answers 409 `PATCH_SET_ALREADY_APPLIED` and no second resource is created

#### Scenario: A failed apply does not consume the proposalId
- **WHEN** an apply of a patch set with a `proposalId` is refused as stale or rolls back, and the corrected state is
  applied again with the same `proposalId`
- **THEN** that apply succeeds

#### Scenario: Concurrent applies of one proposal apply once
- **WHEN** two applies of the same create-only patch set with one `proposalId` run concurrently for the same user
- **THEN** exactly one creates its resources and the other answers 409 `PATCH_SET_ALREADY_APPLIED`

#### Scenario: A patch set without proposalId is unaffected
- **WHEN** the same create-only patch set without a `proposalId` is applied twice
- **THEN** both applies succeed exactly as before this change

### Requirement: Review page shows an already-applied proposal as final

The patch-set review page SHALL keep a patch set's `proposalId` when it stamps fingerprints and applies, and on a 409
`PATCH_SET_ALREADY_APPLIED` SHALL show that the proposal was already applied, with no apply or re-preview action that
could submit it again.

#### Scenario: Re-entering an applied proposal
- **WHEN** a user re-enters an already-applied proposal from the refinement dialog or the assistant hand-off and accepts
- **THEN** the page states the proposal was already applied and offers no further apply

### Requirement: Applying and undoing Output creates with refs
Applying a patch set SHALL create each `output` create edit's Output in order, substitute its id for every later
`"$ref:<ref>"` that names it, and roll back every edit of the set if any edit fails; undoing the patch set SHALL delete
the created Outputs and panels.

#### Scenario: Apply then undo
- **WHEN** a patch set with an output create and a panel create bound by ref is applied and then undone
- **THEN** after apply the panel's config.outputId is the new Output's id, and after undo neither exists

#### Scenario: Mapped column missing at the node
- **WHEN** an output create maps a column that is not in its node's schema
- **THEN** preview and apply both fail with an error naming the column and the node, and nothing is written

#### Scenario: Output create on a node edited in the same set
- **WHEN** a patch set updates a step and also creates an Output at that step or a step downstream of it
- **THEN** preview fails naming the output create edit, and nothing is written

### Requirement: Rollback restores a stored-blank panel title as the default title

A blank title is not restorable under the panel PATCH rule. When a failed apply rolls back an update of a panel whose
captured prior title is empty or whitespace-only, the inverse update SHALL set the title to `"Untitled Panel"` (the
create/import default) and SHALL succeed rather than be refused. Every other captured field is restored exactly.

#### Scenario: Rollback after a later edit fails

- **WHEN** a patch set updates a panel whose stored title is `""`, and a later edit in the same apply fails
- **THEN** the rollback of the panel update succeeds and the panel's title is `"Untitled Panel"`
