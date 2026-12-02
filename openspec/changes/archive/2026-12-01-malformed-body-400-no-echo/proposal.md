## Why

A malformed or wrongly-typed JSON request body gets a `400` whose message is spray-json's own error text. That text
quotes the request input: a truncated body's offending line, or the value of a field that had the wrong type. A body
carrying a secret (a password, a connector API key) is echoed back to the caller. HEL-1010 closed this for the two
connector completion routes only. Every other route still echoes.

## What Changes

- The global rejection handler answers every body-decode failure (`MalformedRequestContentRejection`) with a fixed
  `400` message. It may name the failing field path, taken only from the declared request format, never from input.
- Every route or codec that catches a JSON parse/decode exception from request data and returns its message in a `400`
  returns a fixed or input-free message instead.
- Curated decode messages that interpolate the offending value (`... got $x`) stop interpolating it.
- One spec sends a truncated body carrying a marker to a representative route set (signed-in, public/optional-auth,
  PAT, multipart-adjacent, and each manual parse mechanism) and asserts the marker is in no response body or header.
- HEL-1010's scoped handler is reviewed against the new global behaviour (design.md decides fold or keep).
- No non-`400` response changes. No migration.

## Capabilities

### New Capabilities

### Modified Capabilities

- `error-response-safety`: adds a requirement that a body-decode `400` never quotes request input.

## Impact

- Backend: `TopLevelErrorHandlers`, catch sites that return decode messages, panel/domain codecs with `got $x`
  messages, `ConnectorCompletionRoutes` (review only), new backend spec.
- Clients: the web client and helio-mcp keep receiving the same `ErrorResponse` JSON shape; only message text changes.

## Non-goals

- Logging of request bodies (HEL-1861).
- Non-JSON rejections (query-param, path, method, auth) and every non-`400` status.
- Changing the `ErrorResponse` envelope shape.
