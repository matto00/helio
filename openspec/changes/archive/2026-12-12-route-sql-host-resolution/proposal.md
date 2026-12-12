## Why

The SQL egress gate resolves a source's host through an injectable resolver, but pgjdbc and MySQL Connector/J then
resolve the same host again on their own and connect to whatever that second lookup returns (the socket factory
re-validates that address, HEL-998). Tests can therefore fake the gate's DNS but not the connect, so SQL host-rule tests
either depend on real DNS or use `localhost`. REST already pins its connection to the address the seam validated
(HEL-215). HEL-2090 needs a SQL seam it can drive from a test.

## What Changes

- The SQL connect path resolves the host once, through the injected resolver, and the TCP connection is made to that
  validated address. The driver's own lookup no longer decides the destination for either dialect.
- The connect-time socket hook keeps re-validating the address it actually connects to, and now also refuses any
  connect whose target is not the pinned, validated address for the configured host (fail closed).
- TLS is unchanged: the JDBC URL still carries the configured hostname, so certificate host verification and SNI use
  it exactly as today (no URL rewriting).
- New deterministic specs drive every SQL host rule through a fake resolver for both dialects, plus a named fake host
  reaching a local listener through the seam, with mutations proving the seam is load-bearing.
- Query-cancel side connections, which both drivers open outside the main connect, are pinned the same way.
- No driver-side DNS lookup remains on either dialect, so tests can use any fake host name.

## Capabilities

### New Capabilities

### Modified Capabilities
- `outbound-egress-guard`: the JDBC connect-time requirement changes from "re-validate the driver's own resolved
  address" to "connect only to the address the policy resolved and validated, and re-validate it at connect".

## Impact

- `backend/.../domain/connectors/SqlEgressSocketFactories.scala`, `SqlConnectorDriver.scala` (connect), and
  `ContentSourceEgressOps`/`EgressCheck` if the validated address set must be returned.
- Tests under `backend/src/test/scala/com/helio/domain/connectors/` (rebinding, socket-factory, egress guard specs).
- No API, schema, migration or frontend change.

## Non-goals

- Changing which address classes are blocked, or the REST egress path.
- SQL connection-pool reuse keyed by validated address (pool behaviour is unchanged).
- Adding dialects or changing SQL TLS modes.
