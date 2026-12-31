## Skeptic Report — design gate (round 4, skeptic-design-4.md)

Reviewed commit: `eaf421e05bfc7006d124698b767b8baa2e005ab0`. Earlier design reports: 3 (`prior-reports.sh`: count=3), all read in full.

### What I verified (with evidence)

- **Order of events.** A new model of D3, D4, D6 and D8 as now written, this time with whole runs that lose the race, retry once and then use the store: 30,000 random histories with late writes, purges at the last value, trims and start over. 0 doubled, skipped or out of order; 892 runs lost twice, and 0 of them missed a row of their start without the waiting flag; 0 read an emptied store; 0 first syncs say "waiting". `/home/matt/Development/helio/.concertino/scratch/HEL-2279/skeptic-design-4/model4.py`, output `model4.txt`. It checks the plan's rules, not code.
- **Append path (D6).** `DataSourceRowAppendOps.store`: `holds` and the names seen only as null are read before the insert and the take-out, and `trim` runs last. `takeOut` needs only `seq`, row counts, sizes and keys, so rows without keys pass. The first payload takes all replaced rows out, so the later ones are plain appends and the count of dropped rows is right.
- **Stale source object.** `runAdmitted` gets its roots loaded before the sync. That is harmless: runs read their roots without the column list (`PipelineRunSupport.scala:135`), stored rows are read by `shape`, and the sync reads the config again. The schema baseline is copied in SQL after the run, so after the sync.
- **Placement (D2).** `backend.execute` in `runAdmitted` follows admission; a failure there lands in the run's own `transformWith`. `preRead` is the engine's one read of the store, and it has no write.
- **Row reading.** `SqlRowReader` gives DECIMAL as `Double` and time stamps as text, as the context says, so the typed cursor beside each row is needed.
- **Edit path.** `SourceConfigEditService.apply` -> `update` -> `reinfer`, and `update` writes the whole config from an earlier read. D8's guard and its own transaction are needed and cover it. `createSqlWritten` is the one create.
- **HEL-2330**, on its branch at `78e158a24`: `ColumnSettings.notShaping` for SQL is `rowCap` and `tlsMode`. D9 holds.
- **V180** is free: `origin/main` and the other worktrees end at V179.
- **C1.** `ci.yml` runs on `ubuntu-latest`, whose image carries a MySQL server; the spec fails there if it does not, so this cannot pass unnoticed.
- `openspec validate --strict`: valid. Every acceptance criterion has a decision, a scenario and a task. Nothing I would cut.

### Stated selection criterion

"Its order (merge columns, insert, take out, trim) keeps the source's column types when the whole store is replaced." (D6) and "keeping is the choice that loses nothing" (D6, the purge case). No overall criterion for the approach is stated.

### Prior change requests

