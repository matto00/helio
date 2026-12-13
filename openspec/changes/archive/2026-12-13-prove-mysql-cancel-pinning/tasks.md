## Standing Constraints

- [C1] Every assertion in the new spec is turned red by at least one recorded mutation, and each red .txt carries its exact mutation diff.

## 1. Backend (test support)

- [x] 1.1 Record which packets Connector/J 8.3.0 sends on connect and on a query-timeout cancel with `SqlConnectorDriver.connectionProperties` (probe evidence as .txt)
- [x] 1.1a Size decision after 1.1, before 1.2: estimate the fake's line count from the probed packet set; past ~400 lines → STOP and escalate
- [x] 1.2 Add `backend/src/test/scala/com/helio/testsupport/FakeMysqlServer.scala` per design D1 (concurrent sessions, bounded waits, KILL QUERY handling, address recording; under ~400 lines or escalate)

## 2. Tests

- [x] 2.1 Write `SqlHostSeamMysqlCancelSpec` per design D2 and run it; commit the run
- [x] 2.2 Mutation D3 (cancel session does its own lookup) → red; commit the red run as .txt; revert
- [x] 2.3 Mutation D3 (cancel session refuses, no map lookup) → red; commit as .txt; revert
- [x] 2.3a Mutation: the cancel session's target is 127.0.0.1 at the pinned port → the 127.0.0.1 sentinel turns red; commit as .txt; revert (each red .txt carries its exact mutation diff)
- [x] 2.4 Update `SqlHostSeamCancelSpec`'s header comment to point at the end-to-end spec
- [x] 2.5 Run the connectors spec shard (`SqlHostSeam*`, `SqlTlsMysqlSpec`, `SqlEgressSocketFactoriesSpec`) green; confirm the fake's own named accept/session threads and ports are gone after each test (Connector/J's JVM-global cleanup thread is out of scope)
