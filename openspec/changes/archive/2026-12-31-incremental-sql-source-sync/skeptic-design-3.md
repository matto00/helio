## Skeptic Report — design gate (round 3, skeptic-design-3.md)

Reviewed commit: `651ca816aaf5293c147985b1b62c6e4bfafd6082`. Earlier design reports: 2 (`prior-reports.sh`: count=2), both read in full.

### What I verified (with evidence)

- **Order of events.** A new model of D3, D4, D6 and D8 as now written (`LIMIT n+2`, the flag written by every sync): 20,000 random histories with deletes, purges, row cap changes, trims, start over and late writes. 0 doubled, skipped or out of order, 0 that fail to catch up, 0 with the flag still set once all is read. It does find change request 1. `/home/matt/Development/helio/.concertino/scratch/HEL-2279/skeptic-design-3/model3.py`, output `model3.txt`. It checks the plan's rules, not code.
- **Append path (D6).** `DataSourceRowAppendOps.store` reads `holds` and `held.untyped` before the insert and the take-out, then trims with `n > 1`. A payload of its own for the extra row makes `trim` cut exactly one old row at 10,000. Holds.
- **Column names seen only as null.** `source_row_state.shape` holds them (`WebhookShapeCodec`), and `store` merges with that list. See change request 3.
- **Who runs the sync.** `runAdmitted` is reached only after admission, `isDry` is known there, and a throw inside `runFuture` lands in the run's own failure path. Step inputs are found by `BilledNodeReads.secondarySourceIdOf`. The engine already reads a second source of another owner under the pipeline's access rule (`PipelineExecutionContext.secondaryRows`), and D3 writes as that source's owner. Runs cannot be cancelled by a user today.
- **Refusal texts reach the user.** `PipelineRunSupport` shows the text of a `SourceReadLimitException` and hides every other root failure behind "Pipeline execution failed". `SizeRefusals` matches by text, so the new refusals do not mark a pipeline as too large.
- **Create paths.** The route, inline pipeline roots and proposals all go through `SourceService.createSqlWritten`, so one check there covers them.
- **TLS (D8)** against `sql-connection-tls` and `DataSourceWriteOps.update`: the check is made before the connection and again on the locked row. Holds.
- **Notice.** `PipelineTruncationNotice` and `TruncatedRead.rowsRead`: see change request 2.

### Stated selection criterion

"Its order (merge columns, insert, take out, trim) keeps the source's column types when the whole store is replaced." (D6) and "keeping is the choice that loses nothing" (D6, the purge case). No overall criterion for the approach is stated.

### Prior change requests

- skeptic-design-1.md #1: "**D4: a sync can stop for good while it says "the next run reads them".** The refusal covers only "all `n+1` rows have one value". When the first `n` rows all hold the last value V and row `n+1` holds a newer one, the plan keeps `n` rows, the cursor stays V, the digest matches, nothing is stored, and every later sync does the same. No error appears." [...] "Decide the rule and add its spec scenario and a test." — RESOLVED (D4 "row `n+1` is kept too"; scenario "One value fills a whole read"; task 3.3; the model always catches up)
- skeptic-design-1.md #2, first argument: "**D3.4 and D8: clearing does not make a sync under way fail its version check.** Clearing deletes the state row, so `sync_version` starts again at 0 and an old number can come back." — RESOLVED (D8 empties and keeps the row and raises the number; own scenario; model)
- skeptic-design-1.md #2, second argument: "Also say what a real run does when the second loss was caused by a clearing: "it uses the store" is then an empty store." — RESOLVED (D3: a refusal)
- skeptic-design-1.md #3: "**D3.2c and D7: a first sync that finds no rows is not decided.**" [...] "Add the scenario "empty table, then rows arrive"." — RESOLVED (D3.2c "without a stored last value"; scenario "An empty table"; see the first note below for one word)
- skeptic-design-1.md #4, first argument: "**D5: a query with two columns of the same name works with "All rows" on MySQL and fails in every wrapped form.**" [...] "Decide the case (a refusal when saving and in a run) and add its text." — RESOLVED (D3.2a, D5, `texts.md`)
- skeptic-design-1.md #4, second argument: "In the same place, say how a database error in step 2a or 2b at save time is treated." — RESOLVED (D8: saved with `fetchError`)
- skeptic-design-1.md #5: "**D8 and D9: what a query edit that keeps the rows does to the source's columns is not said.**" [...] "State it for create and edit" [...] "Add an assertion on the columns to the scenario "A new query, rows kept"." — RESOLVED (D8, merged under the lock; the scenario names the columns). The merge misses one thing: change request 3.
- skeptic-design-2.md #1, first argument: "**D8 goes around the rule that an access token cannot weaken TLS, and would use the weakened setting first.**" [...] "State in D8 that the settings transaction applies the same check on the locked row, with the same `403` and `409`, and that a weakening patch is refused before the first connection." — RESOLVED (D8, "TLS and access tokens")
- skeptic-design-2.md #1, second argument: "Say too that the check cannot use a weaker mode than the one then stored if the row changes in between, or how that is refused." — RESOLVED (D8: "if the stored mode is strengthened in between, the write answers `409`")
- skeptic-design-2.md #1, third argument: "Add to task 4.1: a token's patch with `cursorColumn`, `syncMode` or `query` plus `tlsMode: "insecure"` answers `403`, stores nothing and opens no connection." — RESOLVED (task 4.1; scenario "A token and TLS")
- skeptic-design-2.md #2, first argument: "**D4 and D6: "more rows are waiting" stays set when nothing is waiting.**" [...] "A sync that finds nothing changed also writes the flag as this read found it." — RESOLVED (D4 "every sync writes it, also one that stores nothing"; D6; model: 0 left set). The new sentence is wrong for a first sync: change request 1.
- skeptic-design-2.md #2, second argument: "And say what the flag is when row `n+1` was kept: the read cannot tell whether more follow, unless it asks for one row more (`n+2`)." — RESOLVED (D3.2c, D4 `n+2`)
- skeptic-design-2.md #2, third argument: "Add an assertion that the flag is off after the last sync to that scenario and to task 3.3." — RESOLVED (both scenarios; task 3.3)

