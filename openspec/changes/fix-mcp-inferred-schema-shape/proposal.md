## Why

helio-mcp types a listed data source's `inferredSchema` as `{fields, pagingNotice?}` and `get_workspace_context` reads
`inferredSchema.fields`. The backend list protocol (`DataSourceProtocol.scala`, every `*SourceResponse` variant) and the
JSON Schema contract both type it as a plain array. If the wire really is an array, every agent sees an empty schema
for every source (full mode `inferredSchema: []`, concise mode `inferredSchemaFieldCount: 0`), so agents author
pipelines and Outputs blind. No test caught it because every helio-mcp fixture was hand-written in the wrong shape.

## What Changes

- Probe a real lane backend: create each creatable source type and record the `inferredSchema` wire shape on
  `GET /api/data-sources`. The probe decides which side is wrong; if it is the backend/schema, the run escalates
  before implementing (public contract change).
- Expected outcome (helio-mcp is wrong): type a listed source's `inferredSchema` as an array of fields and read it
  as such in `get_workspace_context` (full and concise). The create/infer envelope (`InferredSchemaResponse
  {fields, pagingNotice}`) stays as it is.
- Add a backend-generated wire fixture of a source list whose sources carry a non-empty inferred schema, written by a
  server-side seam spec, and a helio-mcp test that reads it and fails if helio-mcp's reading drifts.
- Record `get_workspace_context` output before and after, concise and full.

## Capabilities

### New Capabilities

### Modified Capabilities
- `mcp-data-source-tools`: adds a requirement that the workspace context reports each source's inferred schema
  exactly as the source list carries it.

## Impact

- `helio-mcp/src/types.ts`, `helio-mcp/src/context.ts`, helio-mcp tests and the `contextBudgetFixture` input shape.
  `__golden__` outputs are expected to stay byte-identical.
- New backend test spec and a `shared-test-fixtures/` fixture. No production backend code, no schema change, no
  migration (all unless the probe contradicts the expectation, which escalates).

## Non-goals

- Changing the create/infer response body or its `pagingNotice` relay (`helioApi.ts`), which HEL-547 is editing.
- Deploying helio-mcp (owner-only).
