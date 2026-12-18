# connector-custom-headers Specification

## Purpose
Lets a connector owner set extra, non-secret request headers that are sent on every request to that connector's host,
validated so they can never inject header lines or replace the credential.

## Requirements

### Requirement: Custom headers are validated on create and update

`POST /api/connectors` and `PATCH /api/connectors/:id` SHALL accept an optional `config.defaultHeaders` object of header
name to header value. The server SHALL refuse with `400` and a message naming the offending header (never echoing its
value), writing nothing, when: the value is not an object of string to string; a name is empty or not an RFC 9110
token; a name exceeds 64 characters; a value contains CR, LF or NUL, or exceeds 2048 characters; there are more than
20 headers; two names are equal ignoring case; a `Content-Type` value does not parse as a media type; or a name is
reserved. Reserved names (case-insensitive) are `Authorization`, `Proxy-Authorization`, `Cookie`, `Host`,
`Content-Length`, `Transfer-Encoding`, `Connection`, `Upgrade`, `TE`, `Keep-Alive`, `Proxy-Connection`, `Trailer`,
`Expect`, and, for an `api_key` connector placed in a header, its `apiKeyName`.

#### Scenario: CR/LF in a value is refused

- **WHEN** a create request carries `defaultHeaders: {"X-A": "ok\r\nX-Evil: 1"}`
- **THEN** the response is `400` naming `X-A`, and no connector row is written

#### Scenario: A header cannot replace the credential

- **WHEN** a bearer connector is updated with `defaultHeaders: {"authorization": "Bearer other"}`
- **THEN** the response is `400` naming `authorization`, and the stored config is unchanged

#### Scenario: Valid headers are stored and read back

- **WHEN** a connector is created with `defaultHeaders: {"apollo-require-preflight": "true"}`
- **THEN** `GET /api/connectors` returns that connector with the same `config.defaultHeaders`

### Requirement: Custom headers are sent on every request to the host

Every request composed for a source on the connector SHALL carry each default header, a source header of the same name
(case-insensitive) SHALL win and only one of the two SHALL be sent, and the credential header SHALL always be present
with its credential value. For a request carrying a body, the entity content type SHALL be, first match wins: the
source's `bodyContentType`, the connector's default `Content-Type` (when it parses), `application/json`. A source-level
`Content-Type` header SHALL keep its behaviour from before this change. The connector default `Content-Type` SHALL NOT
be sent on a request without a body.

#### Scenario: A source header wins over a connector header ignoring case

- **WHEN** the connector default is `X-Team: a` and the source header is `x-team: b`
- **THEN** the request carries exactly one `X-Team` header, with value `b`

#### Scenario: Linear-style POST succeeds against a stub

- **WHEN** a connector at a local stub (which answers `400` to a POST `/graphql` lacking `Content-Type: application/json`
  or `apollo-require-preflight: true`) has `Content-Type: application/json` under Advanced, and a POST `/graphql`
  source with a JSON body is read
- **THEN** the stub receives the header and the read returns the stub's data rows

#### Scenario: A non-Content-Type custom header reaches the wire

- **WHEN** a connector has `apollo-require-preflight: true` and a GET source is read against the stub
- **THEN** the stub receives `apollo-require-preflight: true` and answers with data

#### Scenario: Without the header the stub refuses

- **WHEN** the same GET source is read through a connector with no custom headers
- **THEN** the read fails with the stub's `400`

#### Scenario: Existing connectors behave the same

- **WHEN** a connector stored before this change, with no `defaultHeaders` or with an empty object, is read
- **THEN** the composed request is identical to the request composed before this change

### Requirement: A malformed stored header entry never drops the auth shape

Reading a stored connector config SHALL keep `authType`, `apiKeyName` and `apiKeyPlacement` when `defaultHeaders`
holds a non-string entry; only that entry is ignored.

#### Scenario: Read-back of an existing row with a numeric header value

- **WHEN** a stored config is `{"authType":"bearer","defaultHeaders":{"X-N":1,"X-S":"s"}}`
- **THEN** it reads as `authType` `bearer` with `defaultHeaders` `{"X-S":"s"}`

### Requirement: The Add and Edit connector forms offer an Advanced section

The Add connector modal and the Edit connector modal SHALL show an "Advanced" disclosure, collapsed by default, holding
an editable list of request headers (name and value). It SHALL be operable by keyboard and screen reader, render in
both themes and at phone width, show the stored headers when editing, show the header count on the collapsed summary
when there is at least one, flag a case-insensitive duplicate name as refused (not "last value wins"), and show the
server's `400` message inline. Saving an edit SHALL keep the connector's other config keys unchanged, and an edit
that does not change the headers SHALL send no `config`.

#### Scenario: Collapsed by default

- **WHEN** the Add connector modal opens
- **THEN** the Advanced disclosure is closed and its header inputs are not shown

#### Scenario: Editing keeps the auth shape

- **WHEN** an `api_key` connector's headers are edited and saved
- **THEN** the PATCH carries the existing `authType`, `apiKeyName` and `apiKeyPlacement` together with the new headers
