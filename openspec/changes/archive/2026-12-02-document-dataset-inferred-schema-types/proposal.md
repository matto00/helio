## Why

Agents read a dataset source's column types from `inferredSchema` (list_data_sources, get_workspace_context) and see
`float`/`string` for columns they declared `integer`/`timestamp` (HEL-1771, HEL-1942). This is spec-mandated, not a
bug: `openspec/specs/schema-inference/spec.md:295` requires `inferredSchema` to report the materialized type
(`PipelineRowJson.staticColumnRuntimeType`), because pipeline analysis reads it as the root schema and the engine
materializes JSON numbers as `Double` and timestamps as `String` (`:337`). Nothing an agent reads says so; the owner
ruled docs-only (2026-12-02).

## What Changes

- helio-mcp tool descriptions of `get_workspace_context`, `create_data_source`, `get_dataset_schema` and
  `list_data_sources` state that `inferredSchema` is the materialized type and that declared types come from
  `get_dataset_schema` (`GET /api/data-sources/:id/schema`).
- `schemas/sources/data-source.schema.json` description says the same.
- A helio-mcp test pins the text in all four tool descriptions; a test pins the JSON-schema description.
- A saved-body live repro is recorded as run evidence.

## Capabilities

### New Capabilities

### Modified Capabilities
- `mcp-data-source-tools`: adds a requirement that agent-facing descriptions state the materialized-vs-declared
  type distinction.

## Impact

helio-mcp `src/tools/read.ts`, `src/tools/write.ts` (descriptions only), new test; `schemas/sources/data-source.schema.json`
(description only). No backend code, no wire shape, no migration. MCP redeploy is the owner's.

## Non-goals

- Changing `inferredSchema` to declared types, or the stored `inferred_schema` value (owner ruled against).
- Changing `get_workspace_context`'s output shape or the HEL-1940 seam fixture.
