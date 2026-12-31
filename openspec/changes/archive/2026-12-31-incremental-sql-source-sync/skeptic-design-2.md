## Skeptic Report — design gate (round 2, skeptic-design-2.md)

Reviewed commit: `3d411f7c90700eeabb870ce401e7b6d6e0177aa5`. Earlier design reports: 1 (`prior-reports.sh`: count=1), read in full.

### What I verified (with evidence)

- **Order of events.** An own model of D3, D4, D6 and D8 as now written, with deletes, purges of the last value, row cap changes, trims, start over and syncs that write late: 40,000 random histories, 0 with a doubled, skipped or out-of-order row, 0 that fail to catch up. It did find change request 2. `/home/matt/Development/helio/.concertino/scratch/HEL-2279/skeptic-design-2/model2.py`, output `model2.txt`. It checks the plan's rules, not code.
- **Second lost race (by reading).** The second winner passed the version check on the first winner's version, so it read after this sync began. After a clearing, either `last_synced_at` is empty (refused) or a still later first sync has filled the store. Holds.
- **Append path.** `DataSourceRowAppendOps.store` reads `holds` before the take-out, inserts, takes out, trims, writes. A `Decision` with every row incoming passes `keptOf` and `takeOut` unchanged, across payloads and with `skipped_rows`. D6 holds.
- **Callers and reads.** Sync in `runAdmitted` under `!isDry` covers real runs only. `preRead` is the engine's one read of the store. `unarmedWebhookDeliveries` skips `run_armed` rows, so D6's auto-run claim holds. `readStoredWebhookRows` starts from the payloads, so it needs another way to say "synced, but empty"; D7 and the "An empty table" scenario cover it.
- **Settings.** Host, port, database and user are create-only (`SourceConfigEditService.CreateOnly`), so comparing query and cursor column in D3.4 is enough. `WebhookSettingsWrite` retries its marker check 3 times.
- **HEL-2330**, still open, on its branch: `ColumnSettings.notShaping` for SQL is `rowCap`, `tlsMode`. D9 holds.
- **Limits.** Default row cap 1,000, deadline 30 s, store 10,000 / 16 MiB / 128 MiB, live rule 1,000 rows: as stated.
- **TLS rule.** `DataSourceWriteOps.update` (its comment: "the one write of a whole config") and `openspec/specs/sql-connection-tls/spec.md` 173-219: see change request 1.

### Stated selection criterion

"Its order (merge columns, insert, take out, trim) keeps the source's column types when the whole store is replaced." (D6) and "keeping is the choice that loses nothing" (D6, the purge case). No overall criterion for the approach is stated.

### Prior change requests

- skeptic-design-1.md #1: "**D4: a sync can stop for good while it says "the next run reads them".** The refusal covers only "all `n+1` rows have one value". When the first `n` rows all hold the last value V and row `n+1` holds a newer one, the plan keeps `n` rows, the cursor stays V, the digest matches, nothing is stored, and every later sync does the same. No error appears." [...] "Decide the rule and add its spec scenario and a test." — RESOLVED (D4 "row `n+1` is kept too"; scenario "One value fills a whole read"; task 3.3; the model always catches up). The new rule brings the wrong flag of request 2 below.
- skeptic-design-1.md #2, first argument: "**D3.4 and D8: clearing does not make a sync under way fail its version check.** Clearing deletes the state row, so `sync_version` starts again at 0 and an old number can come back." — RESOLVED (D8 empties and keeps the row and raises the number; own scenario; task 3.3; model)
- skeptic-design-1.md #2, second argument: "Also say what a real run does when the second loss was caused by a clearing: "it uses the store" is then an empty store." — RESOLVED (D3: a refusal)
- skeptic-design-1.md #3: "**D3.2c and D7: a first sync that finds no rows is not decided.**" [...] "Add the scenario "empty table, then rows arrive"." — RESOLVED (D3.2c "without a stored last value"; D3; scenario "An empty table")
- skeptic-design-1.md #4, first argument: "**D5: a query with two columns of the same name works with "All rows" on MySQL and fails in every wrapped form.**" [...] "Decide the case (a refusal when saving and in a run) and add its text." — RESOLVED (D3.2a, D5, `texts.md`)
- skeptic-design-1.md #4, second argument: "In the same place, say how a database error in step 2a or 2b at save time is treated." — RESOLVED (D8: "Every other failure ... is saved with `fetchError`")
- skeptic-design-1.md #5: "**D8 and D9: what a query edit that keeps the rows does to the source's columns is not said.**" [...] "State it for create and edit" [...] "Add an assertion on the columns to the scenario "A new query, rows kept"." — RESOLVED (D8, written under the lock and merged when rows are stored; scenario extended; task 4.1)

