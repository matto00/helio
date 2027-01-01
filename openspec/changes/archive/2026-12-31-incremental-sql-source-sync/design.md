## Context

Checked on `3cc174b49`. The store of HEL-606/609 (`webhook_payloads`, `source_row_state`, `DataSourceRowAppendOps`, `StoredRowsCap` 10,000 rows / 16 MiB / 128 MiB
heap) holds nothing specific to webhooks in its append. A SQL read is at most 1,000 rows by default (`rowCap` 1 to 25,000), under one 30 s deadline, pooled for
PostgreSQL only. `SqlRowReader` turns DECIMAL into `Double` and time stamps into text, so a cursor value has to be read typed, beside the row. SQL sources have no feature flag.

**Neighbours, checked.** HEL-2338: the guard judges an `INTO` after `AS` more strictly; D5 runs the guard on the original and on the wrapped text, so both inherit it.
HEL-2328: NaN and infinity read as empty in rows; as a cursor value they are refused (D4). HEL-2258/2276 (V178, V179, changed-rows-only write): they write `node_snapshots`, the
saved rows of Outputs; this change writes `webhook_payloads` and `source_row_state`; no table, lock or function is shared. HEL-2330 (PR #1645, not merged): D9.

## Goals / Non-Goals

**Goals:** the ticket's criteria under the owner's decisions in `ticket.md`. **Non-Goals:** see the proposal.

## Decisions

**D1. Config.** `SqlSourceConfig` gets `syncMode` (`incremental` is stored, `replace` is stored and answered as absent, as for webhooks) and `cursorColumn`. `incremental` needs a
`cursorColumn` and `replace` must not have one, else `400`. Absent keys read as `replace`, so every stored source is unchanged.

**D2. The sync belongs to a real run, not to the engine.** `PipelineRunExecutor.runAdmitted` calls `SqlSyncService.sync` for every incremental SQL source an ENABLED part of the pipeline
reads (roots; join, union and lookup sources; each once, one after the other, waiting for memory only within the run's own claim budget) before `backend.execute`, inside the run's own failure handling, and only when `!isDry`. The other caller is
`refresh`. The engine only reads the store (`preRead`) and gets no way to write. So a step preview, dry run, sample, Output backfill, schema detection, connection test or source
preview cannot add rows or move the cursor. A source that has never synced (or was cleared) is read by those from the database as today, saving nothing. A sync is saved on its own: if a later step of the run
fails, the rows stay. Billed kinds are not touched.

**D3. One sync.**
1. Unlocked, as the source's owner: config, cursor, `sync_version`.
2. One connection (pooled as today), one read-only transaction, one 30 s deadline over all statements:
   a. `SELECT * FROM (<query>) helio_rows WHERE 1 = 0`: the columns and types. The cursor column is missing, or any two columns have one name: refused. Its type is not allowed, or differs from the stored type: refused.
   b. `SELECT 1 FROM (<query>) helio_rows WHERE <c> IS NULL LIMIT 1`: a row: refused.
   c. without a stored last value (never synced, cleared, or nothing found so far) `SELECT * ... ORDER BY <c> DESC LIMIT n+2`, turned round in memory: a first sync; otherwise `SELECT * ... WHERE <c> >= ? ORDER BY <c> ASC LIMIT n+2`.
   A null cursor value in c (it arrived after b) is the same refusal as b.
3. Without a lock, still under the read's rows claim: rows to compact JSON, columns, nested paths (none), price, in payloads of at most 2 MiB of text and 32 MiB of price (or one row). The claim is held until the write
   ends. A value that cannot be stored (U+0000, unpaired surrogate) is refused. A sync counts everything it keeps (each row, its cursor value, the texts written from it, and what the write holds) before it keeps it; a sync too large for that stops with the message about the row cap and changes nothing.
4. One transaction as the source's owner with `lockSource`: if the source is gone, not incremental any more, its query or cursor column differs from step 1, or `sync_version` moved, nothing is
   written. Otherwise D6, then cursor, counters and `sync_version + 1`.

After a lost race the sync starts again from step 1, once. After a second loss it uses the store: the sync that won the second time read its cursor after the first winner's commit, so after this
one began, and its rows are at least as fresh. If the store has been cleared by then (`last_synced_at` empty), or the query, column or mode changed or the source is gone, on either try, it is a refusal ("changed while it was being read"), so a run never goes on with an emptied store.
A first sync that finds an empty table saves `last_synced_at` and no last value: the source reads as empty, and the next sync is a first sync again. A later sync that reads no row at all keeps its last value. Every write is one transaction, so a failed, timed-out or killed sync leaves nothing.

**D4. How much, and which columns.** `n = min(rowCap or 1,000, 10,000)`. How large those rows may be together is limited by the SQL read's budget, so wide or long rows can need a lower row cap. First sync: the newest `n` rows (owner decision 2); `older_rows_unread` is set when there were more. Later syncs go up in cursor order; with more
than `n` rows left, the last value read becomes the cursor although its rows may be incomplete: the next sync reads that value again from its start. `more_rows_waiting` says whether a read going UP returned more rows than it kept, and
every sync writes it, also one that stores nothing; a first sync writes false, because the rows it leaves are older ones that no sync reads. When the first `n+1` rows have one value, no later sync could pass it: refused, nothing moves. When the first `n` rows share one value and row `n+1` holds a newer one, row `n+1` is kept too: every row of the shared value has then been read and the
cursor moves. Without this a sync would stop there for good (a row cap of 1 would at the second row). The statement asks for `n+2` rows so that the flag is right in this case too. The extra row gets a payload of its own, so the store's row limit stays exact.
Allowed: integers and decimals (one class, "number", compared as `BigDecimal`), date, time stamp, time stamp with zone. Bound by the column's own type, so that an index on it is used: `Long` for an integer column when the value fits it, else `BigDecimal`, `LocalDate`, `LocalDateTime`,
`OffsetDateTime`; stored as canonical text with the class; microseconds kept. Refused: text, uuid, float, boolean, time, year, JSON, binary and anything else, and the values `NaN` and `infinity`, as is a number with more than 131,072 digits before the point or 16,383 after it (judged from its text length, precision and scale, before any digit is written out). The row reader likewise checks a number from a database for size before it is converted.
MySQL `TIMESTAMP`: the session's time zone is set to UTC for the sync, because in the repeated hour of a clock change a local value stands for two moments and rows would be skipped. The rows then show UTC, and `NOW()` or `HOUR()` in the query follow UTC too.

**D5. Wrapping** (`SqlCursorQuery`, pure). From the guard's token stream: the statement starts with `SELECT`, `WITH` or `(`; its parentheses balance and never close more than they opened; no `LIMIT`,
`FETCH` or (PostgreSQL) `OFFSET` at the top level, outer parentheses around the whole statement ignored. Otherwise refused when saving. The one trailing `;` is cut, and the query stands on lines of its own,
so a trailing comment cannot swallow the `)`. The column is quoted in the dialect's way, its quote character doubled. The guard and `SqlDriverSendCheck` run on the original AND on every
wrapped text, in the session's real mode. Two columns of one name are refused on both dialects: MySQL refuses them in any subquery (error 1060, raised by the statement of step 2a itself and mapped there), and PostgreSQL would keep one of them unseen. An `ORDER BY` inside is allowed and has no effect. The two texts can only be tricked by the source's owner, against a database they hold the password of, inside the
server's read-only transaction; the check protects against a query that silently returns the wrong rows.

**D6. The rows at the last value V** (owner decision 1). The rows at V are always the newest live rows of the store, because every sync adds in cursor order and the cap drops the oldest. So
their number (`cursor_rows`, at most the live rows) finds them. The rows read at V are the leading ones, compared as typed values (time stamps with zone as instants).
- Rows were read at V: the stored rows at V are taken out and all rows read are added.
- None was read at V (all deleted at the source, for example a purge): the stored ones stay, newer rows are added. Owner decision, 2026-12-31: "Keep the stored rows".
- The rows read are exactly those at V and unchanged (`cursor_digest`: hash over the sorted row hashes): no payload is written, only `last_synced_at` and `more_rows_waiting`.
This is the default key of the ticket: the cursor column, for the group of rows with one value and not for a single row, because a key per row would drop rows that share a time stamp.
Written through HEL-609's own path: `appendRows` gets rows to take out as a `RowKeyDecision.Decision` whose `incoming` is every row. Its order (merge columns, insert, take out, trim)
keeps the source's column types when the whole store is replaced. Later payloads of one sync are plain appends. `run_armed = true`: a pulled row arms no auto-run.

**D7. V180**, additive, constant defaults, no data DML, no new table (RLS, grants and deletion of `source_row_state` hold):
`cursor_class text`, `cursor_value text`, `cursor_rows int NOT NULL DEFAULT 0`, `cursor_digest bytea`, `sync_version bigint NOT NULL DEFAULT 0`, `last_synced_at timestamptz`,
`more_rows_waiting boolean NOT NULL DEFAULT false`, `older_rows_unread boolean NOT NULL DEFAULT false`. "Has synced" means `last_synced_at` is set. The number is checked against `origin/main` before the merge.

**D8. Changing settings.** A PATCH gets a top-level `clearStoredRows` (default false), only for SQL sources. In one transaction under `lockSource`, which compares the config the edit was decided on (not the newest payload: a sync in between is no reason to start again) and counts the rows itself:

| Change | Rows and cursor |
| --- | --- |
| query | kept, or cleared with `clearStoredRows: true`. The new query must have the cursor column with the same type class, or the rows must be cleared. |
| cursor column, or back to `replace` | must be cleared: `409` with the number of rows without `clearStoredRows: true`, when any are stored |
| to `incremental`; TLS setting; row cap | nothing is stored yet; kept |

Clearing deletes the payloads and EMPTIES the state row (counters, shape, last value, `last_synced_at`), keeping it and raising `sync_version`: a number never comes back, so a sync that read before the clearing is never written, not even after another first
sync. An absent state row counts as version 0 and only exists before the first write. A switch to `incremental` clears too, whatever an older backend left behind. "Start over" is `DELETE /api/sources/:id/stored-rows`, owner only, the same clearing without a change.
`update` (the whole-config write) never changes `syncMode`, `cursorColumn` or, on an incremental source, the query: those go through the transaction above, so an edit that read the source earlier cannot undo a switch. A query edit that meets another mode or column than it read answers `409`, never a silent loss.
**TLS and access tokens** (`sql-connection-tls`): this transaction applies the same check as `update` on the locked row, by one shared function, with the same `403` and `409`. A token's patch that weakens the mode against the source as read is refused BEFORE the check below
connects, so nothing contacts the database. The check connects with the merged config, which for a token is then never weaker than the mode read a moment before; if the stored mode is strengthened in between, the write answers `409`.
Create, and an edit of the query, the column or the mode, of an incremental source run step 2a and 2b against the database; other edits do not. `clearStoredRows: true` without one of these three changes is `400` ("Start over" is the way for that). The refusals named there answer `400`. Every other failure, an error in the query or a database that does not answer, is saved with `fetchError`, as today.
The columns after a create or a query edit come from today's 100-row sample. For an incremental source they are saved under `lockSource`, only if query and mode are still those read: merged into the list (`ColumnMerge`, with the names the sample saw only as null, so an empty sample column cannot turn a number column into text; the merged list of such names is saved to the state row in the same transaction, so a new column that is still empty takes the type of its first value) when rows are stored, as the list otherwise. So kept rows keep
their columns, a new column shows at once, and nothing a sync merged is lost.
`GET /api/sources/:id/sync-state`, owner only: mode, column, stored rows, dropped rows and when, last value, last sync, more waiting, older unread.

**D9. HEL-2330.** Its `ColumnSettings` treats every key it does not list as shaping the columns, so `syncMode` and `cursorColumn` count without an entry: a late column read of the old mode is refused. An incremental source's refresh
does not use `upsertInferredSchema` at all; the sync writes the merged columns in its own transaction. Shared files: `SourceConfigEditService`, `SourceRefreshPreviewOps`, `DataSourceWriteOps`, the API contract skill. Our edits there
are single calls into new files. With HEL-2331 only the API contract skill is shared.

**D10. What a run says.** `olderRowsDropped` works as for webhooks. `moreRowsWaiting` is new beside it on `SourceReadStats`, `TruncatedRead`, the stored record and the wire, marks the run partial and has its own sentence, without a number (`rowsRead` counts all stored rows). When rows were dropped and more are waiting, both sentences appear.
A sync's refusal fails the run with the source's name and the text (`SourceReadLimitException`, the type whose text a run shows); a busy rows pool or a lost connection fails as such a read does today.

**D11. Load.** A sync is up to three statements on the user's database; the first is answered without rows, the others use an index on the column when there is one. With nothing new, Helio writes one small row. At 5 s (HEL-2258), 12 times a minute: a
run also reads ALL stored rows (each root or step that names the source by its own statement, as for webhooks), so past 1,000 stored rows its rule sets the schedule to 1 minute, as for any source. Overlapping syncs of several pipelines meet at the row lock, held for the write only.
A sync with news rewrites the payloads that hold rows at V: the newest one, 2 MiB at most, or as many as one value fills. Measured in task 5.3.

**D12. Texts** are in `texts.md`, approved by the owner on 2026-12-31. The form and page use the webhook source's parts: choice toggle, `Select`, `ConfirmInline`, the "Stored rows" group.

## Risks / Trade-offs

- [A row committed late with an older value is never read] → said beside the setting; no cursor can solve it.
- [A changed row with an `updated_at` cursor is added again] → said beside the setting; HEL-2327, before the same release.
- [One of several rows at V deleted at the source disappears here] → owner decision 1.
- [Wrapping hides a wrong result, for instance `LIMIT` in a CTE] → it is the user's own statement; documented.
- [A MySQL time stamp shows in UTC here and in the server's zone in `replace` mode] → documented in the connectors README and beside the setting on MySQL.
- [During a roll-out an older backend reads an incremental source live, and a settings edit on it drops the two keys] → the source is then in `replace` mode with rows left behind; a switch to `incremental` clears them (D8).
- [A table emptied and refilled with numbers from 1 brings nothing until the old last value is passed] → README, beside "Start over".

## Migration Plan

V180 only, tested on the real chain as a non-superuser under FORCE RLS. Rollback: drop the columns; sources read their whole query again.

## Planner Notes

Self-approved: two routes, sync before the walk, one retry, the page flags. Proof on a real MySQL or MariaDB server: constraint C1.
