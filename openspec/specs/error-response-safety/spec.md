# error-response-safety Specification

## Purpose
Ensure HTTP error responses never leak raw exception text or internal/database detail to clients; such detail is logged server-side while clients receive generic, curated messages.

## Requirements

### Requirement: Error responses never leak internal exception detail

The system SHALL NOT include raw exception text (e.g. `Throwable.getMessage` /
`getLocalizedMessage`) or raw database/driver detail (e.g. `PSQLException` message text,
JDBC/SQLSTATE, table/column/constraint names) in any HTTP error response body returned to a
client. When an error path handles an exception, the system SHALL log the full exception,
including its stack trace, server-side, and SHALL return a generic, curated client-safe message.
This invariant holds regardless of whether the response is completed directly in a route or
mapped from a `ServiceError` via the `ServiceResponse` bridge.

#### Scenario: Unexpected internal exception on any endpoint

- **WHEN** a request handler fails with an unexpected exception (e.g. a database driver error) that
  is surfaced as a `5xx` response
- **THEN** the response body contains a generic message (e.g. `"Internal server error"`) with no
  raw exception text, driver detail, or stack information
- **AND** the full exception and stack trace are logged server-side

#### Scenario: Curated validation and not-found messages are preserved

- **WHEN** an error path returns a curated, non-sensitive client message (e.g.
  `"Pipeline not found: <id>"` or a payload-size-limit message) that contains no raw exception or
  driver text
- **THEN** that message is returned to the client unchanged
- **AND** no raw `getMessage` or database-driver detail is appended to it

#### Scenario: Data-source connector failures return a generic category message

- **WHEN** a data-source connector operation (SQL execution, REST/HTTP request, file parse) fails
  and the failure is surfaced to the client
- **THEN** the client receives a generic category message (e.g. `"SQL execution failed"`,
  `"Request failed"`) with no raw driver/exception text
- **AND** the underlying exception is logged server-side

### Requirement: A request-body decode failure never echoes request input

When a request body fails to parse as JSON, or parses but fails to decode into the request shape the route expects
(raised by the JSON parser, a JSON reader, or the request unmarshaller, wherever that failure is caught), or fails the
shared request-field validation of enumerated panel values (`imageFit`, `dividerOrientation`, `chartType`, `density`),
the response SHALL contain no text taken from the request body: no fragment of the raw body, no parsed value, and no
key the client supplied. The message MAY name the field path that failed, but only when every segment is a field name
declared by the server's own request format, and MAY describe the JSON kind of an offending value (e.g. "a number")
without its content. This holds on every route regardless of how it authenticates the caller (session, personal
access token, anonymous or optional-auth) and regardless of how the route reads the body (a JSON entity, a JSON string
inside a multipart form field, or a body the route parses itself). The status code of each such response is unchanged
(a response that is a `400` stays a `400`), the `ErrorResponse` envelope is unchanged, and response headers carry no
request-body text. Semantic validation of a successfully decoded body (for example naming an unknown configuration key
an existing requirement mandates) is outside this requirement.

#### Scenario: Truncated JSON carrying a secret

- **WHEN** a client sends a truncated JSON body containing a secret value (e.g. `{"password":"<secret>"`) to any route
  that reads a JSON body
- **THEN** the response has the route's existing status (normally `400`) and an `ErrorResponse` whose message is
  fixed text
- **AND** neither the response body nor any response header contains the secret value

#### Scenario: Wrongly typed field carrying a secret

- **WHEN** a client sends well-formed JSON in which a field has the wrong type and carries a secret value (e.g. an
  object where a string is expected)
- **THEN** the response is a `400` and contains no part of the secret value
- **AND** the message may name the failing field when that name comes from the server's declared format

#### Scenario: Curated decode detail is kept when input-free

- **WHEN** a decode failure has a hand-curated message that contains no request text (for example `roots is
  required`), including when it occurs in a nested field
- **THEN** the `400` message keeps that curated detail and the declared field path

#### Scenario: A missing required member names the field

- **WHEN** a body omits a member the request format requires
- **THEN** the `400` message says a required field is missing and names its declared field path

#### Scenario: JSON inside a multipart form field

- **WHEN** a client sends a multipart request whose JSON-valued form field is malformed and contains a secret value
- **THEN** the response, whatever its existing status, contains no part of the secret value

#### Scenario: Non-decode rejections are unchanged

- **WHEN** a request is rejected for another reason (wrong method, unknown path, unsupported media type, missing or
  insufficient credentials, an entity over its size limit), including when a decode failure is rejected alongside it
- **THEN** its status code and message are the same as before this change
