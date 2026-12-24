## Why

After HEL-2215 and HEL-2238 every other read of a `data_sources` row still loads the whole `inferred_schema`: ownership
and kind checks, row writes, scheduled-run joins, the sources list, analyze and patch sets, about 45 call sites. One
Sleeper-sized list (656,710 columns) parses to 355-390 MiB, above the 352 MiB shared pool, and the sources list parses
one per row. A few at once can run the backend out of memory.

## What Changes

- Reading a source row no longer loads its stored column list. The callers that never used it (most) are fixed by this.
- The callers that use the columns read them through HEL-2238's streamed projection, set-based, under one rows-pool
  claim per step: analyze (full, concise, context), capabilities, expression validation, `analyze-proposal`, Output
  checks, secondary sources, patch-set data-source edits. Analyze bodies are streamed from the charged lists; the
  workspace context analyzes in one batch instead of once per pipeline.
- `GET /api/data-sources` and the rename response stream wide column lists in bounded batches, so N wide sources cost
  one batch of memory. Bodies are byte-identical.
- Reads of ordinary size (up to 20,000 columns per step) take no claim, so a full pool never refuses an ordinary
  workspace; HEL-2238's create and dry-run reads get the same rule.
- A guard spec fails when a new whole-list read appears; an inventory lists every call site.

## Capabilities

### New Capabilities

None.

### Modified Capabilities

- `source-read-limits`: two ADDED requirements (stored-source reads, the sources list); MODIFIED: the create and apply
  requirement gets the ordinary-size rule.
- `pipeline-context-analyze-read`: ADDED: a pipeline may be omitted because its column lists do not fit.
- `workspace-context-assembly`: ADDED: such a pipeline degrades to `steps: []` with a `stepsError`.

## Non-goals

- The memory of a patch set's response body and journal row: measured and reported.
- The create/config-edit response shape (HEL-2240), any limit, pool size or heap figure, any migration, any frontend.

## Impact

Backend only: `infrastructure/persistence/sources`, `services/pipelines`, `services/patchsets`, `services/sources`,
`services/workspace`, `api/routes`. A wide analyze or list can now wait for, or be refused, pool capacity (503) instead of risking the
heap.
