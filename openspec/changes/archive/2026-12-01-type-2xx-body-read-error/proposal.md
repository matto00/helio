## Why

helio-mcp types every outcome of a request except one: when the backend has answered 2xx and the
connection then breaks while the body is being read (a reset, or a close before the declared
length), the rejection from `response.text()` escapes `attemptOnce` raw. The caller (and the agent
reading the tool result) gets an undici `TypeError: terminated` with no HTTP status and no request
path, indistinguishable from a programming error. HEL-1163 typed the neighbouring cases (timeout,
cancel, empty and non-JSON 2xx bodies); this closes the last one.

## What Changes

- A failure while reading a 2xx (non-204) body that is NOT helio-mcp's own timeout or cancel abort
  becomes a new typed error, `HelioBodyReadError extends HelioApiError`, whose `status` is the
  response status, whose `url` is the (userinfo-masked) request URL, and whose message names the
  status, the method and the request path plus the underlying cause text (scrubbed of userinfo by
  the existing `HelioApiError` chokepoint).
- Our own timeout and cancel aborts keep precedence and keep their existing errors
  (`HelioTimeoutError`, the cancellation `HelioApiError`).
- The request is not retried (it may have been a write that the backend already applied).

## Capabilities

### New Capabilities

### Modified Capabilities

- `mcp-http-request-robustness`: adds a requirement that a broken 2xx body read is a typed error
  naming status and request path, never leaking base-URL userinfo.

## Impact

- `helio-mcp/src/httpClient.ts` (`attemptOnce`, one new error class).
- New tests under `helio-mcp/src/` using a real local `node:http` server.
- No backend, frontend, schema or migration change. No MCP deploy.
