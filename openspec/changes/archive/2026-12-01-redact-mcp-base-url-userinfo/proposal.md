## Why

An operator can put `user:password@` in `HELIO_API_BASE_URL`. helio-mcp then echoes it on the stderr startup
line and in the "Could not reach the Helio backend" error, and every request error carries the full request URL
(userinfo included) into tool results and the 429 retry log line. Secrets in logs and agent-visible tool output.

## What Changes

- One URL display helper masks userinfo (`https://***@host:port/prefix`); a URL without userinfo is returned
  verbatim. Scheme, host, port and path prefix stay visible.
- The stdio startup line, the "Could not reach" error (including the embedded fetch failure text), the 429 retry
  warn line, and `HelioApiError.url` (and so every tool's `for <url>` error text) use the masked form.
- Two stale labels in `helio-mcp/src/requestUrl.test.ts` are corrected.
- No change to what is sent: requests are built exactly as today.

## Capabilities

### New Capabilities

### Modified Capabilities

- `mcp-request-path-safety`: adds a requirement that the configured base URL's userinfo never appears in helio-mcp
  log lines or error text.

## Non-goals

- Rejecting userinfo at config load (Node `fetch` already refuses such a URL, so it can never work). That is a
  behaviour change beyond this ticket's AC; candidate follow-up.
- Redacting other secrets (PAT is never printed today) or URLs of agent-supplied connector/source configs.
- Dev tooling outside `helio-mcp/src` (e.g. `scripts/layoutPreconditionSeam.ts` prints its base URL).
- Deploying helio-mcp.

## Impact

- `helio-mcp/src/requestUrl.ts`, `httpClient.ts`, `index.ts`; tests in `helio-mcp/src/`.
- No backend, frontend, schema or migration change.
