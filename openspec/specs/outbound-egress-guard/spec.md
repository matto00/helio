# outbound-egress-guard Specification

## Purpose
Defines the single shared egress policy for backend-issued outbound HTTP requests whose destination is influenced by a
caller: which destinations are refused, that the connection is pinned to the address that was actually checked, and the
standing requirement that every such fetch site routes through this one policy rather than reimplementing it.

## Requirements

### Requirement: A single shared egress policy governs caller-influenced outbound fetches
The backend SHALL expose exactly one egress policy — the existing `ContentSourceSupport` denylist and its
validate-then-pin behavior — and every outbound HTTP fetch whose destination is influenced by caller-supplied input
SHALL be governed by it. A caller that cannot use the shared fetch helper (because it must issue a request the helper
does not build, such as one carrying a method, headers, body, or credential) SHALL still obtain its destination
decision and its pinned connection from the shared policy, and SHALL NOT reimplement any part of the address check.

The policy SHALL refuse: any scheme other than `http` or `https`; a URL with no host; a host that cannot be resolved;
and a host resolving to a loopback, link-local (including the `169.254.0.0/16` cloud-metadata range), RFC1918 private,
IPv6 site-local, IPv6 unique-local, any-local, or multicast address.

The policy SHALL also refuse a host resolving to any address in these special-use ranges, each as a whole prefix:

- IPv4: `0.0.0.0/8`, `100.64.0.0/10`, `192.0.0.0/24`, `198.18.0.0/15`, `240.0.0.0/4`
- IPv6 forms that embed an IPv4 address: `::/96`, `::ffff:0:0:0/96`, `64:ff9b::/96`, `64:ff9b:1::/48`, `2001::/32`,
  `2002::/16`

Refusal SHALL happen before any network connection to the destination is opened.

#### Scenario: A second address check is not introduced
- **WHEN** a caller-influenced outbound fetch site needs a destination decision
- **THEN** it obtains that decision from the shared policy
- **AND** no address-class, scheme, or host check is duplicated at the call site

#### Scenario: Every blocked address class is refused
- **WHEN** a caller-influenced outbound fetch targets a host resolving to a loopback, link-local, RFC1918 private,
  IPv6 site-local, IPv6 unique-local, any-local, or multicast address
- **THEN** the fetch is refused for each of those classes independently
- **AND** the error states that the host resolves to a disallowed address

#### Scenario: A special-use range is refused up to both of its edges
- **WHEN** a host resolves to the first or the last address of one of the listed special-use ranges
- **THEN** it is refused with the same error as any other disallowed address
- **AND** the nearest address outside the range is not refused on account of that range

#### Scenario: An IPv6 address that embeds a refused IPv4 address is refused
- **WHEN** a host resolves to `64:ff9b::a9fe:a9fe` or `2002:a9fe:a9fe::1`, which embed `169.254.169.254`
- **THEN** it is refused before any connection is opened, for an HTTP and for a JDBC destination

#### Scenario: A disallowed scheme is refused before any connection
- **WHEN** a caller-influenced outbound fetch targets a `file://`, `ftp://`, or `gopher://` URL
- **THEN** the fetch is refused and the error names the offending scheme
- **AND** no outbound connection is opened

### Requirement: The connection is pinned to the validated address
The shared policy SHALL resolve the destination host once, and the resulting connection SHALL be made to exactly the
address that was checked. The HTTP client SHALL NOT perform a second, independent resolution of the hostname when it
opens the connection, so a DNS answer that changes between the check and the connect cannot redirect the request. The
original hostname SHALL still be used for the `Host` header and, for `https`, for TLS hostname verification.

#### Scenario: A rebinding answer cannot redirect the fetch
- **WHEN** a host resolves to an allowed public address at validation time and to an internal address on a subsequent
  resolution
- **THEN** the connection is made to the address that was validated, not the later one

