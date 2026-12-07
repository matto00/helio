## Why

HEL-1987 bounded the rows every source read keeps with one per-instance rows pool. The engine's loader units take
their claim on an injectable pool, and their busy refusals are pinned by specs. The SQL driver's direct callers
(refresh, source preview, infer, analyze-proposal, create, config edit and the inline-root schema dry runs) build their
own claim inside `SqlConnectorDriver.runGuarded`, but on a hard-coded `SourceRowsPool.shared` with a hard-coded 10 s
budget, so no spec holds their pool full and their busy outcome on each route is unproven.

## What Changes

- An inventory of every direct caller of the SQL driver outside the engine loader units, per call site and per route,
  kept honest by a guard spec that fails when a new call site appears.
- The driver's own (request-bound) unit takes its pool and budget from a defaulted caller value; `SourceService` gains
  one seam for it. Production behaviour is unchanged.
- Route specs, red without the claim (each asserts no connection was attempted while the pool was full): refresh,
  source preview, SQL infer and analyze-proposal answer `503` + `Retry-After` with the curated busy message; create and
  config edit carry it as `fetchError`; the inline-root routes keep today's shapes, pinned.
- Stated residuals: the connection test keeps no rows and takes no claim; a request making several direct reads does
  not share one budget; some inline-root routes give no busy signal (pre-existing, offered as follow-ups).

## Capabilities

### New Capabilities

### Modified Capabilities
- `source-read-limits`: a requirement naming the SQL driver's direct reads, their claim before connecting, and the busy
  outcome each route answers.

## Impact

Backend only: `SqlConnectorDriver`, `CreateSourceEnvelope`, `SourceService` and the services built from it, new specs,
CLAUDE.md's read-limits paragraph. No schema, no migration, no frontend, no user-visible change.

## Non-goals

- One shared budget per multi-read request, and changing inline-root shapes (design D3, D4: follow-ups).
- REST direct reads (REST preview/infer take no rows claim by HEL-1987 design).
- HEL-2001's `WeightedReadPool` lock tidy.
