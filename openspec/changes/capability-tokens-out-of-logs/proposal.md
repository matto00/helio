## Why

The top-level exception handler logs the full request URI, query string included, so an unhandled exception on a
share-token route or the OAuth callback writes a live capability (share token, OAuth `code`/`state`) into Cloud
Logging. The share viewer also sends its token as `?token=` on every API call, so the token sits in every request
URI the backend and any proxy in front of it sees.

## What Changes

- Error-path logging renders a request URI as its path plus query parameter names only; every query value is
  replaced by a fixed mask. One helper owns this; the top-level exception handler uses it.
- The public dashboard read routes accept the share token in an `X-Share-Token` request header. The header wins
  when both are present; the `?token=` query parameter stays accepted (published contract, existing clients).
- The share viewer's API calls (panels, rows, filter capabilities, distinct values, output meta, provenance,
  history, insight, form schema) send the header and never `?token=`. The page URL `?token=` is still read.
- A guard spec drives the real composed route tree with canary share tokens, OAuth `code`/`state` and completion
  tokens, forces the exception path, and fails if any captured log event (message, arguments, MDC, throwable)
  contains a canary or an unmasked token-shaped query value. It is shown red by reverting the redaction.
- CLAUDE.md and specs that describe `?token=` on the public routes are updated to the shipped behaviour.

## Non-goals

- Changing the share link format (page URL `?token=`); it still reaches the frontend host's request logs. This is a
  documented residual, as are Cloud Run request logs (out of process, no prod access).
- Moving OAuth `code`/`state`: Google's redirect delivers them in the callback query; only logging changes.
- Connector completion transport (already moved by HEL-1010 / HEL-1925).
- HEL-616 (connector config objects interpolated into logs).
- Removing the server-side `?token=` fallback.

## Capabilities

### New Capabilities
- `capability-token-log-redaction`: logs never carry a capability token; URI rendering for logs; the guard.

### Modified Capabilities
- `public-dashboards`: the share token may be presented in the `X-Share-Token` header; the viewer uses it.

## Impact

Backend: `api/http/TopLevelErrorHandlers.scala`, a new log-safe URI helper, `PublicDashboardRoutes.scala`, tests.
Frontend: public dashboard, insight, history and provenance services and their tests; one e2e spec.
Shared: a header-name seam fixture. Docs: CLAUDE.md. No schema, migration or dependency change.
