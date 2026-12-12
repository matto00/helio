# conversational-refinement Specification

## Purpose
A backend endpoint that grounds Claude in a live dashboard or pipeline's real current state plus
workspace-wide context and panel capabilities, and returns a `PatchSet` already proven valid via the
apply path's own checks — never applying it, so a conversational refinement can be reviewed before
anything is written.

## Requirements

### Requirement: A refinement turn SHALL ground Claude in the target's real current live state
`POST /api/refinements` SHALL fetch the referenced dashboard's panels or pipeline's steps directly
from the database before calling Claude, and SHALL include their real current ids/fields in the
prompt — never a cached or client-supplied snapshot.

#### Scenario: A dashboard refinement grounds in its current panels
- **WHEN** `POST /api/refinements` is called with `target: {kind: "dashboard", id: <id>}`
- **THEN** the grounding assembled for Claude reflects that dashboard's panels as they exist in the
  database at call time, including each panel's real id

#### Scenario: A pipeline refinement grounds in its current steps
- **WHEN** `POST /api/refinements` is called with `target: {kind: "pipeline", id: <id>}`
- **THEN** the grounding assembled for Claude reflects that pipeline's steps as they exist in the
  database at call time, including each step's real id

### Requirement: Grounding SHALL include workspace context and panel capabilities, not just the target's own state
The grounding assembled for Claude SHALL include workspace-wide pipeline-output DataTypes (via
`WorkspaceContextService`, HEL-345) and their panel-capability menus (via `PanelCapabilityService`,
HEL-365), in addition to the target dashboard/pipeline's own current state.

#### Scenario: A refinement that adds a not-yet-bound DataType can succeed
- **WHEN** a refinement message asks to add a panel bound to a pipeline-output DataType not currently
  used by any panel on the target dashboard
- **THEN** the grounding assembled for that call includes that DataType and its panel capabilities, so
  the returned `PatchSet` can reference it

### Requirement: A returned PatchSet SHALL already be proven valid via the apply path's own checks
The service SHALL run the parsed `PatchSet` through `PatchSetPreviewService.preview` before returning
it, and SHALL never return a patch set that `preview` itself would reject.

#### Scenario: A successful response is preview-clean
- **WHEN** `POST /api/refinements` returns `200` with a `PatchSet`
- **THEN** calling `POST /api/patch-sets/preview` with that exact patch set and the same user
  succeeds (does not reject any edit)

#### Scenario: A model output that fails preview validation is repaired once, then rejected
- **WHEN** Claude's parsed response, run through `PatchSetPreviewService.preview`, is rejected
- **THEN** exactly one repair round-trip is attempted; a second rejection returns `422`

### Requirement: The endpoint SHALL never write to any resource it references
Neither a successful nor a failed call to `POST /api/refinements` SHALL create, update, or delete any
dashboard, panel, pipeline, pipeline step, data source, or data type row.

#### Scenario: A call that produces a valid PatchSet writes nothing
- **WHEN** `POST /api/refinements` returns `200` with a `PatchSet`
- **THEN** every resource named in that patch set is byte-for-byte unchanged in the database

### Requirement: A missing or inaccessible target SHALL be rejected before any Claude call
`target.id` SHALL be resolved and ownership/ACL-checked before the first Claude call for that turn.

#### Scenario: A nonexistent or foreign-owned target is rejected up front
- **WHEN** `POST /api/refinements` is called with a `target.id` that does not exist, or is not
  accessible to the caller
- **THEN** the call is rejected (not found) and no Claude call is made

### Requirement: Grounding for join, pivot, window, and unpivot step edits SHALL include a worked, decoder-verified example
The grounding assembled for a `pipelineStep` refinement edit SHALL include a worked UPDATE example for each of `join`, `pivot`, `window`, and `unpivot` whose `patch.config` shape has been verified (by an automated test) to decode via that step kind's real config decoder into a non-empty, correctly-populated config. The `join` worked example SHALL use the discriminated `secondaryInput` shape; the legacy flat `rightDataSourceId` field SHALL NOT appear in any worked example.

This is a prompt-grounding guarantee, not a decoder-level one: it makes a correctly-shaped edit available to the model for each kind, verified by regression test; it does NOT guarantee the model always uses it.

#### Scenario: The join worked example decodes to a fully-populated JoinConfig
- **WHEN** the `join` worked UPDATE example is decoded through the real `join` config decoder
- **THEN** the resulting config's `secondaryInput`, `joinKey`, and `joinType` are all non-empty and match
  the example's intended values — never a silently-defaulted empty input or `"inner"`
- **AND** `secondaryInput` is a well-formed discriminated object, not a legacy flat field

#### Scenario: The pivot worked example decodes to a fully-populated PivotConfig
- **WHEN** the `pivot` worked UPDATE example is decoded through the real `pivot` config decoder
- **THEN** the resulting config's `index` is non-empty and `column`/`values`/`agg` all match the example's
  intended values — never silently defaulted

