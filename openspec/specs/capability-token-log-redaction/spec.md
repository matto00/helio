# capability-token-log-redaction Specification

## Purpose
Keeps capability tokens (share tokens, OAuth authorization codes and state, connector completion tokens) out of
every log line the backend writes, and keeps that property guarded mechanically so it cannot erode silently.

## Requirements

### Requirement: Logged request URIs never carry query values

Whenever the backend writes a request's URI into a log line, it SHALL write the method, the path and, when the
request has a query string, the query parameter names only; every query parameter value SHALL be replaced by a
fixed mask that does not depend on the value. A request with no query string SHALL be logged without a `?`.

#### Scenario: Unhandled exception on a share-token route
- **WHEN** an unhandled exception escapes route evaluation for a request whose query carries `token=<value>`
- **THEN** the error log line names the method and path, and the query appears as `token=` followed by the mask
- **AND** no log event (message, arguments, MDC, or throwable text) contains `<value>`

#### Scenario: Unhandled exception on the OAuth callback
- **WHEN** an unhandled exception escapes route evaluation for `GET /api/auth/google/callback?code=<c>&state=<s>`
- **THEN** no log event contains `<c>` or `<s>`, except the Slick carve-out stated under "No log event carries a capability token"

#### Scenario: The response is unchanged
- **WHEN** an unhandled exception escapes route evaluation
- **THEN** the response is still `500` with the generic `Internal server error` body and CORS headers

### Requirement: No log event carries a capability token

For every request carrying a share token (query or header), an OAuth `code`/`state`, or a connector completion
token, across success, refusal and unhandled-exception outcomes, no log event the application writes SHALL contain
that token's value. A guard test SHALL drive the real composed route tree with canary values, capture every log
event, and fail on any canary or on any unmasked `token`, `code` or `state` query value. The guard SHALL be shown
to fail when the URI redaction is reverted.

#### Scenario: One carve-out, Slick bind-parameter tracing
- **WHEN** `LOG_LEVEL` is set to `DEBUG` or lower
- **THEN** Slick's statement tracing (`slick.*` events below INFO, e.g. `slick.jdbc.JdbcBackend.statement`) prints the bound, single-use OAuth `state` of the callback's own `oauth_states` statement
- **AND** at the default `LOG_LEVEL` (INFO) it is not emitted; the guard exempts only `slick.*` events below INFO, and only for the OAuth `state`, so a `slick.*` event at INFO or above, or any other capability in any event, still fails it

#### Scenario: Guard catches a regression
- **WHEN** the error handler is changed back to log the raw request URI
- **THEN** the guard test fails naming the leaked canary
