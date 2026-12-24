## ADDED Requirements

### Requirement: A caller-influenced fetch has one deadline that closes its connection
A REST source read, a REST connection test and a URL source fetch (text, PDF, image, CSV) SHALL each run every outbound
request under one deadline that covers the host lookup, connect, TLS, response headers and body, including retries the
HTTP client makes itself. A request SHALL have at most 60 seconds; a connection test SHALL have 15 seconds. When the
deadline passes, the connection SHALL be closed, no retry SHALL open another, and the caller SHALL get the same curated
error as for any failed request, once the request has ended and never later than a few seconds after the deadline. A
connection test holds no shared capacity and SHALL answer its "did not respond" message at the deadline. Closing one request's connection SHALL NOT affect another request to
the same destination. A connection whose response body was not read to its end SHALL NOT serve a later request. A host
lookup cannot be aborted: the fetch SHALL still end at the deadline, and an answer that arrives later SHALL NOT open a
connection.

#### Scenario: The server never answers
- **WHEN** a server accepts a REST read, connection test or URL fetch and never sends a byte
- **THEN** the caller gets the curated error at the deadline, the server sees the connection close, and no further
  connection is opened for that request

#### Scenario: The headers trickle
- **WHEN** a server sends one header byte at a time, so that the connection is never idle
- **THEN** the caller gets the curated error at the deadline and the server sees the connection close

#### Scenario: The body trickles
- **WHEN** a server sends complete headers late and then a body that never finishes
- **THEN** the caller gets the curated error at the one deadline, not at headers plus a second timeout, and the server
  sees the connection close

#### Scenario: A neighbour is not affected
- **WHEN** one read to a destination passes its deadline while another read to the same destination is receiving its body
- **THEN** the second read completes successfully

#### Scenario: A request right after an unread answer
- **WHEN** a `POST` is sent to an address immediately after a response from it was refused without reading its body
- **THEN** the `POST` is not sent on the closing connection and succeeds

#### Scenario: The host lookup is slow
- **WHEN** the host name lookup has not answered by the deadline
- **THEN** the caller gets the curated error at the deadline, and no connection is opened when the lookup answers later
