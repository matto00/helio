## ADDED Requirements

### Requirement: A completion token reaches the backend only in request bodies

The completion token SHALL be carried to the backend only in a request body, never in a request URI or a `Referer`
header, because a URI or `Referer` lands in access logs, proxy and CDN logs, and APM traces that nothing in the
application controls. Both completion operations -- reading a pending Connector's intended auth shape and submitting
the credential -- SHALL take the token from the request body, and no completion route SHALL read a token from the
query string. The web application shell SHALL send no page path or query in `Referer` on any request it makes, so
the completion page's own URL never reaches the backend that way. The token SHALL NOT appear in any application log event at any
log level, for any outcome of either operation. The human-facing completion page URL (`/connectors/complete?token=`)
still carries the token to the frontend host by construction; that page URI is outside this requirement.

#### Scenario: The auth-shape lookup takes the token from the body
- **WHEN** the completion page reads the pending Connector's intended auth shape
- **THEN** it sends the token in the request body of a POST, and the request URI contains no token
- **AND** a valid token returns only the auth type, API-key name and API-key placement, never credential material
  or default headers

#### Scenario: A token in a query string is never honoured
- **WHEN** a caller presents a live token in the query string of any completion route
- **THEN** the request does not return the auth shape and does not complete the Connector

#### Scenario: Lookup refusals stay indistinguishable
- **WHEN** a lookup presents an unknown, expired, consumed, superseded, or never-existed token
- **THEN** every response carries the same status code and byte-identical body
- **AND** each rejection takes the same single lookup, with the remaining state checks performed in memory

#### Scenario: Requests from the completion page carry no token outside the body
- **WHEN** a human opens a completion link and the page loads and submits
- **THEN** no request to the backend carries the token in its URL or its `Referer` header

#### Scenario: No log event contains the token
- **WHEN** lookup and submission requests are made with valid, refused, and malformed inputs while every log level is
  enabled
- **THEN** no emitted log event's message, arguments, context, or attached exception contains the presented token

#### Scenario: A malformed body is refused without echoing the token
- **WHEN** a lookup or submission arrives with a syntactically malformed or non-JSON body that contains a token
- **THEN** the request is refused with a fixed message, and neither the response body nor any log event contains
  the token
