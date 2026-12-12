## MODIFIED Requirements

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
- **NOTE (proof level)** for `postgresql` this is proven by a real query timeout; for `mysql` it is proven at UNIT level
  only (`SqlHostSeamCancelSpec`: `MysqlEgressSocketFactory.connect` called on a fresh thread with the original connection's
  `PropertySet`), not by a real query timeout against a fake server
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