- skeptic-design-1.md #1: "**D4: a sync can stop for good while it says "the next run reads them".** The refusal covers only "all `n+1` rows have one value"." [...] "Decide the rule and add its spec scenario and a test." — RESOLVED (D4 "row `n+1` is kept too"; scenario "One value fills a whole read"; task 3.3)
- skeptic-design-1.md #2, first argument: "**D3.4 and D8: clearing does not make a sync under way fail its version check.** Clearing deletes the state row, so `sync_version` starts again at 0 and an old number can come back." — RESOLVED (D8 empties and keeps the row and raises the number; scenario "Start over and a new first sync during a slow one"; model)
- skeptic-design-1.md #2, second argument: "Also say what a real run does when the second loss was caused by a clearing: "it uses the store" is then an empty store." — RESOLVED (D3: a refusal, on either try; model)
- skeptic-design-1.md #3: "**D3.2c and D7: a first sync that finds no rows is not decided.**" [...] "Add the scenario "empty table, then rows arrive"." — RESOLVED (D3.2c, D3 "A first sync that finds an empty table"; scenario "An empty table")
- skeptic-design-1.md #4, first argument: "**D5: a query with two columns of the same name works with "All rows" on MySQL and fails in every wrapped form.**" [...] "Decide the case (a refusal when saving and in a run) and add its text." — RESOLVED (D3.2a, D5, `texts.md`)
- skeptic-design-1.md #4, second argument: "In the same place, say how a database error in step 2a or 2b at save time is treated." — RESOLVED (D8: "is saved with `fetchError`, as today")
- skeptic-design-1.md #5: "**D8 and D9: what a query edit that keeps the rows does to the source's columns is not said.**" [...] "State it for create and edit" [...] "Add an assertion on the columns to the scenario "A new query, rows kept"." — RESOLVED (D8, last paragraphs; the scenario names the columns; task 4.1)
- skeptic-design-2.md #1, first argument: "**D8 goes around the rule that an access token cannot weaken TLS, and would use the weakened setting first.**" [...] "State in D8 that the settings transaction applies the same check on the locked row, with the same `403` and `409`, and that a weakening patch is refused before the first connection." — RESOLVED (D8 "TLS and access tokens")
- skeptic-design-2.md #1, second argument: "Say too that the check cannot use a weaker mode than the one then stored if the row changes in between, or how that is refused." — RESOLVED (D8: the write answers `409`; the spec delta now says "judged on the source as read ... and again on the stored one when writing")
- skeptic-design-2.md #1, third argument: "Add to task 4.1: a token's patch with `cursorColumn`, `syncMode` or `query` plus `tlsMode: "insecure"` answers `403`, stores nothing and opens no connection." — RESOLVED (task 4.1; scenario "A token and TLS")
- skeptic-design-2.md #2, first argument: "**D4 and D6: "more rows are waiting" stays set when nothing is waiting.**" [...] "A sync that finds nothing changed also writes the flag as this read found it." — RESOLVED (D4, D6)
- skeptic-design-2.md #2, second argument: "And say what the flag is when row `n+1` was kept: the read cannot tell whether more follow, unless it asks for one row more (`n+2`)." — RESOLVED (D3.2c, D4)
- skeptic-design-2.md #2, third argument: "Add an assertion that the flag is off after the last sync to that scenario and to task 3.3." — RESOLVED (both scenarios; task 3.3)
- skeptic-design-3.md #1: "**D4: a first sync of a larger table says "more new rows are waiting", which is false.**" [...] "State: a first sync writes `more_rows_waiting = false` and sets only `older_rows_unread`; only a sync that reads upward sets `more_rows_waiting`. Add "and neither page nor run says that rows are waiting" to the scenario "A first sync of a large table", and the case to task 3.3." — RESOLVED (D4 "a read going UP" and "a first sync writes false"; the scenario; task 3.3; model: 0)
- skeptic-design-3.md #2, first argument: "**D10 and `texts.md`: the number in the run notice is not defined, and the only one at hand is the wrong one.**" [...] "Take the number out" — RESOLVED (D10 "without a number"; the notice in `texts.md` has none)
- skeptic-design-3.md #2, second argument: "Say that both clauses appear when rows were dropped AND more are waiting. Today's `clause` picks one of the two." — RESOLVED (D10, last words of the first paragraph)
- skeptic-design-3.md #3: "**D8: a new column that is empty in the sample still turns to text for good.**" [...] "State that this write saves the merged `untyped` names to the state row in the same transaction, and add this case to the column specs of task 4.1." — RESOLVED (D8; task 4.1; `store` merges with exactly that list, `held.untyped`)

### Criterion drift

Unchanged: both quoted sentences stand as in rounds 1 to 3.

### Verdict: CONFIRM

I found no order of events that loses, doubles or skips a row, no false claim about the existing code, and nothing open that would be built into a wrong result. The notes are small and can be settled while building.

### Non-blocking notes

- **D8, which edits run 2a and 2b.** "Create and edit of an incremental source" also names an edit of the row cap or the TLS setting alone. With a null in the cursor column such an edit would answer `400`, although it did not touch the query. Run the check only when the query, the column or the mode changes (or is being set).
- **D8, `clearStoredRows: true` without a reason to clear** (only a name, the row cap or TLS). The table reads as "kept"; say so, or refuse it. It must not be a silent second "Start over".
- **D8 against the spec delta.** "Without it no edit SHALL remove a stored row" and "A switch to `incremental` clears too, whatever an older backend left behind" disagree for that one leftover case. One clause in the delta settles it.
- **Texts, no last value.** After a first sync of an empty table, line 2 has no `{value}`, and "Nothing is stored yet" is written for "before the first sync" only. Reuse that line, or leave the last value out.
- **Texts, deleted rows.** Nothing beside the setting says that rows deleted in the database stay in Helio. The late-rows note is the place for one short sentence.
- **Texts, "The query has no column "{column}" any more"** also appears on a create, where "any more" is wrong.
- **D3.4, comparing time stamps with zone.** Compare them as instants: two `OffsetDateTime` values of one moment with different offsets are not equal.
- **D11.** On a cursor column without an index, step 2b reads the whole query result on each sync when there is no null. The README should advise an index, and 5.3 could measure that case.
- **A start over during a run fails that run** ("changed while it was being read"), also after the first loss. It is stated and safe; a run by schedule will show it as a failure.