#### Scenario: The unpivot worked example decodes to a fully-populated UnpivotConfig
- **WHEN** `RefinementEditShapeSpec` decodes the `unpivot` worked UPDATE example through
  `UnpivotConfig.decode`
- **THEN** the resulting config's `idVars` and `valueVars` are non-empty and match the example's intended
  columns

#### Scenario: The window worked example decodes to a fully-populated WindowConfig
- **WHEN** `RefinementEditShapeSpec` decodes the `window` worked UPDATE example through
  `WindowConfig.decode`
- **THEN** the resulting config's `orderBy` and `partitionBy` both reflect every intended entry — no entry
  is silently dropped by a shape mismatch

### Requirement: A refinement patch set SHALL reach only hosts the user saved or typed

Before any preview or dry run, every inline `rest_api` or `sql` root of a `pipeline` create edit in a refinement patch
set SHALL be checked against the hosts the user owns (their saved connectors, `rest_api` sources and `sql` sources) and
the hosts the user typed in their own messages of that refinement conversation (the current message and the messages
of earlier successful turns). Text the server adds to the model conversation (grounding, repair prompts, earlier model
output) SHALL NOT count as typed by the user. A root whose host
is neither SHALL be refused, and no request or connection SHALL be made to it. A root that references a saved source
by `sourceId` is not subject to this check.

#### Scenario: An injected host makes no request
- **WHEN** the model's patch set creates a pipeline with an inline `rest_api` root whose URL host the user never typed
  and does not own
- **THEN** no request is sent to that host, and the patch set is not returned as valid

#### Scenario: An injected SQL host makes no connection
- **WHEN** the model's patch set creates a pipeline with an inline `sql` root whose host and port the user never typed
  and does not own
- **THEN** no connection is opened to that host

#### Scenario: A typed host is admitted
- **WHEN** the user's own refinement message contains the URL the inline `rest_api` root uses
- **THEN** the preview runs as before

#### Scenario: A saved host is admitted
- **WHEN** the inline root's host and port match one of the user's saved sources or connectors
- **THEN** the preview runs as before

### Requirement: A refinement patch set SHALL NOT disable SQL TLS verification without the user's own request

An inline `sql` root of a `pipeline` create edit in a refinement patch set whose `tlsMode` is present, non-null and not
`"verify"` SHALL be refused before any connection or preview unless the user asked to turn TLS verification off in
their own messages of that refinement conversation, under the same consent rule the in-app assistant uses.

#### Scenario: The user did not ask
- **WHEN** the model's patch set carries an inline `sql` root with `tlsMode: "insecure"` and no user message asked for it
- **THEN** no connection is opened and the patch set is not returned as valid

#### Scenario: The user asked
- **WHEN** the user's own refinement message asks to use insecure TLS for that source and the host is admitted
- **THEN** the preview runs as before

### Requirement: A refused refinement root SHALL use the existing repair and error path

A host or TLS refusal SHALL be treated like any other preview validation failure: it is sent to the model as the one
repair round, and if the repaired patch set is still refused the request fails with the existing `422`
invalid-proposal error. A refusal SHALL carry two texts. The text sent to the model in the repair round SHALL say which
root was refused and why, and MAY name the refused host and port. The text in the `422` error, which the refinement
drawer shows the user verbatim, SHALL address the user in the second person, SHALL tell the user how to proceed
(include the address in their own message, use a saved source, or ask for insecure TLS in their own message), and SHALL
NOT name any host or port. Neither text SHALL instruct anyone to ask the user or to run a connection test, and neither
SHALL include a URL path, query, header, body, credential or database name; for an inline `sql` root that means none of
its `database`, `user` or `password` values, and a TLS refusal names no host in either text.

#### Scenario: A grounding-only host is refused
- **WHEN** a host appears only in a saved resource's name or description that the server put in the model's context,
  and the user never typed it
- **THEN** an inline root using it is refused and no request is made

#### Scenario: A repaired patch set drops the injected host
- **WHEN** the first patch set is refused for its host and the repaired one has no inline root
- **THEN** the repaired patch set is returned as valid

#### Scenario: A refused SQL root's message carries no connection values
- **WHEN** an inline `sql` root is refused, for its host or for `tlsMode` without consent
- **THEN** the refusal text, and the `422` body the user sees, contain none of that root's `database`, `user` or
  `password` values, and the TLS refusal contains no host

#### Scenario: The user-facing refusal is second person and names no host
- **WHEN** an inline `rest_api` or `sql` root is refused for its host, or an inline `sql` root for `tlsMode`, in both
  the first and the repaired patch set
- **THEN** the `422` body addresses the user as "you", names no host or port and no edit or root path, and tells the
  user how to proceed

#### Scenario: The model's repair text still names the refused host
- **WHEN** the first patch set is refused for its host
- **THEN** the repair round sent to the model names the refused host and port, so a repaired set that repeats the same
  host is refused again and no request is made to it
