## Why

The connector completion link helio-mcp mints (`/connectors/complete?token=…`) still puts a live capability token in the query string of the page request. HEL-1010 kept the token out of every backend request (POST bodies, `Referrer-Policy: strict-origin`), but the page request itself still sends it to the frontend host, where host and CDN access logs record the full request URI. A URL fragment is never sent in an HTTP request, so moving the token into `#token=` closes the last server-visible path.

## What Changes

- helio-mcp `createPendingConnector` mints `completionUrl` as `/connectors/complete#token=<encodeURIComponent(token)>` instead of `?token=`.
- `ConnectorCompletionPage` reads the token from the URL fragment, falling back to a legacy `?token=` query parameter so links minted before this change (or by a not-yet-redeployed helio-mcp) keep working. It captures the token in component state once, then replaces the current history entry with the bare `/connectors/complete` URL so neither the fragment nor the legacy query stays in the address bar or the tab's back/forward entry.
- With no token (including a reload after the URL was stripped) the page shows its missing-token message plus guidance to open the original link again.
- A shared seam fixture (`shared-test-fixtures/connectors/completion-url.json`) is asserted by both the helio-mcp mint test and the web client page test.
- The e2e transport spec asserts the page request (and every other request, to any host) carries no token in its URL for both the fragment link and a legacy query link, and that the address bar no longer holds the token after load.
- Doc/comment text naming `?token=` is updated (helio-mcp types/helioApi comments, the completion-token response schema description, the page's header comment).

## Capabilities

### New Capabilities

(none)

### Modified Capabilities

- `connectors/connector-completion-token`: the "reaches the backend only in request bodies" requirement no longer exempts the page URL; a new requirement states the completion page URL carries the token only in its fragment, strips it after reading, and still accepts a legacy query link.

## Impact

- helio-mcp: `src/helioApi.ts` (one expression ~line 504 plus its doc comment), `src/types.ts` comment, `src/tools/connectorHandlers.test.ts` fixture string, a new seam test.
- Frontend: `features/connectors/ui/ConnectorCompletionPage.tsx` and its test.
- Shared fixture: `shared-test-fixtures/connectors/completion-url.json` (new).
- e2e: `e2e/hel1010-completion-token-transport.spec.ts`.
- Schema: `schemas/sources/completion-token-response.schema.json` description text only.
- No backend code, no migration, no API shape change.
- Deploy order: the frontend release must ship before helio-mcp is redeployed (owner-only `deploy-mcp.sh`); a fragment link opened on the old frontend shows "missing its completion token". The legacy-query fallback means the reverse order (or a stale local helio-mcp dist) keeps working.
