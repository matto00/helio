# Changed files

- `backend/src/main/scala/com/helio/services/sources/PinnedExchange.scala` — new: the one sender with one deadline, `answer`/`ended`, the bounded host lookup.
- `backend/src/main/scala/com/helio/services/sources/PinnedLane.scala` — new: one abortable pinned connection per request; refuses at materialization once dropped.
- `backend/src/main/scala/com/helio/services/sources/PinnedPoolSettingsCache.scala` — now also the lane registry, keyed by validated address.
- `backend/src/main/scala/com/helio/services/sources/AbortableTransport.scala` — new: the kill-switch transport moved out of `GuardedObjectFetch`.
- `backend/src/main/scala/com/helio/services/sources/ContentSourceSupport.scala` — `fetchUrl` sends through the exchange under 60 s.
- `backend/src/main/scala/com/helio/domain/connectors/GuardedObjectFetch.scala` — uses `AbortableTransport`; behaviour unchanged.
- `backend/src/main/scala/com/helio/domain/connectors/RestRequestIssuer.scala` — reads and the connection test send through the exchange; page hold released only once the request ended.
- `backend/src/main/scala/com/helio/domain/connectors/RestApiConnectorDriver.scala` — request deadline, unpaged read time limit, permit held until the read is idle.
- `backend/src/main/scala/com/helio/domain/connectors/RestEphemeralReads.scala` — new: the ephemeral paths moved out of the driver (size).
- `backend/src/main/scala/com/helio/domain/connectors/ReadTimeLimit.scala` — new: the unpaged run read's limit across retries.
- `backend/src/main/scala/com/helio/domain/connectors/OpenWork.scala` — new: tracks what of a read is still in flight.
- `backend/src/main/scala/com/helio/domain/connectors/ReadReservations.scala` — `track`/`idle`, and a per-read `unreserved` holder for opt-in reads.
- `backend/src/main/scala/com/helio/domain/connectors/RestPagedFetch.scala` — a page's request ends at the time budget; the loop is tracked.
- `backend/src/main/scala/com/helio/domain/connectors/RestRetry.scala` — the refusal names the unpaged read's time limit.
- `backend/src/main/scala/com/helio/domain/connectors/README.md` — the `http` deadline and the new files.
- `backend/src/test/scala/com/helio/domain/connectors/RestReadDeadlineSpec.scala` — new: the red specs (P1).
- `backend/src/test/scala/com/helio/domain/connectors/RestReadLaneSpec.scala` — new: lanes (tasks 2.2, 2.3, 2.6).
- `backend/src/test/scala/com/helio/domain/connectors/RestReadCapacitySpec.scala` — new: capacity, slow lookup, read time limit (tasks 2.4, 2.5).
- `backend/src/test/scala/com/helio/services/sources/PinnedExchangeSpec.scala` — new: the late response (task 2.7).
- `backend/src/test/scala/com/helio/domain/connectors/ConnectionTestLateBodySpec.scala` — changed as design P4 says.
- `backend/src/test/scala/com/helio/domain/connectors/StallingServer.scala` — adds the accepted-connection count.

## Cycle 2 (evaluation-1.md)

- `RestRequestIssuer.scala`, `RestApiConnectorDriver.scala` — CR1: an unpaged run read past its limit says "Read time limit exceeded" at
  the issuer's refusals too; paged and BigQuery texts are unchanged.
- `RestReadCapacitySpec.scala` — the CR1 test (red output: `red-run/unpaged-time-limit-message-red.txt`).
- `RestEphemeralReads.scala` — CR2: the missing space.
- `design.md` — D5: an unpaged read's parse wait is also capped by the read's time left.
- origin/main (HEL-2235) merged; the new specs and P3 on the merged tree: `suite-run/merged-specs.txt`.
