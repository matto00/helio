## Why

A REST or SQL source's config is fixed once it is created: `PATCH /api/data-sources/:id` takes only `name`. A user
who forgets pagination, mistypes an endpoint, or needs a larger row cap must delete and recreate the source, and a
source a pipeline reads cannot even be deleted (HEL-989). HEL-1962 (per-source `rowCap`/`maxResponseBytes` edits)
is folded in by owner ruling.

## What Changes

- `PATCH /api/data-sources/:id` accepts an optional `config` merge-patch for `rest_api` and `sql` sources.
  Editable: REST `pagination`, `rateLimit`, `rowCap`, `maxResponseBytes`, `endpoint`, `method`, `queryParams`,
  `headers`, `body`, `bodyContentType`, `rootSelector`, `parameters`; SQL `rowCap`, `query`. An absent key is
  unchanged; `null` on a tuning key resets it to its default. The connector and the SQL connection fields stay
  create-only (`400` naming the field). Validation reuses the create validators.
- A change to a data-shaping field re-infers the schema; on a fetch failure the edit is saved, the old schema kept,
  and `fetchError` returned, as on create. Tuning-only edits never re-infer.
- The source detail panel gains an edit-settings form for REST and SQL sources, warning first when pipelines read
  the source.
- helio-mcp `update_data_source` accepts the same editable fields with the same bounds (no deploy).
- Refinement patch-sets stay name-only.

## Capabilities

### New Capabilities

- `source-config-edit`: editing an existing REST/SQL source's config: wire contract, merge semantics, validation,
  re-inference, secrets, access, and the source detail UI.

### Modified Capabilities

- `datasource-edit-delete`: the PATCH route is no longer rename-only.
- `source-read-limits`: limits can be changed on an existing source, through the same validation.
- `mcp-edit-in-place-tools`: `update_data_source` is no longer rename-only.

## Non-goals

- Changing a REST source's connector, or a SQL source's dialect, host, port, database, user or password.
- Editing CSV, static, text, pdf, image or dataset source config.
- Auto-running pipelines after an edit; optimistic concurrency between two simultaneous edits (last writer wins).
- Widening refinement patch-sets; deploying helio-mcp.

## Impact

Backend source update path (new config-edit service and protocol files), `schemas/sources/`, frontend source detail
panel and REST form hook, helio-mcp `update_data_source`, CLAUDE.md Key endpoints (route and HEL-1012 lines).
