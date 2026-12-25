## Why

`POST /api/sources` and `PATCH /api/data-sources/:id` with `config` answer an envelope that holds the inferred column list twice: in `source.inferredSchema` and in `inferredSchema.fields`. On the widest measured reply (656,710 columns) that is about 117 MiB, half of it redundant on the wire and in the client's parse.

## What Changes

- When the envelope carries `inferredSchema`, the column list is sent there only and `source.inferredSchema` is `[]`. When it does not (a failed read, a tuning-only edit), `source.inferredSchema` keeps the source's list, as today.
- The web client's create and edit services put the envelope's list back onto the returned `source`, so nothing above the service layer sees a source with a missing list.
- The JSON schema, the API-contract skill, the specs and the shared wire fixture state and pin the rule.
- Not changed: every other response that carries a source (list, refresh, the apply bodies, a name-only PATCH), helio-mcp behaviour, the memory accounting, the database.

## Capabilities

### New Capabilities

None.

### Modified Capabilities

- `fetch-error-envelope`: the envelope on the wire carries the column list once.
- `source-config-edit`: the config-edit answer follows the same rule.
- `source-read-limits`: the streamed create envelope is no longer byte-identical to HEL-2215's: it carries the list once.

## Impact

Backend `SchemaShells.created` and `SourceRoutes` (the BigQuery, GCS and S3 creates join the streamed path); frontend `features/sources/services`; `schemas/sources/create-source-response.schema.json`; `.claude/skills/helio-api-contract/SKILL.md`; `shared-test-fixtures/source-config-edit/`; helio-mcp tests and one type comment (no behaviour change, no MCP deploy).
