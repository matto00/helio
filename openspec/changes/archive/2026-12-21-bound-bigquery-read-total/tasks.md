## Standing Constraints

- [C1] Never read, search or print any .env file or scripts/concertino/.concertino.env; no environment dumps.
- [C2] Red first: commit the verbatim red output as .txt before any implementation code; every guard has a recorded mutation.
- [C3] The estimate is taken and charged before a row is built or kept; `rootClaim` and the driver's own claim use one helper.
- [C4] No limit error repeats response text, a token or a key.
- [C5] No file this change adds or grows ends over about 400 lines.

### Tests (red first)

- [x] 1.1 `BigQueryReadTotalLimitSpec` (stub, real 192 MB limit, compiles on today's code): several pages each under 8 MiB whose rows pass the limit are refused with the total-size message, in query mode and in table mode, and no further page is requested
- [x] 1.2 Same spec: with an injected `RowsHold`, the held bytes have grown by page one's estimate when the request for page two arrives (query and table mode)
- [x] 1.3 Run it on today's code, save the raw output to `evidence/red-run.txt`, commit tests and output before any implementation

### Backend

- [x] 2.1 `SourceReadLimits`: budget, claim helper, the total-size and page-limit messages, `isLimitError`; `PerPrincipalBusyMessage` and `LargeReadGate.BusyMessage` reworded for BigQuery, with the specs that repeat the text
- [x] 2.2 `BigQueryRowEstimate`: row and schema estimates from the raw reply (D2)
- [x] 2.3 `BigQueryHeldRows`: `useSchema`, `add`, `close` (D1, D3)
- [x] 2.4 `BigQueryReader`: rows go through `BigQueryHeldRows` in both modes inside `reads.extracting`; `issuePage` with reservations and the time left as body timeout; an overdue deadline or a closed `reads` gives `timeoutMessage` after any result; 2 s poll; limit errors unprefixed; rows before a schema fail (D1, D4, D5)
- [x] 2.5 `BigQueryConnectorDriver`: seams (D8), one `ReadReservations` per read with its principal over a 10 s view of the shared pools, inference in a rows unit, release in `withReader` (D6); drop the charge after the read
- [x] 2.6 `SourceBigQueryOps` and `SourcePreviewRoutes`: pass the caller to `/infer` and `/test`; `EnginePreReadOps.rootClaim` uses the claim helper
- [x] 2.7 Update the connectors README (http transport, BigQuery limits) and the BigQuery line of the helio-api-contract skill (and the two old busy-message quotes in it, plus a MODIFIED delta spec for `source-read-limits`)

### Tests

- [x] 3.1 `BigQueryRowEstimateSpec`: the estimate is never below `RestRowEstimate.bytes` of the built row (generated scalars, long numbers (33 digits with `E-38` inside a record too), non-string cells, short timestamps, control characters, nested and repeated records with long names, missing cells); schema estimate
- [x] 3.2 Measure retained heap against the estimate for narrow, wide, number, timestamp, null, long-text and nested shapes, and the peak while one large nested cell is rendered; record in `measurements.md` with the raw run output
- [x] 3.3 Ordinary multi-page reads: every row, order and truncation unchanged in both modes; a repeated schema is used once
- [x] 3.4 Release: with injected pools, rows pool, slots, body and parse pools return to their starting values after success, total limit, busy pool, a later page's API error, a body over the page limit, a dense page and the deadline (rows dropped while a request is in flight)
- [x] 3.5 Preview (`fetchInUnit`, 10 rows) and inference are limited and charged; the refusal is `422` on preview, refresh and infer, `503` when the pool is busy, and `fetchError` on create
- [x] 3.6 A run over a BigQuery root reports the named limit message; `rootClaim` equals the driver's claim
- [x] 3.7 Empty pages with a token end in the timeout message with no rows held; an amplified nested column is refused before its text is built
- [x] 3.8 A stalled body and a wait that crosses the deadline give the timeout message; slots held past the (injected, short) wait give the busy text with no request sent; rows before a schema fail
- [x] 3.8a `/infer` and `/test` take slots under the caller's id
- [x] 3.9 Mutations with recorded red output: no budget check, charge only after the read, estimate after building, no `held.close` at the deadline, `ReadReservations.Off`, limit error prefixed again
- [x] 3.10 Full backend suite in shards; `scala-quality` and the other hook checks
