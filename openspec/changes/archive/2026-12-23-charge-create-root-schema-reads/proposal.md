## Why

Pipeline create (`POST /api/pipelines` and every apply that creates a pipeline) loads each existing root with
`findByIdOwned`, which parses the root's whole stored `inferred_schema`, twice, and charges neither parse to the rows
pool. A proposal apply over an existing root parses it twice more (dry run, resolve). On a Sleeper-sized root (656,710
columns) HEL-2215 measured the same kind of parse at a 389.8 MiB peak, above the 352 MiB pool, so a wide apply can still
run the backend out of memory after HEL-2215.

## What Changes

- Ownership-only reads (create's root pass, `PipelineRepository.create`, the apply's resolve step, proposal validation)
  read each root without its stored column list. The simple create path then parses no root schema.
- Where a column list is needed (create, or a proposal or patch-set dry run, with Outputs): a root the request
  wrote itself passes its written list through (nothing read back); any other root's stored list is read once as a
  streamed SQL projection of its column entries (no jsonb text or parse tree in memory, so a Sleeper root fits), after
  one rows-pool claim for the step sized from SQL counts, taken last in the step the way a SQL root claims. Too wide or
  busy refuses with HEL-2215's existing messages, before any list is read. With no Outputs, no list is read.
- A heap proof at HEL-2215's test heap over a whole proposal apply: red on main first, then the fixed path.

## Capabilities

### New Capabilities

None.

### Modified Capabilities

- `source-read-limits`: ADDED requirement: pipeline creation and proposal/patch-set apply read a root's stored column
  list only under a rows-pool claim, without a full parse, at most once per step, never for ownership, never when no
  Outputs need it, and never for a root the request wrote itself.

## Impact

- Backend only: `PipelineCreateWrites`, `PipelineWriteOps.create`, `PipelineRootWrites`, `PipelineRootDryRun`,
  `ProposalResolveOps`, `ProposalDryRunOps`, `ProposalCreateOps`, `PatchSetPipelineResolvers`, `PatchSetPreviewPipelineProjection`, `CreateSourceEnvelope`
  (the written list returned beside the response; JSON unchanged), `DataSourceReadOps`, `schemaFieldJsonFormat` (its
  per-element read factored out), possibly `SchemaReadLimits` and `SqlRowsClaim` visibility.
- No migration, no API shape change, no frontend change. A create or apply over a very wide root can now wait for or be
  refused pool capacity where it previously risked running out of memory.

## Non-goals

- Changing any HEL-2215 limit, the pool size or the heap.
- Secondary (join/union) source schemas and step cross-references read inside create, `analyze-proposal`'s read
  (propose time, not apply), other non-apply reads of a wide root, and the create/edit envelope's second copy: reported to the driver as leftovers, not fixed here.
