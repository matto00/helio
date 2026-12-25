Production code:

- `backend/src/main/scala/com/helio/domain/connectors/SqlConnectDeadline.scala` — the one deadline of a connect, its timer and its exception.
- `backend/src/main/scala/com/helio/domain/connectors/SqlHelperPool.scala` — the three bounded pools for the waits that are not on a socket.
- `backend/src/main/scala/com/helio/domain/connectors/SqlLoginPlugins.scala` — the LDAP SASL and Kerberos login steps under the deadline, and the iteration cap.
- `backend/src/main/scala/com/helio/domain/connectors/SqlEgressSocketFactories.scala` — a connect's sockets can expire.
- `backend/src/main/scala/com/helio/domain/connectors/SqlConnectorDriver.scala` — `connect` under the deadline and its failure order; `testConnection` with `caps`; engine entries.
- `backend/src/main/scala/com/helio/domain/connectors/SqlClaimedRead.scala` — the claimed read, moved out of the driver unchanged.
- `backend/src/main/scala/com/helio/domain/connectors/SqlPooledAccess.scala` — one deadline for a pooled borrow.
- `backend/src/main/scala/com/helio/domain/connectors/SqlReadCaps.scala` — `connectLimit` and `SqlReadCaps.engine`.
- `backend/src/main/scala/com/helio/domain/connectors/SqlFailureMessage.scala`, `backend/src/main/scala/com/helio/domain/connectors/SqlConnectionProbe.scala` — a value-free log line for an expired connect.
- `backend/src/main/scala/com/helio/domain/connectors/README.md` — the deadline and what it does not cover.

Tests:

- `backend/src/test/scala/com/helio/domain/connectors/SqlDriverErrorGuardSpec.scala` — one existing assertion edited, the only such edit:
  "switch off no mysql login method" expected `authenticationPlugins` unset and now expects exactly the two new login classes. The
  other three keys are still expected unset.
- `backend/src/test/scala/com/helio/domain/connectors/SqlConnectDeadlineStallSpec.scala`, `backend/src/test/scala/com/helio/domain/connectors/SqlConnectDeadlineLookupLoginSpec.scala` — red first.
- `backend/src/test/scala/com/helio/domain/connectors/SqlConnectSocketsSpec.scala`, `backend/src/test/scala/com/helio/domain/connectors/SqlConnectDeadlineConnectSpec.scala`, `backend/src/test/scala/com/helio/domain/connectors/SqlConnectDeadlineLoginSpec.scala`,
  `backend/src/test/scala/com/helio/domain/connectors/SqlConnectDeadlineOpenConnectionSpec.scala` — unit specs and guards.
- `backend/src/test/scala/com/helio/domain/connectors/SqlDeadlineSeam.scala`, `backend/src/test/scala/com/helio/domain/connectors/SqlDeadlineSpecSupport.scala` — spec support.
- `backend/src/test/scala/com/helio/testsupport/SqlStallServer.scala`, `backend/src/test/scala/com/helio/testsupport/FakeMysqlLogin.scala`, `backend/src/test/scala/com/helio/testsupport/KerberosTestKdc.scala` — fakes.
- `backend/src/test/scala/com/helio/testsupport/FakeMysqlServer.scala` — a login mode added; existing modes unchanged.
