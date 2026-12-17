## Why

A failed REST connection test puts the upstream's raw response body into the UI. An HTML error page (for example a
301 from a wrong base URL) shows as up to 500 characters of markup in the inline error and in the narrow-width toast.
Transport failures go the other way: DNS, TLS, refused and timeout all read `Request failed`. Neither tells the user
what to fix (HEL-1025).

## What Changes

- The REST connection test builds a readable message where the failure happens (`RestRequestIssuer.issueTest`): the
  HTTP status code and reason with a short hint for non-2xx answers, and a named reason for TLS, refused, connect and
  timeout failures, with a 15 s test deadline under the 20 s request timeout. DNS stays with the SSRF guard's existing
  curated message. An HTML or other non-JSON body never appears in the message.
- A short string message from a JSON error body (for example `{"error":{"message":"invalid api key"}}`) is kept,
  redacted of any request credential, sanitised and bounded, because it is often the actionable part.
- The REST test service (`SourceInferTestOps.testRest`, both branches) applies one last guard, so every consumer gets
  a safe message: `POST /api/sources/test`, the inline affordance, the Add Source form, the `/connectors` toast and the
  assistant's `test_connection` tool. Curated messages pass through unchanged; SQL is untouched.
- The frontend takes every test message, including the thrown-request fallback, from one helper, so all paths match.
- The detail stays available to operators: host, connector id, status code, content type and a bounded, redacted body
  excerpt are written to the backend log at the point of failure, with no request headers or credential.
- No wire shape change: `TestConnectionResponse` stays `{ok, error}`.

## Capabilities

### New Capabilities

### Modified Capabilities
- `connection-test-endpoint`: a failed test's `error` is a readable message, never a raw response body.
- `fetch-error-envelope`: the `HTTP <code>: <body>` text and the `Request failed` 2xx case now apply to fetches only;
  a connection test returns the readable message.

## Non-goals

- Source refresh, run `error_log` and stored `fetchError` text (they share `RestResponseReads.errorText`); only the
  connection test changes here.
- SQL connection-test messages, which are already curated (HEL-311, HEL-1864).
- A new UI element (expandable detail or copy button); the existing inline error and toast show the new text.

## Impact

- Backend: `domain/connectors` (`RestRequestIssuer`, a new message builder beside `RemoteErrorText`),
  `services/sources` (`ConnectionTest`, `SourceInferTestOps`).
- Frontend: one shared message helper used by `TestConnectionAffordance` and `ConnectorsPage`.
- Contract: `openspec/specs/connection-test-endpoint`; `.claude/skills/helio-api-contract/SKILL.md` notes the message.
