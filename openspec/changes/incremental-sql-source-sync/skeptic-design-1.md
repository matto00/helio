## Skeptic Report — design gate (round 1, skeptic-design-1.md)

Reviewed commit: `03009fc01ca4294d68b969a7a036a9163bda6bcc`. No earlier design report (`prior-reports.sh`: count=0).

### What I verified (with evidence)

- **Append path.** `DataSourceRowAppendOps.store` merges columns, inserts, takes out, trims, then writes state and columns, in that order. `holds` is read before the take-out, so the types are kept when the whole store is replaced. A `Decision` whose `incoming` is every row passes `keptOf` unchanged. `takeOut` works on row indexes across payloads and respects `skipped_rows`. `trim` drops only the oldest rows and keeps the newest payload whole. D6's "rows at V are the newest live rows" holds with several payloads and with trimming.
- **What `update` writes today.** The whole config for a SQL source, from an earlier read, unlocked except for tokens (`DataSourceWriteOps.scala` 58-103). D8's guard is needed, and planned (2.3).
- **Who calls the engine.** `backend.execute` is called by `PipelineRunExecutor.runAdmitted` (real and dry), `PipelineRunPreview` (2 calls) and `PipelineRunBackfill` (2 calls). `loadRowsWithStats` is called by the sample and by the engine's secondaries. Placing the sync in `runAdmitted` under `!isDry` covers every real trigger and no preview.
- **After a second lost race.** The argument in D3 is right when both losses came from syncs: the second winner read its cursor after the first winner's commit, so after this sync began.
- **HEL-2330.** Read on its branch: `ColumnSettings.notShaping` lists only `rowCap` and `tlsMode` for SQL, so D9's first claim holds.
- **Placeholders in the user's text.** Today's reader already uses `prepareStatement(config.query)`, so a bound parameter brings no new problem with `?`.
- **Wrapping.** Probed on a throwaway MariaDB 13.1.2 (socket only, stopped by its own PID): a CTE with a trailing `--` comment and a parenthesised `UNION ALL` both work wrapped. A join with a repeated column name does not (change request 4). Output: `/home/matt/Development/helio/.concertino/scratch/HEL-2279/skeptic-design/mariadb.txt`.
- **Order of events.** A literal model of D3, D4, D6 and D8 with 20,000 random histories: `model.py`, output `model.txt`, in the same folder. It confirms change requests 1 and 2. With clearing changed as in request 2, 0 of 20,000 histories double or skip a row; as designed, 371 do. The model checks the rules of the plan, not code.
- **Acceptance criteria.** Each has a decision and a task. The two that the plan does not meet as written are named in requests 1 and 2.
- **Over-building.** Nothing I would cut. The digest is what makes a 5 s schedule with no news cheap.

### Stated selection criterion