#### Scenario: A host resolving to an internal address is refused
- **WHEN** a DNS name resolves to an address in a blocked class
- **THEN** the fetch is refused before any connection is opened

### Requirement: Redirect responses are not followed
A caller-influenced outbound fetch SHALL NOT follow a redirect response. A 3xx status SHALL be treated as a failed
fetch and SHALL NOT be treated as success, and its body SHALL NOT be parsed or returned as content. A redirect to an
internal address therefore cannot be reached even though its first hop targeted an allowed destination.

#### Scenario: A redirect to an internal address is not followed
- **WHEN** an allowed external destination responds with a 3xx redirect pointing at an internal address
- **THEN** no request is made to the redirect target
- **AND** the fetch fails rather than returning the redirect response as content

#### Scenario: A redirect is not mistaken for success
- **WHEN** a caller-influenced outbound fetch receives a 3xx response
- **THEN** the result is an error, not a successful fetch

### Requirement: Outbound-fetch sites are enumerated and each is accounted for
The change SHALL record an enumeration of every backend site that issues an outbound HTTP request, and each entry SHALL
be shown either to be governed by the shared egress policy, or to be exempt with a stated justification. An exemption
SHALL rest on the destination not being caller-influenced, and SHALL name what fixes it.

#### Scenario: Each enumerated site is accounted for
- **WHEN** the enumeration is reviewed
- **THEN** every listed site is marked governed or exempt
- **AND** each exemption states why its destination is not caller-influenced

### Requirement: The shared egress policy governs JDBC destinations
A caller-configured JDBC destination SHALL be validated against the same single egress policy that governs outbound
HTTP fetches, by resolving the configured host and refusing it when any resolved address is in the blocked set. The
policy SHALL NOT be reimplemented or re-expressed for the JDBC path; the JDBC path SHALL call the same shared
address-class check.

#### Scenario: A JDBC host resolving to blocked space is refused
- **WHEN** a SQL data source is connected with a host that resolves to a loopback, link-local, private, unique-local,
  any-local, or multicast address
- **THEN** no JDBC connection is opened
- **AND** the operation fails with an egress refusal

#### Scenario: A DNS name is judged by its resolved address
- **WHEN** the configured host is a DNS name that resolves to a blocked address
- **THEN** it is refused on the basis of the resolved address, not on the spelling of the hostname

#### Scenario: The JDBC path shares the HTTP path's denylist
- **WHEN** the blocked address set is reviewed
- **THEN** the JDBC path and the outbound-HTTP path consult one and the same definition

### Requirement: The JDBC path re-validates the destination address at TCP connect
The JDBC path SHALL resolve the configured host once, through the shared egress policy's resolver, and SHALL open its
TCP connection only to an address that resolution returned and the policy validated; a lookup performed by the driver
itself SHALL NOT decide the destination. At the moment the driver opens its TCP connection, a driver socket-factory hook
for each supported dialect (`postgresql`, `mysql`) SHALL re-validate the address actually being connected to against
the same shared egress policy that governs outbound HTTP, and SHALL refuse to connect when that address is blocked,
unresolved, or not the validated address for the configured host. The application's own database connection SHALL NOT
use this hook. Connections SHALL NOT use URL rewriting, so TLS hostname verification and server name indication use the
configured hostname exactly as before. Because no hook can be assumed for other dialects, a dialect other than
`postgresql` or `mysql` SHALL be refused with a clear client error at source creation and at connect time.

#### Scenario: A rebinding resolver does not reach the internal address
- **WHEN** the host resolves to an allowed address at validation time and to an internal address on any later lookup
- **THEN** the connection is made only to the validated address, or refused
- **AND** no TCP connection to the internal address is accepted

#### Scenario: The destination is decided by the policy's resolver, not the driver's
- **WHEN** a SQL source names a host that only the policy's resolver can resolve (for example a test-only name mapped
  to a local listener)
