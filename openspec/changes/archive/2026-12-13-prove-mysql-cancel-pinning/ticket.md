# HEL-2101: Prove the pinned MySQL query-cancel connection end to end with a fake MySQL server

## Description

Found while delivering HEL-2088.

HEL-2088 made every SQL connection connect only to addresses that the injected resolver approved. That includes the
separate connection a driver opens to cancel a running query. On MySQL the cancel connection is pinned by looking up the
approved addresses by the connection's own settings object. That is proven only at unit level, not by a real query
timeout.

## Acceptance Criteria

- A test-only fake MySQL server, or an equivalent harness, lets a query time out so that Connector/J opens its cancel
  connection. The test shows that the cancel connection goes only to the approved address, with no real DNS.
- A mutation that lets the cancel connection do its own lookup turns the test red.
- The fake server is test-only and starts and stops inside the spec.

## Agent notes

HEL-2088 archive: `openspec/changes/archive/2026-12-12-route-sql-host-resolution/`; seam in
`backend/src/main/scala/com/helio/domain/connectors/SqlEgressSocketFactories.scala`.
`AcceptRecordingListener.start(bind, port)` maps a fake name to a local listener through the seam.
