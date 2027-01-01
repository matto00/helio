# PostgreSQL sources: incoming data is checked for size (HEL-2346)

Every connection to a PostgreSQL source reads through `PgAnswerStream`, which checks the sizes the server states before
the driver reads the data, before and after login, plain and over TLS. The reasons are in the change
`check-postgres-answer-sizes` (design.md).

| File                                           | What it holds                                                               |
| ---------------------------------------------- | --------------------------------------------------------------------------- |
| `PgCheckedSockets.scala`                       | the sockets that put the stream in front of the driver; `PgAnswerStatement` |
| `PgAnswerStream.scala`                         | the input stream: walks what was read, keeps bytes back for the next read   |
| `PgAnswerCheck.scala`, `PgAnswerContent.scala` | message sizes and contents, rows and cells, column types                    |
| `PgAnswerRequests.scala`                       | the requests the driver sends, so each answer is known                      |
| `PgAnswerCounts.scala`                         | totals that have a limit                                                    |
| `PgAnswerHeld.scala`                           | what the driver holds, and the charge to the rows pool                      |
| `PgAnswerLimits.scala`                         | every limit and weight                                                      |

## Limits

- One statement of a read: a message that is not a row at most 1 MiB, one batch of rows at most the fetch limit (32 MiB).
- Everything else (login, pool resets, the driver's type lookups, the connection test): 256 KiB and 1 MiB.
- A size that does not hold ends the read with an error Helio already has, and the connection is closed.
- `maxResultBuffer` is not set: the batch limit has one owner.

## What a read holds

`SqlClaimedRead` and `SqlSyncRead` run each statement inside `PgAnswerStatement.around(conn, account, caps)`. A new reader of a PostgreSQL
source does the same for each statement, around the call that also closes the statement and its result. While it runs,
what the driver holds above the reserve is charged to the account, without waiting; with no room the read is refused as
busy. A pooled connection that keeps more than 640 KiB after a read is closed instead of pooled.

## When changing the driver

The weights and the rules follow what the driver does. After a version change run `PgAnswerWeightsSpec`,
`PgAnswerHeapSpec` (with `HELIO_PG_HELD_EVIDENCE=1`), `PgAnswerPostgresSpec` and `PgStatementSplitSpec`.