- **THEN** the connection for either supported dialect reaches the address that resolver returned
- **AND** the outcome does not depend on what the system resolver returns for that name

#### Scenario: A query-timeout cancel connects only to the validated address
- **WHEN** a query on a SQL source connection times out and the driver opens a side connection to cancel it
- **THEN** that side connection is made only to an address the policy validated for the original connection
- **NOTE (proof level)** for both dialects this is proven by a real query timeout: `postgresql` against an embedded
  server, `mysql` against a test-only fake MySQL server that stalls the query and receives Connector/J's
  `KILL QUERY` side connection on the validated address only (HEL-2101)
- **AND** it is never made to an address from a lookup the driver performed itself

#### Scenario: A multi-address host still fails over
- **WHEN** the policy's resolver returns several allowed addresses for a `mysql` source's host and the first refuses
  the connection
- **THEN** the connection is attempted on the next validated address, in the resolver's order

#### Scenario: Every blocked address class is refused through the policy's resolver
- **WHEN** the policy's resolver maps a SQL source's host to a loopback, private, link-local (including cloud metadata),
  unique-local, any-local or multicast address
- **THEN** the connection is refused for either supported dialect before any TCP connection is opened

#### Scenario: Both supported dialects are covered
- **WHEN** a SQL connection to a user-supplied host is opened for `postgresql` or `mysql`
- **THEN** the connection is made through the connect-time re-validating socket factory

#### Scenario: An unknown dialect is refused
- **WHEN** a SQL data source names a dialect other than `postgresql` or `mysql`
- **THEN** creation is refused with a 4xx and a message naming the supported dialects
- **AND** an already-persisted source with such a dialect fails at connect with the same message and opens no connection

#### Scenario: The application's own database is unaffected
- **WHEN** the application opens its own database connection pool or notify connection
- **THEN** no connect-time egress socket factory is attached

### Requirement: JDBC URL components cannot override the connect-time hook
The database name of a SQL source SHALL be restricted to a safe identifier character set so no user-controlled value can introduce a JDBC URL query parameter (such as `socketFactory`) that would override or disable the connect-time hook. A violating source SHALL be refused with a 4xx at creation and at connect time.

#### Scenario: A database name carrying a URL parameter is refused
- **WHEN** a SQL source's database is `x?socketFactory=javax.net.DefaultSocketFactory`
- **THEN** it is refused and no connection is opened

### Requirement: Pinned connections are reused only for the same validated address
Caller-influenced outbound fetches SHALL reuse pooled connections across requests instead of opening a new connection
pool for every request. Reuse SHALL be keyed on the address that the shared egress policy validated for that request,
never on the hostname alone: a pooled connection pinned to one validated address SHALL NOT serve a request whose host
was validated to a different address. The egress policy check (resolution and address-class refusal) SHALL still run
for every request; reuse SHALL NOT skip or cache the destination decision. Concurrent requests to a single destination
SHALL NOT be refused merely because they share a reused pool, up to at least 256 concurrent requests per destination.

#### Scenario: Sequential requests to one validated address reuse connections
- **WHEN** several sequential caller-influenced fetches target the same host and each validates to the same address
- **THEN** they are served over fewer connections than requests (keep-alive reuse), not one new connection per request

#### Scenario: A host re-validated to a different address does not reuse the old connection
- **WHEN** a host validates to address A for one request and to a different allowed address B for the next request
- **THEN** the second request is connected to B, not served over a pooled connection to A

#### Scenario: Reuse does not bypass the egress check
- **WHEN** a host that previously validated to an allowed address now resolves to a blocked address
- **THEN** the fetch is refused before any connection is opened, even though a pooled connection for that host exists

#### Scenario: Concurrent requests to one destination are not refused by pooling
- **WHEN** more concurrent fetches than the per-pool default queue (32) target the same host and validated address
- **THEN** they all complete rather than being rejected for exceeding the pool's open-request limit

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
