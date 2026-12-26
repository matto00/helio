# HEL-606: Incremental sync, part 1: webhook sources can add rows instead of replacing them

## Description

Split by driver ruling (option A, 2026-12-26). This change is part 1 of the original ticket: the `replace` / `incremental` setting,
appending webhook deliveries, the cap on stored rows, and saying so in the app. Pulling only new rows from SQL and from REST (cursor
column, watermark) are two tickets of their own, blocked by this one. The original text is in the driver's scratch folder and in Linear.

### Context

Every delivery to a webhook source replaces all its rows. For an event feed that loses history: the source only ever holds the last
delivery.

### Mapping of the original text onto today's code (main 92dcc42bf)

| Ticket says | Today |
| --- | --- |
| DataType, `upsertDataType`, its row store | Gone (HEL-904). A source has one stored column list, `data_sources.inferred_schema`. Only datasets (`dataset_rows`) and webhook sources (`webhook_payloads`, V170) keep rows. |
| "Refresh re-fetches everything and upserts" | Refresh re-reads a sample and rewrites the column list. SQL and REST rows are read again by every run and are not stored. |
| "Append must not corrupt the versioning model" | The stored column list must cover every column a run makes from the stored rows. |
| "main at V59" | Main is at V170; V171 is HEL-2257's; V172 is reserved here. |

### Owner decision (2026-12-25, relayed by the driver)

Each incremental source keeps its newest rows up to a cap, the oldest are dropped, and the app says when that happened. The cap is
proposed with measured database and memory cost, and the owner sees it before the merge.

## Acceptance criteria

1. A webhook source has a sync mode, `replace` or `incremental`. `replace` is the default and behaves exactly as today, for existing sources too.
2. In `incremental` mode a delivery adds its rows after the stored ones, durably. A failed or refused delivery changes nothing.
3. Stored rows are capped in rows and in bytes. The oldest go first, and the source page and a run that reads the source both say that older rows were dropped.
4. The mode can be switched on a source that has rows. The app says beforehand what happens to them, and nothing is dropped by the switch itself.
5. Two deliveries at the same moment both land. A run reading during a trim sees one whole state.
6. Deliveries with different columns merge into one column list that covers every stored row, and no accepted sequence of deliveries leaves a source that can never be read.
7. The form says that a delivery sent twice adds its rows twice (HEL-609 will remove repeats).
8. `measurements.md` compares caps of 10,000 and 25,000 rows: database size, memory in a run and in a preview, run time, and what happens to auto-runs, in words a user understands.
9. The SQL and REST tickets need no further migration of the row store, and this change adds nothing only they would use.

## Out of scope

SQL and REST incremental reads, watermarks, removing repeated rows (HEL-609), backfill and replay (HEL-610), object-storage sources
(HEL-587 keeps them full reload), CSV and dataset sources.
