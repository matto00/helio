## MODIFIED Requirements

### Requirement: SourceTypeToggle renders from the registry
The Add Source modal's source-type picker SHALL render one tile per connector brand from a
`GET /api/connector-brands`-backed list rather than a hardcoded set, and SHALL NOT request `GET /api/connector-types`.
For the current kinds it SHALL render 7 tiles in the same order, with the same labels, as the pre-change button row.
The selection SHALL be a brand id; the source kind (and so the form shown) SHALL be the selected brand's kind, so
choosing a tile shows the same form the matching button showed. The picker SHALL be mounted once for the configure
step, above the name field and the kind-specific form, so changing the selection never remounts it or loses focus.
Until the list loads, or if the fetch fails, the picker SHALL render a fallback list identical to the brand registry's
current entries, so it never renders empty.

#### Scenario: Toggle renders the same options as before for existing kinds
- **WHEN** `AddSourceModal` opens and the brand list has loaded
- **THEN** the picker renders exactly 7 tiles, in the order REST API, CSV File, Manual, SQL Database, Text/Markdown,
  PDF, Image, with those labels

#### Scenario: Choosing a tile selects the same source kind as before
- **WHEN** the user chooses the "SQL Database" tile
- **THEN** the modal shows the SQL source form, exactly as choosing the "SQL Database" button did before this change

#### Scenario: Arrowing across form layouts keeps focus
- **WHEN** focus is on the checked "CSV File" tile and the user presses ArrowRight, then ArrowRight again
- **THEN** "Manual" and then "SQL Database" become checked in turn, the matching form shows each time, and focus stays
  on the newly checked tile

#### Scenario: Fetch failure keeps the fallback tiles
- **WHEN** `GET /api/connector-brands` fails
- **THEN** the picker still renders the 7 fallback tiles and stays usable

### Requirement: GET /api/connector-types returns the registry
The backend SHALL expose `GET /api/connector-types` in the authenticated route tree, returning a JSON
array where each element carries `kind`, `displayName`, `supportsIncremental`, `authKind`, `transport`, and
`requiredFields` (an array of `{ name, label, secret }` objects) — one element per
`ConnectorRegistry.all` entry, in registry order. `transport` SHALL be one of `http`, `sql`, `file`, `manual`
(`rest_api` is `http`; `sql` is `sql`; `csv`, `text`, `pdf` and `image` are `file`; `dataset` is `manual`). The
response SHALL NOT include any credential or secret field value, only field descriptors. Every other field keeps its
pre-change value. The route previously served at `GET /api/connectors`; that path is freed for a future entity
endpoint and no longer serves this response.

#### Scenario: Authenticated client fetches the registry
- **WHEN** an authenticated client sends `GET /api/connector-types`
- **THEN** the response is `200 OK` with a JSON array of 7 entries, each including `requiredFields`
  descriptors and a `transport`, with no secret values present anywhere in the payload

#### Scenario: Existing fields are unchanged
- **WHEN** the 7 entries are compared with the pre-change response
- **THEN** `kind`, `displayName`, `supportsIncremental`, `authKind` and `requiredFields` are identical for every entry

#### Scenario: Unauthenticated request is rejected
- **WHEN** a client sends `GET /api/connector-types` without a valid session/token
- **THEN** the response is `401 Unauthorized`, matching the existing authenticated-route-tree
  behavior for sibling endpoints

### Requirement: list_connector_types MCP tool
The MCP server SHALL expose a `list_connector_types` read tool (`helio-mcp/src/tools/read.ts` +
`helioApi.ts`) that calls `GET /api/connector-types` and returns the response verbatim as the tool
result, following the existing `guarded(() => api.xxx())` pass-through pattern used by the other read
tools. Its description SHALL name the `transport` field. The tool was previously named `list_connectors`; that name
is retired.

#### Scenario: Agent enumerates connectors before creating a source
- **WHEN** an agent calls `list_connector_types`
- **THEN** the tool returns the same 7-entry registry payload the HTTP endpoint returns, including
  each kind's `requiredFields` and `transport`, so the agent can determine what a `create_*_data_source` call needs
  before calling it
