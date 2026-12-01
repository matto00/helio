## Why

`HelioHttpClient.dispatch` sends every request with no deadline and parses every non-204 2xx body with an unguarded
`response.json()`. A stalled backend holds a tool call open until the MCP client's own clock fires (an opaque -32001,
while the server-side fetch keeps running), and outside a tool call (scripts, e2e) nothing ends it. An empty or HTML
2xx body escapes as a raw `SyntaxError` with no status or URL. A 401 body is never read or cancelled.

## What Changes

- Every request attempt (fetch plus body read) gets a timeout: `HELIO_API_TIMEOUT_SECONDS`, an integer 1..300,
  default 30, read by both config loaders (stdio `loadConfig`, HTTP `loadHttpConfig`); an invalid value is refused at
  config load. A timeout fails with a `HelioTimeoutError` (a `HelioApiError`, status 0) with a distinct message.
- The two model-backed routes helio-mcp calls (`POST /api/dashboards/:id/ask`, `POST /api/refinements`) get a fixed
  120 s, never less than the configured value.
- The tool invocation's abort signal (HEL-1381 scope) is passed to fetch: a cancelled call ends its in-flight request.
- An empty 2xx body resolves to `undefined`; a non-JSON 2xx body fails with `HelioApiError` carrying status and URL.
- A 401 body is cancelled before `HelioAuthError` is thrown (retried 429 bodies are already consumed).
- `helio-mcp/README.md` documents the new variable in both config tables.

## Capabilities

### New Capabilities

- `mcp-http-request-robustness`: per-request timeout, invocation cancellation of in-flight requests, typed handling of
  empty/non-JSON 2xx bodies, and release of discarded response bodies in the helio-mcp HTTP client.

### Modified Capabilities

(none — `mcp-rate-limit-handling`'s 429 wait budget is unchanged)

## Impact

- `helio-mcp/src/httpClient.ts`, `config.ts`, `httpConfig.ts`, `httpApp.ts`, `helioApi.ts` (two call sites), tests,
  `helio-mcp/README.md`. No backend, frontend, schema or migration change. No MCP deploy in this ticket.

## Non-goals

- Changing the backend-unreachable error text (HEL-1904 owns it) or the 429 wait budget.
- Per-route timeouts beyond the two model-backed routes; a second env var for the 120 s value.
- The `oauth/patCheck.ts` / `oauth/familyClient.ts` fetches (separate clients, not `HelioHttpClient`).
