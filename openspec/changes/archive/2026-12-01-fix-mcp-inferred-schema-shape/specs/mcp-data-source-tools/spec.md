## ADDED Requirements

### Requirement: Workspace context reports each source's inferred schema from the list wire shape
`get_workspace_context` SHALL read each data source's `inferredSchema` in exactly the shape `GET /api/data-sources`
sends it, and SHALL report every inferred field: in full mode as `inferredSchema: [{name, type}]` (one entry per wire
field, in wire order, `type` taken from the field's `dataType`), and in concise mode as `inferredSchemaFieldCount`
equal to the number of wire fields. A source whose list entry carries no inferred fields SHALL report `[]` (full) or
`0` (concise). This reading SHALL be pinned by a test over a backend-generated list fixture, never a hand-written one.

#### Scenario: A source with inferred fields shows them to the agent
- **WHEN** the source list carries a source whose `inferredSchema` holds two fields `a` (string) and `b` (integer)
- **THEN** full-mode `get_workspace_context` reports that source's `inferredSchema` as
  `[{name: "a", type: "string"}, {name: "b", type: "integer"}]` and concise mode reports `inferredSchemaFieldCount: 2`

#### Scenario: A source with no inferred fields
- **WHEN** the source list carries a source whose `inferredSchema` is empty
- **THEN** full mode reports `inferredSchema: []` and concise mode reports `inferredSchemaFieldCount: 0`

#### Scenario: helio-mcp's reading drifts from the wire
- **WHEN** helio-mcp's reading of a listed source's `inferredSchema` no longer matches the backend-generated fixture's
  shape
- **THEN** the seam test fails
