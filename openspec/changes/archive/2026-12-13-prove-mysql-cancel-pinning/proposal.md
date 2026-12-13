## Why

HEL-2088 pinned every SQL connect, including the side connection a driver opens to cancel a timed-out query, to the
addresses the injected resolver validated. For MySQL the cancel pin (a `PropertySet`-keyed lookup in
`MysqlEgressSocketFactory`) is proven only at unit level: the spec calls the factory on a fresh thread by hand. No test
fires a real Connector/J query timeout, so a driver change in how the cancel session is built would go unnoticed.

## What Changes

- A test-only fake MySQL server that handshakes, answers Connector/J's connect-time queries, stalls one query, and
  accepts the `KILL QUERY <id>` side connection, recording which local address each connection arrived on.
- A spec that connects through `SqlConnectorDriver.connect` to a `.invalid` host the injected resolver maps to the fake
  (bound to `127.0.0.2`), sets a query timeout, and asserts the timeout fires, the cancel connection arrived on the
  validated address carrying `KILL QUERY` for the stalled connection's id, and nothing reached a same-port `127.0.0.1`
  listener. No real DNS.
- A recorded mutation (the cancel session's factory does its own lookup) that turns the spec red.
- The canonical spec's proof-level note for the MySQL cancel scenario is updated from "unit level only".

## Capabilities

### New Capabilities

### Modified Capabilities
- `outbound-egress-guard`: the query-timeout cancel scenario's proof-level note now records a real MySQL query timeout.

## Non-goals

- No production code change: `MysqlEgressSocketFactory` and `SqlConnectorDriver` stay as HEL-2088 left them.
- No TLS on the fake server; no `queryTimeoutKillsConnection` mode; no MySQL failover change.
- The existing unit-level cancel cases in `SqlHostSeamCancelSpec` stay (fail-closed and predicate cases).

## Impact

Test code only, under `backend/src/test/scala/`. One spec delta (`outbound-egress-guard`).
