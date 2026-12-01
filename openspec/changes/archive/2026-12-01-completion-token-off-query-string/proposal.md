## Why

The completion page's auth-shape lookup (`GET /api/connectors/completion?token=...`, HEL-955 CR4) carries a bearer
completion token in a request URI, and the page's own URL (which contains the token) is sent as `Referer` on every
API call it makes. Nothing logs either today, but that rests on nobody enabling an ordinary access log, APM agent,
proxy, or referrer-policy change. HEL-955 D5 chose "body, not query string" for exactly this reason.

## What Changes

- New `POST /api/connectors/completion/lookup` with body `{token}` returns the same narrow auth shape with the same
  byte-identical refusal. **BREAKING (web-client-only)**: `GET /api/connectors/completion` is removed; no consumer
  outside the web client calls it (helio-mcp only builds the page URL).
- The web client calls the new route; the SPA shell (`frontend/app.html`) sets a `strict-origin` referrer policy so no request (to the
  backend or elsewhere) carries a page path or query in `Referer`.
- Mechanical guards, each proven red by mutation: a backend spec that drives the real route tree at full log
  verbosity and fails if the token reaches any log event, or if any completion route accepts the token from a query
  string; a client/server seam test on a shared request fixture; an e2e that fails if any backend-bound request from
  the completion page carries the token in its URL or `Referer`.
- The living `connector-completion-token` spec states D5's stronger guarantee.

## Capabilities

### New Capabilities

### Modified Capabilities
- `connectors/connector-completion-token`: the completion token travels only in request bodies; it never appears in
  a request URI or `Referer` reaching the backend, nor in any log event.

## Impact

Backend `ConnectorCompletionRoutes`, `JsonProtocols`/protocols; `schemas/sources/` (new lookup request schema);
frontend `connectorCompletionService.ts`, `app.html`; tests (backend, jest, one e2e spec). No migration. No UI change.

## Non-goals

- The page URL `/connectors/complete?token=` itself (a frontend-host URI; changing it changes the helio-mcp
  `completionUrl` contract).
- Share tokens, OAuth `code`/`state`, and `TopLevelErrorHandlers` URI redaction in general (HEL-1861).
