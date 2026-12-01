## Why

`helio-mcp/src/httpClient.ts` is 603 lines (main b781a1939), well past CONTRIBUTING.md's ~250-line soft budget and its
~400-line "propose a split" threshold. Three recent tickets (HEL-1163, HEL-1904, HEL-1911/1912) each added to it, and
HEL-1927 is queued to touch the timeout path next. Splitting now keeps each concern reviewable on its own.

## What Changes

- New `helio-mcp/src/httpErrors.ts`: the typed error classes (`HelioApiError` and its subclasses
  `HelioLayoutConflictError`, `HelioAuthError`, `HelioRateLimitError`, `HelioTimeoutError`, `HelioBodyReadError`) and
  their private helpers (`pathOf`, `describeCause`), moved verbatim.
- New `helio-mcp/src/httpAttempt.ts`: one bounded request attempt (the timeout timer, invocation-cancel abort, the
  fetch/body-read race, non-2xx body read), the abortable 429 sleep, and the request/deps
  types, moved verbatim and turned from private methods into module functions that take the deps they used via `this`.
- `httpClient.ts` keeps `HelioHttpClient` (public methods, `send`, the `dispatch` retry loop, 429 helpers), the
  rate-limit scope, and the constants; it re-exports every moved public symbol so no caller or test changes.
- No behaviour change, no public API change, no test edits.

## Capabilities

### New Capabilities

None.

### Modified Capabilities

None (pure refactor; `.openspec.yaml` sets `skip_specs: true`).

## Impact

- Code: `helio-mcp/src/httpClient.ts` (shrinks), two new modules in `helio-mcp/src/`. No other source file changes.
- Tests: none edited. The full helio-mcp jest set (86 test files) runs unedited before and after, from the repo root.
- No backend, frontend, schema, migration, dependency or MCP deploy impact.

## Non-Goals

- No renames, signature changes, message/log text changes, or fixes to anything noticed (those become escalations).
- Not touching `config.ts`, `httpConfig.ts`, `helioApi.ts` or the README (sibling lanes).
- Not splitting `helioApi.ts`, `context.ts` or `types.ts`.
