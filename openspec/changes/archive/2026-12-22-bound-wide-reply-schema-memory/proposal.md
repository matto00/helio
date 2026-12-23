## Why

Inferring the schema of a REST reply with hundreds of thousands of distinct fields builds a column list, and then a JSON
response from it, that together take hundreds of megabytes. The read's own reservations (the per-principal slot, the
body and parse pools, the large-read permit) cover the raw body and its parsed tree, and are released when the read
ends; nothing accounts for the column list and the response built from it after that. HEL-2205's reviewer measured, on
a 1,536 MB heap (the modelled production heap): a flat 930,000-field reply (8 MiB) ran out of memory 1 of 3 at once and
2 of 4 at once; a nested 100,000-field reply (900 KB) 8 of 16 at once; a nested 197,000-field reply (1.8 MB) 2 of 4 at
once. One account may have 4 default-limit reads in flight, so one signed-in user pointing sources at a server they
control can take the backend down. Measured at planning, one infer response for the real Sleeper player dictionary holds
413.4 MiB today, more than the whole 352 MB rows pool.

## What Changes

- A per-reply cap of 750,000 distinct columns, counted in the pass that already counts flattened names (HEL-2205/HEL-2212)
  before the column list is built; over it, a fixed refusal that names the cap and quotes no field name. Sleeper (656,710
  columns) passes.
- Responses that carry a column list (source infer, refresh, create, config edit, and the two proposal apply routes) are
  streamed from the column list in small chunks, byte-identical to today's JSON, instead of being built whole in memory.
- Saving a schema (create, config edit, refresh) answers from the list it just wrote instead of reading the column back and
  parsing it again; the pipeline run inside an apply request reads its root without the schema column, and the run's
  schema-drift baseline is copied and normalised in SQL. Stored values and response bodies are unchanged.
- REST schema inference (every route that reaches it: a source's infer, refresh, create, config edit, pipeline create and
  root addition, proposal analyze, validate and apply, patch-set preview and apply, refinements, first run, the assistant's
  apply and tools) charges estimates of its column list, its save and its dry-run phases, computed from the counted
  columns and name characters, to the existing per-instance source rows pool (`SourceRowsPool`, 352 MB). Each request uses
  one pool unit whose small up-front claim is its only wait; every later charge and claim in the request (the estimates, a
  SQL root, the apply's in-request pipeline run) is taken without waiting. A response's charge is held until the response
  bytes are written, the connection ends, a 60 s send deadline drops a slow client, or 80 s pass; at most 4 open charges
  per user.
- A request whose up-front claim does not fit waits its turn (bounded); a charge that does not fit the free pool is refused
  at once with the existing busy refusal (503 with `Retry-After`); one that exceeds the pool's whole capacity is refused
  (422) with a fixed too-wide message. Create and config edit report both in `fetchError`.

## Capabilities

### New Capabilities

### Modified Capabilities
- `source-read-limits`: REST schema inference is bounded per reply (distinct-column cap) and per instance (its column list,
  save and responses are charged to the source rows pool until the response bytes are written, with streamed,
  byte-identical responses).

## Impact

- Backend only: `domain/engine` (a split-out limits object, `JsonFlattener` counting, `SchemaInferenceEngine`, the in-process
  run's claim budget), `domain/connectors` (`RestApiConnectorDriver` inference paths), `infrastructure/persistence/sources`
  (the upsert's projection read-back) and `.../pipelines` (the SQL baseline copy), `services/sources`, `services/pipelines`
  (root read without the schema), the six service entry points that reach REST inference (a required unit parameter, so the
  compiler lists every caller), the route shells (a lazily opened unit; streamed responses), and `RunResponseMarshalling`
  (column lists spliced into the apply routes' pieces).
- No response shape or byte change, no migration, no frontend change. New refusal text on the existing 422/503 statuses.
- Follow-up candidates, not this change (owner: the run-read change is the last widening): other reads of a wide source's
  row parse `inferred_schema` uncharged; the create/edit envelope carries the schema twice.
- `SourceReadLimits.scala` (378 lines) and `RestApiConnectorDriver.scala` (400 lines) are at the length limit: growth is
  split out in this change.
- Not touched: `ConnectorRoutes`, `AuthProtocol`, the connector-types list (HEL-2216's lane).
