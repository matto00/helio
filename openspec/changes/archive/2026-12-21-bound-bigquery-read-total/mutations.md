# Mutations (HEL-2211, constraint C2)

Each row changes one line (the line numbers are those of the final code), runs the BigQuery specs, saves the whole runner output in `evidence/` with a plain
redirect, and restores the line. Runs 1 to 6 used `testOnly com.helio.domain.connectors.BigQueryRead*`; runs 7 to 13 used
`testOnly com.helio.domain.connectors.BigQuery* com.helio.services.sources.BigQuerySourceServiceSpec`. "Failing" counts failed tests of that run.

| # | Guard | File:line | Before | After | Failing | Evidence |
| - | ----- | --------- | ------ | ----- | ------- | -------- |
| 1 | total budget check | `BigQueryHeldRows.scala:58` | `if (counted + bytes > budgetBytes) Left(` | `if (false && counted + bytes > budgetBytes) Left(` | 6 | `mutation-1-no-budget-check.txt` |
| 2 | charge while reading | `BigQueryHeldRows.scala:59` | `else if (account != null && !account.charge(bytes))` | `else if (false && account != null && !account.charge(bytes))` | 4 | `mutation-2-no-charge-while-reading.txt` |
| 3 | estimate before building | `BigQueryHeldRows.scala:50-51` | `take(estimate).map { _ => val built = BigQueryTypes.row(...)` | `val built = BigQueryTypes.row(...)` first, then `take(estimate).map { _ =>` | 1 | `mutation-3-estimate-after-building.txt` |
| 4 | rows dropped at the deadline | `BigQueryConnectorDriver.scala:186` | `transform { r => held.close(); reads.finish(); r }` | `transform { r => reads.finish(); r }` | 1 | `mutation-4-no-held-close-at-deadline.txt` |
| 5 | reservations on | `BigQueryConnectorDriver.scala:169` | `val reads    = ReadReservations(requestPools)` | `val reads    = ReadReservations.Off` | 4 | `mutation-5-reservations-off.txt` |
| 6 | limit error unprefixed | `BigQueryReader.scala:74` | `case Left(e) if SourceReadLimits.isLimitError(e) => Left(e)` | `case Left(e) if false && SourceReadLimits.isLimitError(e) => Left(e)` | 2 | `mutation-6-limit-error-prefixed.txt` |
| 7 | `isLimitError` knows the total message | `SourceReadLimits.scala:116` (last line of `isLimitError`) | `... \|\| e.startsWith(StoredRowCapPrefix) \|\| e.startsWith(BigQueryTotalPrefix)` | `... \|\| e.startsWith(StoredRowCapPrefix)` | 5 (service 422/fetchError, refusal mapping, run, both total-limit tests) | `mutation-07-islimiterror-term.txt` |
| 8 | driver claims `maxRows + 1` | `BigQueryConnectorDriver.scala:253` | `bigQueryClaimBytes(maxRows + 1, readBudgetBytes)` | `bigQueryClaimBytes(maxRows, readBudgetBytes)` | 1 (claim equality) | `mutation-08-claim-max-rows.txt` |
| 9 | 10 s cap on slot and pool waits | `BigQueryConnectorDriver.scala:155` | `defaultReadPools.acquireTimeout.min(SourceReadLimits.SourceRowsRequestWaitSeconds.seconds), ...` | `defaultReadPools.acquireTimeout, ...` | 1 (wait cap) | `mutation-09-no-10s-wait-cap.txt` |
| 10 | 2 s server-side poll | `BigQueryReader.scala:85` | `private def pollMs: Long = math.min(PollWaitMs, remainingMs)` | `private def pollMs: Long = remainingMs` | 1 (poll) | `mutation-10-poll-whole-remaining-time.txt` |
| 11 | budget refusal beats busy | `BigQueryHeldRows.scala:58-59` | budget check, then `account.charge` | `account.charge` first, then the budget check | 1 (total, not busy) | `mutation-11-charge-before-budget.txt` |
| 12 | a closed holder refuses adds | `BigQueryHeldRows.scala:63` | `lock.synchronized { closed = true; rows = Vector.empty }` | `lock.synchronized { rows = Vector.empty }` | 1 (closed holder) | `mutation-12-close-allows-later-add.txt` |
| 13 | page kept inside `reads.extracting` | `BigQueryReader.scala:90` | `reads.extracting {` | `Some {` | 0 (survives) | `mutation-13-keep-outside-extracting.txt` |

Mutation 13 survives and is recorded as such. It is an equivalent mutation in this code: a closed read is already answered with the timeout message by the
`ended` check in `send` (the evaluator's mutation removing it failed 2 tests) and a closed `BigQueryHeldRows` refuses any `add` (mutation 12), so the only thing
`extracting` adds is keeping the page's parse reservation across a `finish()` that lands inside a few instructions between those two checks and the row
count. That window cannot be hit from a test without a hook inside the reader, and the reservation is released at the end of the read either way
(`reads.finish()`), so the guard is kept as the documented `RestPagedFetch` pattern, not as a tested one.
