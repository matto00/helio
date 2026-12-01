## Why

`RestApiConnectorDriver.scala` is 626 lines, past CONTRIBUTING.md's ~400-line split threshold (HEL-1013 follow-up).
Request composition (URL join, templating, ordered query merge, headers, auth injection) is pure and separable, and
the HEL-1013 PR proposed moving it into `RestRequestComposer`.

## What Changes

- New `RestRequestComposer` (same package) holds request composition, moved verbatim: `joinUrl`, the connector
  request composition (`composeRequest` and its templating helpers), auth header / auth query-parameter injection
  (also the per-page auth re-application `RestPagedFetch` receives), and the bare-`url` ephemeral request build.
- Composition alone leaves the driver at ~475 lines, so the guarded request issuer (`guardedPoolSettings`,
  `issuePage`, `issueAndParse`, `issueTest`) also moves, verbatim, into a new `RestRequestIssuer`. If the driver is
  still over 400 lines, the `toRowsEither` body moves into `RestResponseReads` behind the driver's unchanged
  `toRows`/`toRowsEither` methods.
- The driver keeps every public method and signature (`joinUrl`, `fetch` x2, `toRows`, `toRowsEither`,
  `testConnection`, `inferSchema*`, `*Ephemeral`) and its constructor; it becomes the orchestration shell.
- No behaviour change: no request, error string, log line or log category differs.

## Capabilities

### New Capabilities

None.

### Modified Capabilities

None. Pure structural refactor; `skip_specs: true`.

## Non-goals

- Fixing any bug noticed in the moved code (raised as a follow-up instead).
- Editing any existing spec, including `RestPaginatedRunSpec` (sibling lane HEL-1902).
- Touching `RestPagination`/`RestPagedFetch` beyond what a call site needs (none expected), helio-mcp, migrations.

## Impact

- `backend/src/main/scala/com/helio/domain/connectors/`: `RestApiConnectorDriver.scala` (shrinks to <= 400 lines),
  new `RestRequestComposer.scala` and `RestRequestIssuer.scala`, possibly `RestResponseReads.scala`.
- No API, schema, config, or migration change.
