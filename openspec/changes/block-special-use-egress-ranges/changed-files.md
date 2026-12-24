# Changed files

- `backend/src/main/scala/com/helio/services/sources/ContentSourceSupport.scala` — prefix table and matcher for the special-use ranges, used by `isBlockedAddress`
- `backend/src/test/scala/com/helio/services/sources/ContentSourceSupportBlockedRangesSpec.scala` — new: both edges of every range, the IPv4-mapped form, the documentation ranges
- `backend/src/test/scala/com/helio/domain/connectors/SqlHostSeamBlockedClassesSpec.scala` — rows for the new ranges, both dialects
- `backend/src/test/scala/com/helio/services/sources/RestConnectorEgressGuardSpec.scala` — rows for the new ranges, plus two refusals through a real `RestApiConnectorDriver` read

## Red run (before the fix)

`red-run.txt`: the three specs above in a loopback-only network namespace, 141 run, 80 failed (12 in the pure spec, 22 SQL,
46 REST). Connect attempts in it fail with "Network is unreachable". With the fix the same three specs are 141 of 141.

## Mutation runs (pure spec only, production file restored afterwards)

| Ranges mutated | Mutation | Red tests |
| --- | --- | --- |
| all 11 | one bit longer | all 11 range rows (`mutation-longer.txt`) |
| all but `64:ff9b:1::/48` | one bit shorter | 9 of 10: `0.0.0.0/8`, `100.64.0.0/10`, `192.0.0.0/24`, `198.18.0.0/15`, `::/96`, `::ffff:0:0:0/96`, `64:ff9b::/96`, `2001::/32`, `2002::/16` (`mutation-shorter.txt`) |
| `240.0.0.0/4` | one bit shorter | none, as expected: `/3` adds only multicast space, already refused |
| `64:ff9b:1::/48` alone | `/47` | its own row and the `64:ff9b::/96` row (`mutation-local-nat64-shorter.txt`) |

Dropping the whole table is the red run: each range's own test is red.

## REST read limits (task 1.2: checked, no code added)

Paths are under `backend/src/main/scala/com/helio/`.

| Read path | Call site | Limit applied | Limit |
| --- | --- | --- | --- |
| Saved-connector fetch, preview, infer, run (every page) | `domain/connectors/RestApiConnectorDriver.scala:88,158,171,249,320` | `domain/connectors/RestRequestIssuer.scala:197` `toStrict(timeout, limit)` | `limitOf` (`RestApiConnectorDriver.scala:119`, `domain/engine/SourceReadLimits.scala:386`) |
| Saved-connector connection test | `RestApiConnectorDriver.scala:211` | `RestRequestIssuer.scala:283` `countWithinLimit` | same |
| Bare-URL fetch and infer | `domain/connectors/RestEphemeralReads.scala:40,52,69` | `RestRequestIssuer.scala:197` | server default (`RestRequestIssuer.scala:48`) or range-checked `maxResponseBytes` |
| Bare-URL connection test | `RestEphemeralReads.scala:47` | `RestRequestIssuer.scala:283` | same |
| Non-2xx bodies | `domain/connectors/RestResponseReads.scala:28`, `RestRequestIssuer.scala:285` | `readBodyPrefix` | `RemoteErrorText.MaxBodyBytes` (4096) |
| Google Sheets | the REST driver above | as above | as above |
| BigQuery | `domain/connectors/BigQueryConnectorDriver.scala:162` | `RestRequestIssuer.scala:197` | server default |
| Cloud Storage, S3 | `GcsObjectStoreClient.scala:43,50`, `S3ObjectStoreClient.scala:79` | `GuardedObjectFetch.scala:58` `toStrict(timeout, maxBytes)` | per-call `maxBytes` |
| URL content sources | `services/sources/ContentSourceSupport.scala` `fetchUrl` | `toStrict(timeout, fetchSizeLimitBytes)` | 100 MiB, then the per-kind ceiling |

Pinned by `RestApiConnectorDriverErrorCapSpec` ("2xx size ceiling" and "error body read bound"), `RowCapReadPathsSpec`,
`SourceReadLimitSourceStatusSpec`, `GuardedObjectFetchSpec`, `GcsConnectorDriverSpec` and `S3ObjectStoreClientSpec`.

## Full backend suite

10 shards (`testFull`, `HELIO_TEST_SHARD_COUNT=10`): 15034 tests run, 0 failed, 23 canceled, 1383 suites completed, 0 aborted.