### Criterion drift

Unchanged: both quoted sentences stand as in rounds 1 and 2.

### Verdict: REFUTE

The sync stays sound: no order of events loses, doubles or skips a row. Three sentences would be built into something wrong that the user sees. Each is a small edit.

### Change Requests

1. **D4: a first sync of a larger table says "more new rows are waiting", which is false.** The new text: "`more_rows_waiting` says whether this read returned more rows than it kept, and every sync writes it". A first sync reads downward, so its extra rows are the OLDER ones, which are never read. Built as written, both flags are set.
   - The plan's own scenario, 10 rows and a row cap of 4: `older_unread True, more_waiting True` (`model3.txt`).
   - With the default cap this is every table of more than 1,000 rows. The page says "More new rows are waiting. The next run reads them." beside "Older rows were not read.", and the first run is marked partial. This contradicts owner decision 2.
   - State: a first sync writes `more_rows_waiting = false` and sets only `older_rows_unread`; only a sync that reads upward sets `more_rows_waiting`. Add "and neither page nor run says that rows are waiting" to the scenario "A first sync of a large table", and the case to task 3.3.

2. **D10 and `texts.md`: the number in the run notice is not defined, and the only one at hand is the wrong one.** The text is "this run read {n}, and the next run reads on from there". D7 and D10 carry a yes/no only. The existing notice fills its number from `TruncatedRead.rowsRead`, which is ALL stored rows. A source holding 5,000 rows with a row cap of 1,000 would say that one run reads 5,000 new rows. A preview, or a run that lost the race twice, has read no new rows at all, but reads the same flag.
   - Take the number out, for example: `Source "{name}" has more new rows than one run reads. The next run reads on from there.` Or define what it counts, and store and carry it.
   - Say that both clauses appear when rows were dropped AND more are waiting. Today's `clause` picks one of the two.

3. **D8: a new column that is empty in the sample still turns to text for good.** D8 merges the sample's columns "with the names the sample saw only as null, so an empty sample column cannot turn a number column into text". It does not say that the merged list of such names is saved. The next sync merges with the names in `source_row_state.shape` (`store`, `held.untyped`).
   - Order of events: 5 rows are stored; the owner adds `discount` to the query and keeps the rows; all 100 sampled values are null, so the column is listed as string. The state does not record it as "only null so far". The next sync brings numbers, `ColumnMerge.joined(string, integer)` gives string, and it stays string until "Start over".
   - State that this write saves the merged `untyped` names to the state row in the same transaction, and add this case to the column specs of task 4.1.

### Non-blocking notes

- **D3, "A sync that finds an empty table saves ... no last value".** Say "a first sync". A later sync that reads no row (the newest row was deleted, nothing newer) must keep its last value: without it the next first sync would add the rows below it a second time. D6 implies this; a test should name it.
- **D8, a lost query edit.** An edit that read the source in `replace` mode and is written after a switch to `incremental` goes through `update`, which keeps the stored query. The user's new query is then dropped without a word. A `409` as for other lost edits is clearer.
- **TLS race.** In the race D8 describes, the check has already contacted the database when the `409` comes, while `sql-connection-tls` says a refusal does not contact the source. It is accepted in D8; the delta's "before any connection is made" should say it is about the source as read.
- **For the MySQL and value specs (not probed here).** Unsigned `BIGINT` can pass `Long`. A decimal column that becomes an integer column keeps its class, so a stored `3.5` cannot be bound as `Long`. The driver's own `connectionTimeZone` also decides how an `OffsetDateTime` parameter is written, so run the clock-change spec with a JVM zone other than UTC.
- **Texts.** On MySQL the previews before the first sync are ordinary reads, so they show the server's zone although the hint says UTC.
- **Failure type.** The refusals must be `SourceReadLimitException`s, or a run shows only "Pipeline execution failed".
