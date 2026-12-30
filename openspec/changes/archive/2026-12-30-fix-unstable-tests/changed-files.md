- `backend/src/test/scala/com/helio/testsupport/RootLogCapture.scala` — D3: own appender over a thread-safe queue; `open` for a capture that stays open; `awaitLateLines` with the one named bound.
- `backend/src/test/scala/com/helio/api/routes/sources/WebhookSigningSecretSpec.scala` — D3: capture stays open; last test reads it for a late line about either secret.
- `backend/src/test/scala/com/helio/services/oauth/OAuthTokenClientSpec.scala` — D4: the logging test has its own connector id; last test over the whole spec.
- `backend/src/test/scala/com/helio/services/sources/OutboundHeadersNotQuotedSpec.scala` — D5: a marker per test; last test over the never-quoted markers.
- `backend/src/test/scala/com/helio/services/sources/ObjectSourceConfigEditSpec.scala` — D1: content keys compared sorted.
- `backend/src/test/scala/com/helio/api/routes/SchemaHoldSpec.scala` — D2: small fixed receive buffer, about 19 MB body, one chunk pulled before the charge is asserted.
- `backend/src/test/scala/com/helio/testsupport/RequestCpu.scala` — D9: the figure is process CPU less the collector's and compiler's threads; limits unchanged.
- `backend/src/test/scala/com/helio/testsupport/JvmThreadCpu.scala` — D9: reads those threads' CPU from `/proc/self/task`.
- `backend/src/test/scala/com/helio/domain/connectors/FakePgTlsServer.scala` — D7: `settle()` with a sentinel connection.
- `backend/src/test/scala/com/helio/domain/connectors/SqlTlsPostgresSpec.scala` — D7: settle before reading the flags.
- `backend/src/test/scala/com/helio/domain/connectors/FakeStreamingJdbc.scala` — D8: `onClose` hook.
- `backend/src/test/scala/com/helio/domain/connectors/SqlRowReaderSpec.scala` — D8: wait for the abort on a failed read; the finish-wins case on purpose.
- `backend/src/test/scala/com/helio/services/pipelines/WideRowRunSameHashSpec.scala` — D9: excess over the ordinary-names twin, same 0.5.
- `backend/src/test/scala/com/helio/domain/engine/WideRowConsumersSameHashSpec.scala` — D9: one comment word, for the meter.
- `backend/src/test/scala/com/helio/testsupport/SamePortPair.scala` — D10: port taken on 127.0.0.1 first, then on 127.0.23.26.
- `backend/src/test/scala/com/helio/domain/connectors/SqlHostSeamSpec.scala` — D10: uses the pair.
- `backend/src/test/scala/com/helio/domain/connectors/SqlConnectorRebindingSpec.scala` — D10: uses the pair.
- `e2e/support/hel1684-draft-structural/mode.ts` — D11: the Discard tests wait for step 1's saved rows before the first edit.

## Root causes and probes

Ten are fixed. They are test faults except D11, where the test meets a small product fault (reported, owner answered "Steady
test, no ticket"; nothing in the product is changed). D6 is not fixed (product behaviour, parked for the owner), and two
further tests of D8's file fail on a product fault under D8's plant (`b-rowreader-order.txt`). For each fixed one: the cause planted and red (`evidence/red-*.txt`, plants in
`red-plants.diff.txt`), the same plant green on the fixed test (`green-*.txt`), the product fault it guards red
(`mutation-*.txt`, `leak-*.txt`, diffs in `mutation-plants.diff.txt`).

- D1: the two objects of a prefix read are asked for concurrently, so they can arrive in either order; rows keep name order
  (`red-d1*.txt` prints both).
- D2: the unit closes when the server's stream ends; the server can finish while the client has read a fraction
  (`red-d2.txt`: 82 of 82 chunks handed over, then `inUse=0` with 2.49 of 5.3 MB consumed).
- D3: `ListAppender.list` is a plain `ArrayList` read while other threads append (`ConcurrentModificationException`).
- D4, D5: a line written after the call it belongs to lands in the next test's capture.
- D6, not fixed: the server closes without the 400 when its sending side ends or breaks before the answer is ready
  (`d6-probe.txt`, `d6-continue-probe.txt`). `red-d6.txt` shows the other, milder case, a reset after the whole answer.
- D7: the fake sets its flag after the client is done. D8: the kill thread records the abort after `read` has returned.
- D9: process CPU of a short read takes in other work of the JVM; the ordinary control rises with it. In a long test JVM
  that work is mostly the collector's (`meter-before-shard.txt`).
- D10: a port free on 127.0.0.2 need not be free on 127.0.0.1.
- D11: a saved preview answered during a draft is stored but not held, and Discard reads it again.