### Criterion drift

Unchanged: both quoted sentences stand as in round 1.

### Verdict: REFUTE

The sync itself is sound: I found no order of events that loses, doubles or skips a row. Two points outside it would be built wrongly from the text. Both are small edits.

### Change Requests

1. **D8 goes around the rule that an access token cannot weaken TLS, and would use the weakened setting first.** `sql-connection-tls` (173-219) demands that a token's PATCH that turns verification off is refused with `403` on the locked stored row, stores nothing, and "SHALL NOT contact the source". It also demands `409` when the patch would put back an older, weaker mode. Today only `DataSourceRepository.update` enforces this. D8 moves edits of the mode, the cursor column and an incremental source's query to a second transaction that also writes the config, and the plan does not name the rule. D8 also runs steps 2a and 2b against the database before that write.
   - Order of events: a token sends `{query: "...", tlsMode: "insecure"}` for a `verify` source that keeps its password. The check connects with the merged config, so with the stored password over unverified TLS. The new transaction then has no TLS check and saves it.
   - State in D8 that the settings transaction applies the same check on the locked row, with the same `403` and `409`, and that a weakening patch is refused before the first connection. Say too that the check cannot use a weaker mode than the one then stored if the row changes in between, or how that is refused.
   - Add to task 4.1: a token's patch with `cursorColumn`, `syncMode` or `query` plus `tlsMode: "insecure"` answers `403`, stores nothing and opens no connection.

2. **D4 and D6: "more rows are waiting" stays set when nothing is waiting.** D4 sets `more_rows_waiting` whenever more than `n` rows were left. D6 writes "only `last_synced_at`" when nothing changed. Together:
   - Row cap 1, id 1 stored, id 2 added. The sync reads 2 rows, keeps both, sets the flag. Every later sync finds id 2 unchanged and leaves the flag. The same with row cap 3 and values 2, 2, 2, 3 (both in `model2.txt`), which is the plan's own scenario "One value fills a whole read".
   - Any row cap: a sync stops with rows waiting, and the waiting rows are deleted at the source before the next one.
   - The page then says "More new rows are waiting" and every run is marked partial with "has more new rows than one run reads", until a newer row arrives. That contradicts "Catching up": only runs before the last carry the notice.
   - Decide both halves. A sync that finds nothing changed also writes the flag as this read found it. And say what the flag is when row `n+1` was kept: the read cannot tell whether more follow, unless it asks for one row more (`n+2`). Add an assertion that the flag is off after the last sync to that scenario and to task 3.3.

### Non-blocking notes

- **D4 at 10,000.** `trim` never cuts the newest payload (`WHERE n > 1`), so 10,001 short rows in one payload stay 10,001. Round 1 said the trim handles this; that was wrong. Harmless, but split the last row off or accept it knowingly.
- **D8, marker.** HEL-606's marker holds the newest payload's id, so a sync that stores rows during the database check makes the edit start again, three times at most. Compare the config only, and take the row count under the lock.
- **D8, columns from the sample.** `ColumnMerge` needs the names seen only as null (`untyped`). `CreateSourceEnvelope` does not carry them. Without them, a column that is null in all 100 sample rows turns a kept number column into text for good.
- **D3.2a on MySQL.** The duplicate-name refusal arrives as error 1060 from the statement itself, not from its columns, so it has to be mapped there; otherwise D8 saves it as an ordinary query error.
- **Texts.** `ColumnMerge`'s refusals (over 1,000 columns, names too long) speak of "deliveries" and "switching the source to replace". A SQL source can reach them and needs its own words.
- **D3, first loss.** Say that a retry which finds the source in `replace` mode or gone is the same refusal.
