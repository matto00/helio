# HEL-1771: Dataset sources report wrong column types in inferredSchema

## Description

For a dataset source made with `create_data_source`, declared timestamp and integer columns come back as string and
float in `inferredSchema`. `get_dataset_schema` shows the right types.

Impact: cosmetic but misleading; bindings and runs work. Original fix direction: for dataset sources, report the
declared schema as `inferredSchema`. Seen: 4 sessions on 2 days (Nov 10; Nov 17 x3). Duplicate: HEL-1942 (follow-up
of HEL-1940; its caveat: the earlier probe did not keep the create request body).

## Owner ruling (2026-12-02, ticket-drift escalation)

Premise validation found the behaviour is spec-mandated: `openspec/specs/schema-inference/spec.md:295` ("Static
source schema reflects materialized values", HEL-893) and `:337` (declared-vs-runtime divergence retained). The owner
chose `proceed-with-restated-scope` (docs only). Evidence: `.concertino/runs/HEL-1771/evidence/premise-validation.md`.

## Acceptance Criteria (restated scope)

- Keep the behaviour: no backend behaviour change, no migration. The HEL-1940 seam (`InferredSchemaSeamSpec`,
  `helio-mcp/src/inferredSchemaSeam.test.ts`, `shared-test-fixtures/data-sources/source-list-inferred-schema.json`)
  stays green and unchanged.
- Live repro against a lane backend with a SAVED create request body declaring `integer`, `timestamp`, `boolean`,
  `string` and `float` columns, both with rows and with `rows: []`. Record per column: declared type
  (`GET /api/data-sources/:id/schema`), listed `inferredSchema` type (`GET /api/data-sources`), and the create
  response's `inferredSchema`. Saved body + table persisted as run evidence.
- Document "`inferredSchema` = the materialized (runtime) type; declared types are in `get_dataset_schema` /
  `GET /api/data-sources/:id/schema`" in the helio-mcp tool descriptions of `get_workspace_context`,
  `create_data_source`, `get_dataset_schema` and `list_data_sources`, and in `schemas/sources/data-source.schema.json`'s
  description.
- A test pins that the doc text is present (red first, with mutations).
- At Delivery, HEL-1942 is closed as a duplicate of HEL-1771 with a comment.
