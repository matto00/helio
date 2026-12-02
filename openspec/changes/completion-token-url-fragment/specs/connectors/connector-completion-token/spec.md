## MODIFIED Requirements

### Requirement: A completion token reaches the backend only in request bodies

The completion token SHALL be carried to the backend only in a request body, never in a request URI or a `Referer`
header, because a URI or `Referer` lands in access logs, proxy and CDN logs, and APM traces that nothing in the
application controls. Both completion operations -- reading a pending Connector's intended auth shape and submitting
the credential -- SHALL take the token from the request body, and no completion route SHALL read a token from the
query string. The web application shell SHALL send no page path or query in `Referer` on any request it makes, so
the completion page's own URL never reaches the backend that way. The token SHALL NOT appear in any application log event at any
log level, for any outcome of either operation. The human-facing completion page URL is governed by the requirement
"The completion page URL carries the token only in its fragment".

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

## ADDED Requirements

### Requirement: The completion page URL carries the token only in its fragment

The completion URL an agent hands to a human SHALL carry the token only in its URL fragment
(`/connectors/complete#token=<percent-encoded token>`), never in its path or query string, because a fragment is
never sent in an HTTP request while a path or query reaches the frontend host's access logs. The completion page
SHALL read the token from the fragment, SHALL fall back to a `token` query parameter so a link minted before this
requirement keeps working until it expires, and SHALL then replace the current history entry with the bare
`/connectors/complete` URL so the token no longer appears in the address bar or the tab's back/forward entry. The
page SHALL keep the token only in memory; it SHALL NOT write it to any storage. With no token available the page
SHALL tell the human to open the original completion link again.

#### Scenario: The minted completion URL carries the token in its fragment

- **WHEN** an agent creates a pending Connector through helio-mcp
- **THEN** the returned completion URL has the path `/connectors/complete`, no query string, and the token
  percent-encoded in a `token` fragment parameter

#### Scenario: The URL helio-mcp mints is the URL the web client reads

- **WHEN** the web client opens the exact completion URL helio-mcp mints for a token
- **THEN** the page presents that same token, byte for byte, to the auth-shape lookup

#### Scenario: Opening a completion link sends the token to no server in a URL

- **WHEN** a human opens a fragment completion link and the page loads and submits
- **THEN** no HTTP request to any host, the page request included, carries the token in its path or query

#### Scenario: The token is removed from the address bar after it is read

- **WHEN** the completion page has read the token from its URL
- **THEN** the current URL is `/connectors/complete` with no query and no fragment
- **AND** the form still uses the token it read

#### Scenario: A legacy query link still works and is stripped

- **WHEN** a human opens a still-valid link of the form `/connectors/complete?token=<token>`
- **THEN** the page reads the token, completes the lookup and submission as before, and replaces the URL with
  `/connectors/complete`

#### Scenario: A page with no token asks for the original link

- **WHEN** the completion page loads with no token in its fragment or query, including a reload after the URL was
  stripped
- **THEN** the page shows its missing-token message and tells the human to open the original link again

#### Scenario: A fragment link opened in a tab already showing the completion page is read, not discarded

- **WHEN** a human opens a fragment completion link in a tab that already shows the completion page, such as
  after a reload that stripped the token
- **THEN** the page reads that token, looks up its auth shape and presents the form for it, and the URL is
  replaced with `/connectors/complete`
- **AND** a form already in progress for an earlier token is reset
