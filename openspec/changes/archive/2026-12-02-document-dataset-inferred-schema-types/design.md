## Context

`inferredSchema` for a `dataset` source is written on create and on every row write via
`PipelineRowJson.staticColumnRuntimeType` (`backend/src/main/scala/com/helio/domain/engine/PipelineRowJson.scala:111-134`;
call sites `DataSourceService.createStatic` and `DataSourceRepository` ~565/~725/~889/~1014/~1229): a JSON number cell
reports `float`, a JSON string `string`, a boolean `boolean`, mixed kinds `string`, and a column with no non-null
cells its canonicalized declared type. That is binding: `openspec/specs/schema-inference/spec.md:295` (HEL-893) and
`:337` (integer->Double, timestamp->String divergence kept on purpose). Pipeline analyze, node schemas, dry run and
pipeline create read `inferredSchema` as the root schema (`PipelineAnalyzeReads.scala:104,203,225`,
`PipelineNodeSchemas.scala:36,40`, `PipelineRootDryRun.scala:37`, `PipelineCreateTransaction.scala:62`). Declared
types are served by `GET /api/data-sources/:id/schema` (`get_dataset_schema`). No agent-facing text says this.

Agent-facing text lives in `helio-mcp/src/tools/read.ts` (`list_data_sources`, `get_dataset_schema`,
`get_workspace_context`) and `helio-mcp/src/tools/write.ts` (`create_data_source`), plus the top-level `description`
of `schemas/sources/data-source.schema.json`.

## Goals / Non-Goals

**Goals:** state the materialized-vs-declared distinction in those five places; pin it with a test; record a
saved-body live repro.

**Non-Goals:** any backend, wire-shape, stored-value or migration change (owner ruling 2026-12-02); changing
`get_workspace_context`'s output; touching the HEL-1940 seam fixture.

## Decisions

1. **One shared sentence constant in helio-mcp.** Add an exported constant (e.g. `INFERRED_SCHEMA_TYPES_NOTE` in
   `helio-mcp/src/tools/canonicalColumnTypes.ts`, co-located there so `write.ts` stays at its base line count) appended to all four descriptions, so the wording
   cannot drift between tools. Its content must name: `inferredSchema` = materialized (runtime) type; dataset
   `integer` lists as `float`, `timestamp` as `string` once the column holds values (an empty column lists its
   canonicalized declared type); declared types via `get_dataset_schema` (`GET /api/data-sources/:id/schema`). Alternative
   considered: per-tool hand-written text — rejected (drift; four places to keep in sync).
2. **Test via the real MCP tool listing**, following `datasetTools.test.ts`'s `delete_data_source` description test
   (`createServer` + `InMemoryTransport` + `client.listTools()`). For each of the four tools assert the LISTED
   description contains distinctive phrases that are absent from every base description today (skeptic round 1:
   `float`, `timestamp`, `get_dataset_schema` already appear via `CANONICAL_COLUMN_TYPES_LIST` / existing text, so they
   cannot go red): the literal `` `inferredSchema` `` + `materialized`, the integer-lists-as-float phrase
   (`` `integer` column lists as `float` ``), the timestamp phrase (`` `timestamp` column lists as `string` ``), and
   the pointer literal `GET /api/data-sources/:id/schema`. The executor confirms each asserted phrase has zero hits in
   the base text before writing the note (record the grep). Non-empty guard: the tool must be found.
3. **JSON-schema description test in the same helio-mcp test file**, reading
   `schemas/sources/data-source.schema.json` from the repo root (as `inferredSchemaSeam.test.ts` reads
   `shared-test-fixtures`) and asserting its top-level `description` contains `materialized` AND the literal
   `GET /api/data-sources/:id/schema` (bare `/schema` is already present at line 5, so it is not asserted). A per-property
   `description` on each subtype's `inferredSchema` is optional and not asserted. The schema is `SKIP`-listed in `check-schema-drift.mjs`, so a description edit
   cannot trip drift; `InferredSchemaSeamSpec` and `PagingSeamSpec` both compile this file and are re-run.
4. **Red first.** Commit the test before the doc text, with its failing output as a `.txt` under the change
   directory (or, if the hook refuses, keep it as run evidence). Mutations, each must turn red: (a) remove the note
   from one tool at a time (four runs); (b) gut the shared constant to the single word `materialized`; (c) in the
   JSON schema keep `materialized` but delete only the `GET /api/data-sources/:id/schema` pointer.
5. **Live repro** on the lane backend (lane DB `helio_hel1771`, `ANTHROPIC_API_KEY` empty, PAT or session auth): save
   the exact `POST /api/data-sources` body (columns integer/timestamp/boolean/string/float; once with 2+ rows, once
   with `rows: []`), the create response's `inferredSchema`, the `GET /api/data-sources` listing and
   `GET /:id/schema`. Persist body + per-column table via `persist-evidence.sh`. Expected (from the code): with rows
   integer->float, timestamp->string, float->float, boolean->boolean, string->string; empty -> declared types.
   If the repro contradicts this, stop and report.
6. **HEL-1942.** The orchestrator closes HEL-1942 as a duplicate of HEL-1771 with a comment at Delivery (Phase 3),
   after the PR merges; no executor work.
7. **Downstream readers:** no behaviour change by construction (no backend diff); record that in the PR.

## Risks / Trade-offs

- Description length: `get_workspace_context`'s description is already long; the note is one or two sentences.
  `mcp-workspace-context-request-budget` budgets responses, not descriptions; check any test pinning description size
  (grep for description-length guards) and keep it passing.
- Golden files under `helio-mcp/src/__golden__` may snapshot tool descriptions; if so regenerate them through their
  own test, never hand-edit.

## Planner Notes

- Self-approved: shared constant module; tests in helio-mcp only; `bug/` vs `task/` branch prefix chosen as `task/`
  (docs-only after the ruling).
- Sibling lanes HEL-1766 (helio-mcp `add_pipeline_step` docs) and HEL-597 touch other files; avoid
  `tools/pipelines.ts` and REST driver files.