"Its order (merge columns, insert, take out, trim) keeps the source's column types when the whole store is replaced." (D6, for reuse of HEL-609's path) and "keeping is the choice that loses nothing" (D6, the purge case). No overall criterion for the approach is stated.

### Verdict: REFUTE

The approach is sound. Two orders of events break stated criteria, and three points are open enough to be built wrongly. All five are small changes to the text.

### Change Requests

1. **D4: a sync can stop for good while it says "the next run reads them".** The refusal covers only "all `n+1` rows have one value". When the first `n` rows all hold the last value V and row `n+1` holds a newer one, the plan keeps `n` rows, the cursor stays V, the digest matches, nothing is stored, and every later sync does the same. No error appears.
   - Example, row cap 3, values 1, 2, 2, 2, 3: the first later sync ends at 2, and all following ones read 2, 2, 2 again; 3 is never stored.
   - With `rowCap` 1, which is allowed, this happens on every source with a growing id at the second row.
   - This breaks "nothing is skipped for good" and the "Catching up" scenario.
   - Decide the rule and add its spec scenario and a test. One that works: when the first `n` rows share one value and row `n+1` differs, keep row `n+1` too. All rows of that value have then been read, and the cursor always moves (checked in `model_fix.py`). At `n` = 10,000 the store's own trim handles the extra row. The refusal for `n+1` equal values stays.

2. **D3.4 and D8: clearing does not make a sync under way fail its version check.** Clearing deletes the state row, so `sync_version` starts again at 0 and an old number can come back. Order of events:
   - rows 1-3 are stored at version 1; sync S1 reads version 1 and reads rows from 3 on;
   - "Start over" deletes the state; sync S2 does a first sync, stores 1-5, version 1;
   - S1 writes: version 1 equals 1, query and column are unchanged, so it is accepted. The store holds 1, 2, 3, 4, 3, 4, 5.

   The same happens with a switch to `replace` and back. The simpler case (never synced, S1 reads, another sync stores, start over, S1 writes) breaks the scenario "that read is not stored". Make the token one that can't return: clearing keeps the state row, empties it and raises `sync_version`, or the row carries a random id that is compared. Correct the sentence in D8, D7's "has synced" if needed, and name this order of events in the tests of 3.3. Also say what a real run does when the second loss was caused by a clearing: "it uses the store" is then an empty store.

3. **D3.2c and D7: a first sync that finds no rows is not decided.** "Has synced" means `last_synced_at` is set, and "later syncs" bind the last value. After a first sync of an empty table there is no last value. Built as written, `>= NULL` never returns a row and the source stays empty for good. State that a sync without a stored cursor value is read as a first sync, and that a source synced with no rows is read from the store as empty. Add the scenario "empty table, then rows arrive".

4. **D5: a query with two columns of the same name works with "All rows" on MySQL and fails in every wrapped form.** `SELECT a.*, b.* FROM a JOIN b ...` gives `ERROR 1060 Duplicate column name 'id'`, whichever column is the cursor. The plan refuses a repeated name only for the cursor column. `texts.md` has no text for this, and `SqlFailureMessage` gives database errors a generic message, so the owner can't see what to change. Decide the case (a refusal when saving and in a run) and add its text. In the same place, say how a database error in step 2a or 2b at save time is treated. "Refuse what they find" and "a database that does not answer is not a refusal" leave a query error open.

5. **D8 and D9: what a query edit that keeps the rows does to the source's columns is not said.** Today a changed query goes to `reinfer` -> `CreateSourceEnvelope.buildSql` -> `upsertInferredSchema`, which replaces the column list with that of a 100-row sample. On an incremental source this drops the columns that the kept rows still have, outside the source lock. It also overwrites what a sync has just merged. HEL-2330 does not stop it, because the settings are the same. D9 rules this out for refresh only. State it for create and edit: for instance, merge under the lock when rows are stored, or leave the columns to the next sync. Add an assertion on the columns to the scenario "A new query, rows kept".

### Non-blocking notes

- **Roll-out risk is understated.** An older backend does write: a config edit on it decodes without the two keys and stores the whole config, which switches the source to `replace` and leaves rows and cursor behind. D8's "to `incremental`: nothing is stored yet" is then false, and a later switch would go on from an old cursor. Clearing whatever is stored on a switch to `incremental` closes this.
- **D3.4 and the engine.** Two roots or steps that read one source are synced once, but each reads the store by its own statement, as webhooks do. Fine; worth one sentence.
- **D2, rows pool.** Say that the sync claims with the run's own claim budget (`truncationSink.claimBudget`). A run started inside an open schema unit must not wait.
- **Figures before the first recorded run.** `LiveScheduleFacts` and `PipelineCostInputGathering` count stored rows for the webhook kind only. Check whether an incremental SQL source should be counted too.
- **D11, index use.** On PostgreSQL an integer column compared with a `numeric` parameter does not use its index. Bind by the column's actual type, `Long` for integer columns, and check it in 5.3.
- **Texts.** "Raise the row cap" is no help when `n` is already 10,000. There is no text for unbalanced parentheses. The MySQL time-zone change also alters what `NOW()`, `DATE()` or `HOUR()` in the user's query return, not only how time stamps are shown.
- **Counters rewound at the source.** A table that is emptied and refilled with ids from 1 brings no new rows and no error until the old last value is passed. A line in the README next to "Start over" would help.
