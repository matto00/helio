## ADDED Requirements

### Requirement: A failed REST connection test carries a readable message, never a raw response body
When a REST connection test fails (`POST /api/sources/test` with `type = "rest_api"`, by `connectorId` or by bare
`url`, and the assistant's `test_connection` tool, which calls the same service), the response's `error` SHALL be a
single-line, human-readable message that states what failed and, where known, why. The `error` SHALL NOT contain any
markup or text from an HTML or other non-JSON response body. For a non-2xx answer it SHALL name the HTTP status code
and its reason phrase, with a short hint for the common causes (a redirect, naming the target's scheme and host when
the `Location` header gives one, or a 404: check the base URL; 401 or 403: check the connector's credential; 429 or
5xx: try again later). For a transport failure it SHALL name the reason when it is known: the TLS handshake or
certificate failed, the connection was refused, the connection was not accepted in time, or the server did not
respond within the test deadline of 15 seconds, which is shorter than the server's request timeout so the client gets
a `200` with that message, not a `503`. A JSON error body MAY contribute one short string message (top-level
`message`, `error` or `detail`, or `error.message`, or `errors[0].message`), single-line, free of `<` and `>`, at most
160 code points, with every request header value, query parameter value and URI user-info replaced by `[redacted]`.
A message that is already curated (the SSRF guard's unresolvable-host and blocked-address refusals, size and read
limits, missing credential) SHALL pass through unchanged. The wire shape stays `{ "ok": false, "error": "<message>" }`.

#### Scenario: An HTML error page does not reach the error text
- **WHEN** a REST connection test's target answers `301 Moved Permanently` with an HTML document body and a
  `Location: https://api.example.com/v2`
- **THEN** the response is `200 OK` with `ok = false` and an `error` that names `301`, names `https://api.example.com`,
  suggests checking the base URL, and contains no `<` character and no text from the HTML body

#### Scenario: A nested JSON error message is kept
- **WHEN** the target answers `401` with the body `{"error":{"message":"invalid api key"}}`
- **THEN** the `error` names `401`, suggests checking the credential, and includes `invalid api key`

#### Scenario: An echoed credential is redacted
- **WHEN** the target answers `401` with a JSON `message` that contains the request's own credential value
- **THEN** the `error` contains `[redacted]` and not the credential value

#### Scenario: A hung server is reported before the request timeout
- **WHEN** the target accepts the connection but never answers
- **THEN** the response is `200 OK` with `ok = false` and an `error` saying the server did not respond within 15
  seconds

#### Scenario: A refused connection is named
- **WHEN** nothing listens on the target's port
- **THEN** the `error` says the server refused the connection

#### Scenario: A TLS failure is named
- **WHEN** an `https://` target speaks plain HTTP
- **THEN** the `error` says the TLS handshake or certificate failed

#### Scenario: An unresolvable host keeps the guard's message
- **WHEN** the target's host name does not resolve
- **THEN** the `error` is the SSRF guard's curated `Could not resolve host '<host>'`

### Requirement: The detail of a failed REST connection test stays available to operators
When a REST connection test fails, the backend SHALL log one warn line with the request host (no path, query or
user-info), the connector id when the test is for a persisted connector, the HTTP status code (or the transport
failure's exception class), the response content type, and a bounded excerpt of the response body with markup
removed, whitespace collapsed, request header and query values redacted, and at most 200 code points. The line SHALL
NOT include request headers, the connector's credential or the URL's user-info.

#### Scenario: A redirect is diagnosable from the log
- **WHEN** a test of a persisted connector fails with `301` and an HTML body
- **THEN** one warn line records the host, the connector id, `301`, the content type, and a markup-free excerpt of at
  most 200 code points
