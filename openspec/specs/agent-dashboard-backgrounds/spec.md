# agent-dashboard-backgrounds Specification

## Purpose
Lets agents set, keep and clear a dashboard's background canvas through helio-mcp and dashboard proposals, under the
same validation and upload-ownership rule as the PATCH route.

## Requirements

### Requirement: MCP update_dashboard sets and clears the canvas

helio-mcp's `update_dashboard` SHALL accept, inside `appearance`, an optional `canvas` whose shape is exactly
`schemas/dashboards/dashboard-appearance.schema.json#/$defs/canvas` (gradient, texture or image), or `canvas: null`
to clear it, and SHALL send it to `PATCH /api/dashboards/:id` unchanged. Validation and the upload-ownership check
SHALL be the server's; the tool SHALL surface a server refusal as a tool error.

#### Scenario: Each kind is set

- **WHEN** an agent calls `update_dashboard` with an appearance carrying a gradient, a texture or an image canvas
  owned by the dashboard owner
- **THEN** the PATCH body's `canvas` equals the supplied canvas and the returned dashboard carries it

#### Scenario: Explicit clear

- **WHEN** an agent calls `update_dashboard` with `appearance.canvas: null`
- **THEN** the PATCH body's appearance has no `canvas` and the stored canvas is removed

#### Scenario: Foreign upload refused through MCP

- **WHEN** an agent calls `update_dashboard` with an image canvas naming an upload the dashboard owner does not own
- **THEN** the tool returns an error carrying the server's `400` message naming `uploadId`, and the stored
  appearance is unchanged

### Requirement: Colour-only MCP updates keep the canvas

An `update_dashboard` call whose `appearance` omits the `canvas` key SHALL keep the dashboard's current canvas: the
tool SHALL read the dashboard's current appearance and resend its canvas with the new colours. The tool description
SHALL state this, and that `canvas: null` clears it.

#### Scenario: Colours change, background stays

- **WHEN** a dashboard has a gradient canvas and an agent calls `update_dashboard` with only `background` and
  `gridBackground`
- **THEN** the stored canvas is still that gradient and the colours are the new ones

#### Scenario: Name-only update

- **WHEN** an agent calls `update_dashboard` with only `name`
- **THEN** no appearance is sent and the stored appearance, canvas included, is unchanged

### Requirement: Dashboard proposals carry an appearance

`DashboardProposal` SHALL accept an optional `appearance` `{background, gridBackground, canvas?}`. Validate
(`POST /api/dashboards/validate-proposal`, the authoring path and the dashboard half of a combined proposal) SHALL
decode it with the PATCH route's canvas decoder and run the PATCH route's upload-ownership check against the user the
dashboard will be created for. Apply SHALL persist it through `DashboardService.update`. A refusal SHALL be a `400`
with the PATCH route's message, and SHALL create nothing. A proposal without `appearance` SHALL behave exactly as
before.

#### Scenario: Proposal with each kind

- **WHEN** a proposal carries an appearance with a gradient, texture or own-upload image canvas and is applied
- **THEN** the created dashboard's appearance equals the proposal's

#### Scenario: Foreign upload refused through a proposal

- **WHEN** a proposal's image canvas names an upload the caller does not own
- **THEN** validate-proposal and apply-proposal each answer `400` with the PATCH route's `uploadId` message, and
  apply creates no dashboard and no panel

#### Scenario: Malformed canvas refused at validate

- **WHEN** a proposal's canvas has an unknown kind or a stop count outside 2..3
- **THEN** validate-proposal answers `400` naming the field, with the PATCH route's message

#### Scenario: Workspace assistant proposal

- **WHEN** the workspace assistant's `propose_dashboard` tool is called with an appearance naming a foreign upload
- **THEN** it is refused by the same validate, with the same message

### Requirement: In-app proposal review keeps the appearance

When a proposal carrying an `appearance` is accepted in the in-app review (dashboard or combined), the client SHALL
send that `appearance` unchanged to apply, and SHALL send no `appearance` key when the proposal has none. The review
SHALL show one plain line saying the proposal includes a custom background.

#### Scenario: Accept forwards the background

- **WHEN** a user accepts a reviewed proposal that carries an appearance with a canvas
- **THEN** the apply request's `appearance` deep-equals the proposal's and the created dashboard has that background

### Requirement: Colour-only keep-read fails closed

The keep-read SHALL find the dashboard by paging the dashboards list record until the id is found or the list ends,
and SHALL NOT call the export route. When the dashboard is not found, the tool SHALL return an error and send no PATCH.

#### Scenario: Dashboard beyond the first page

- **WHEN** the target dashboard is on the second page of the list and the call changes only colours
- **THEN** its canvas is resent and kept

#### Scenario: Dashboard not found

- **WHEN** the keep-read does not find the dashboard
- **THEN** the tool returns an error and no PATCH is sent

### Requirement: Patch-set appearance edits are undoable for every kind

A refinement patch-set `dashboard` update whose appearance carries a canvas of any kind SHALL be previewed, applied
and undone through the existing patch-set paths, applying the PATCH route's ownership check, and undo SHALL restore
the prior canvas (or its absence).

#### Scenario: Apply then undo

- **WHEN** a patch-set sets a canvas of each kind on a dashboard and is then undone
- **THEN** after apply the canvas is the new one and after undo it is the prior one

#### Scenario: Foreign upload refused in a patch-set

- **WHEN** a patch-set's dashboard update names an upload the dashboard owner does not own
- **THEN** apply answers `200` with a `failure` naming `uploadId` and no `applicationId`, and nothing in the set is written (the set is rolled back)

### Requirement: Canvas wire seam between helio-mcp and the server

helio-mcp's canvas input schema SHALL accept every fixture in `shared-test-fixtures/dashboard-background/` that
carries a canvas and send it byte-equal, and SHALL reject what the server's schema rejects for the kind, key and
stop-count rules.

#### Scenario: Fixtures round-trip

- **WHEN** each fixture canvas is passed to helio-mcp's `update_dashboard` input schema and handler
- **THEN** it parses, and the outgoing PATCH body's canvas deep-equals the fixture
