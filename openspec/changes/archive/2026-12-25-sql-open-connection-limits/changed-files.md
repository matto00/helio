# Changed files

Base: `d398d6561`.

## Production

- `backend/src/main/scala/com/helio/domain/connectors/SqlOpenConnection.scala`: new; the step limit, `kill`, `step`, `cleanup`.
- `backend/src/main/scala/com/helio/domain/connectors/SqlEgressSocketFactories.scala`: the holder keeps an open connection's
  sockets, carries the step limit and gives a cancel connection a holder of its own.
- `backend/src/main/scala/com/helio/domain/connectors/SqlConnectDeadline.scala`: the timer is shared; `resumed` removed.
- `backend/src/main/scala/com/helio/domain/connectors/SqlReadCaps.scala`: `stepLimit`.
- `backend/src/main/scala/com/helio/domain/connectors/SqlConnectorDriver.scala`: registers an opened connection; the unpooled
  rollback and close are a step; `caps` go to the probe.
- `backend/src/main/scala/com/helio/domain/connectors/SqlClaimedRead.scala`: the session setup is a step.
- `backend/src/main/scala/com/helio/domain/connectors/SqlRowReader.scala`: the closes are a step; the reader uses `kill`.
- `backend/src/main/scala/com/helio/domain/connectors/SqlDriverCall.scala`: `close` is a step.
- `backend/src/main/scala/com/helio/domain/connectors/SqlPooledAccess.scala`: both pool resets are steps; the borrow reset counts
  in the opening deadline; an expired step's connection is not reused.
- `backend/src/main/scala/com/helio/domain/connectors/SqlConnectionProbe.scala`: one deadline for connect and query; no query
  timeout on the probe.
- `backend/src/main/scala/com/helio/domain/connectors/SqlFailureMessage.scala`: curated message for an expired step.
- `backend/src/main/scala/com/helio/domain/connectors/SqlLoginPlugins.scala`: a cancel connection's login step waits for what is
  left of the cancel's limit.
- `backend/src/main/scala/com/helio/domain/connectors/README.md`: describes the limits; names the new file.

## Tests

- `backend/src/test/scala/com/helio/testsupport/SqlGateProxy.scala`: new; a loopback proxy that goes silent or stops reading.
- `backend/src/test/scala/com/helio/testsupport/FakeMysqlServer.scala`: defaulted `slowAnswer` option.
- `backend/src/test/scala/com/helio/domain/connectors/SqlStepSpecSupport.scala`: new.
- `backend/src/test/scala/com/helio/domain/connectors/SqlStepLimitReadSpec.scala`: new.
- `backend/src/test/scala/com/helio/domain/connectors/SqlStepLimitTestAndCancelSpec.scala`: new.
- `backend/src/test/scala/com/helio/domain/connectors/SqlStepLimitTlsSpec.scala`: new.
- `backend/src/test/scala/com/helio/domain/connectors/SqlStepLimitGuardSpec.scala`: new.
- `backend/src/test/scala/com/helio/domain/connectors/SqlOpenConnectionSpec.scala`: new.

## Note for the PR text

- A session setup or rollback that takes over 10 s works today and will fail the read, or drop the connection.
- A borrow reset's time now counts in the limit for opening, so a reset that fails slowly followed by a slow new connection can now
  time out.
