## Context

Checked on `92dcc42bf`. `webhook_payloads` (V170) holds one row per delivery (`seq`, `row_count`, `byte_count`, `rows` text). Replace deletes
all and inserts one. `readWebhookRows` already returns several deliveries in order. Every limit of a run is proved for ONE delivery (HEL-604
D12); with several, the totals are unproved. `flattenedRows` classifies map paths (`JsonFlattener.detectMapPaths`) over everything it reads.
The flag `webhookSource` is off for every tier.

## Goals / Non-Goals

**Goals:** accumulation that can always be read back; a stated, visible cap; a store the SQL and REST tickets use unchanged.
**Non-Goals:** see proposal. `SyncMarker` is not used here: a push source resumes from nothing.

## Decisions

**D1. The mode is config.** `WebhookSourceConfig.syncMode`; `incremental` is stored, `replace` is stored and answered as absent (the `refreshMode`
precedent). Any other value is `400`. The mode that counts is the one stored under `lockSource` (D3), so a switch and a delivery serialize on the source row.
`DataSourceRepository.update` stops writing `config` for this kind, so a rename that read the row earlier cannot put the old mode back.

**D2. V172**, additive, no data DML:

```sql
ALTER TABLE webhook_payloads ADD COLUMN skipped_rows int NOT NULL DEFAULT 0, ADD COLUMN heap_bytes bigint;
CREATE TABLE source_row_state (data_source_id text PRIMARY KEY REFERENCES data_sources ON DELETE CASCADE,
  shape jsonb NOT NULL, dropped_rows bigint NOT NULL DEFAULT 0, last_dropped_at timestamptz);
```

`skipped_rows`: leading rows of that delivery already dropped. `heap_bytes`: the claim a read of it takes (D5). `shape`: `{structPaths, mapPaths, untyped}` (D4).
RLS ENABLE and FORCE with the owner policy and `helio_privileged` grants, as V170. Pulled rows can use the same tables: a sync is one batch with
`run_armed = true`. A watermark is not here; the SQL ticket adds its own.

`replace` mode keeps no state: its delivery writes exactly what it writes today and deletes the state row. A state row therefore exists whenever the mode is
`incremental`, and after a switch back until the next delivery.

**D3. The append.** Inference needs the stored shape, and the parsed rows are gone before the write (HEL-604 keeps one tree at a time). So:
1. Before parsing, read `(mode, shape paths)` without a lock.
2. Under the delivery's parse reservation, as today: parse, check, infer columns with that shape, print, drop the tree, parse back. What is left is the text, the column
   list with its untyped names, any new paths, and `heap_bytes`.
3. One owner-context transaction: `lockSource`; token check and `last_used_at`; re-read `(mode, shape paths)`. If they differ from step 1, roll back and repeat from step 1:
   the body bytes are still held, so the redo runs under the SAME reservation and claims nothing new. After three tries, `503` with `Retry-After`. Otherwise merge the column lists (D4), or
   refuse; insert `seq = max + 1`; trim (D5); write columns, `shape`, dropped counts, `updated_at`.

Shape paths change only when a nested path is seen for the first time, so a redo is rare. Under the lock and its connection run only the merge of two lists of at most 1,000 columns,
one insert and the trim; no parse. The append measurement reports the lock time.

Two deliveries serialize on the source row, so both land. The reader is ONE statement (payloads, with `shape` and `dropped_rows` on the first row only), so under MVCC a run
sees the state before or after a trim. Deleting the source takes the same row lock and cascades; a delivery that waited finds no row and writes nothing.
An empty delivery in `incremental` mode answers `200`, stamps the token, stores no payload and arms no run (empty payloads would pile up uncapped).
Arming marks the payload and every earlier one of its source, and the scheduler's re-arm takes only the newest unarmed payload of a source: one source can now have hundreds.

**D4. Columns.** A run must flatten to exactly the columns the source advertises, without re-reading the store at every delivery (30 a minute, up to 16 MiB).
Classifying maps over all stored rows, as today, would let one more event turn `data.x` into `data` under a running pipeline. So a nested path is classified ONCE, by the
delivery in which it is first an object: by `JsonFlattener`'s rule over that delivery's rows (one row alone is always separate columns). It is then recorded as a struct or
a map path and never changes. Paths under a map path are not recorded. Every reader flattens ALL stored rows with these paths, and classifies for itself only when there is no state row.

It follows that a stored row never changes shape: every object path in it was recorded no later than its own delivery. So its width, its columns and its `heap_bytes`, all checked
at ingest with that shape, stay true, and a column that pipelines use is never blanked by a later delivery. The cost: objects keyed by ids, first seen in a single event, stay separate
columns and reach the 1,000-column limit; the refusal says to send such data as rows, one per key, or to use a row path below it.

The merged column list only grows. Absent on one side is nullable; equal types stay; otherwise `SchemaInferenceEngine.join` (integer with float gives float, timestamp with
string gives string); any other pair becomes string. `shape.untyped` names columns seen only as null: the first real value sets their type, as within one batch. With no stored
payload there is nothing to merge with, and the delivery's list and paths replace the old ones.

Same table as HEL-583's union, one difference: HEL-583 REFUSES a type clash, this widens to string. A refused file can be fixed and read again; a refused
delivery is gone, because senders stop retrying. One odd value must not make the source reject every later event.

Refused with `422`, nothing stored: a merged list over 1,000 columns, over 640,000 name characters (`SchemaReadLimits`' ordinary size; otherwise 1,000
deliveries could each add a 1 MB name), or with more than 8 names sharing a hash code; recorded paths over 10,000 or over 640,000 characters (an object with no value in it makes a path but
no column).

The per-batch limit on repeated name characters is NOT applied to the total at read: `heap_bytes` already prices it.

**D5. The cap** is one value, `StoredRowsCap(maxRows, maxBytes, maxHeapBytes)`, injected so specs and the measurement can lower or raise it. Proposed: 10,000
rows, 16 MiB of `byte_count`, 128 MiB of `heap_bytes`. After the insert, walking back from the newest delivery: the newest always stays whole; an older one
stays while bytes and heap still fit; the one that crosses the row cap keeps its newest rows by raising `skipped_rows`; everything older is deleted. So the row
count is exact and no text is rewritten. `dropped_rows` grows by exactly the rows that went, and `last_dropped_at` is stamped.

`heap_bytes` is what `EnginePreReadOps.preReadClaim` computes today for one text, plus 2 bytes per repeated nested-name character past the free 64
(`JsonFlattener`'s own count, bounded per delivery but not over many). Both callers use one function. A read claims the stored sum.
Why three limits: rows are what a user understands; bytes bound the database; heap bounds dense payloads (2 MiB of one-digit numbers claims about 255 MiB alone).

**D6. No accepted sequence is one that can never run** (HEL-604 D12, for totals):

| Limit | Total at the cap |
| --- | --- |
| Rows pool 352 MiB, 192 MB per read | 128 MiB, or one delivery alone as today |
| `MaxPostWalkCells` 3,900,000, `MaxLiveCells` 2,600,000 | a column value claims at least 352 B, so under 382,000 values and 10,000 rows of 6 cells, held twice: under 900,000 |
| `MaxNodeRows` 100,000 | 10,000 |
| Row width 2,000,000 | checked at ingest in the shape the row keeps (D4) |
| Columns, name characters, same hash | D4, on the merged list |
| Name repetition | in `heap_bytes` |
| `MaxAutoRunRows` 10,000 | equal to the cap, see D8 |

**D7. Rows stored in `replace` mode, or before V172, are priced by the switch.** Switching to `incremental` with no state row reads the one stored payload through the ordinary read claim and
computes its `heap_bytes`, its paths (its own classification, which is how it reads today) and its untyped names. Then one transaction, under `lockSource`, checks that it is still the stored
payload (else it starts again, at most three times, then `503`) and writes stats, state row and mode together. So `incremental` never holds an unpriced row. When its columns or paths are
already past D4's limits, the switch is refused with a `422` that says why and to create a new source: accepting it would refuse every later delivery. A payload with null `heap_bytes` in
`incremental` mode (an old instance wrote it during a deploy) counts as `byte_count * 128`, above the densest body's claim.

**D8. Auto-runs.** `PipelineCostEstimator` denies above 10,000 rows, judged by the last run's output, else by the stored rows. At a 25,000-row cap a pipeline that
passes rows through would stop updating by itself at its first run past 10,000 rows, and a manual run would not bring it back. At 10,000 that cannot happen from one
source, which is why 10,000 is proposed. A spec asserts `maxRows <= MaxAutoRunRows`, so raising one alone fails. The pipeline page already explains a denial
(`rows-above-threshold`). `webhookRowCounts` subtracts `skipped_rows`. Several sources, joins and explodes can still pass the limit, as today.

**D9. What the app says.** `SourceReadStats`/`TruncatedRead` gain `olderRowsDropped: Option[Long]`. `truncated` stays false for such a read (it means the source holds more rows than were read, which the sample and the draft preview rely on); `SourceReadStats.partial` (truncated, or rows dropped) marks the run, so its results are marked partial as for any other.
Notice: `Source "x" keeps only its newest rows: this run read 10,000, and 1,234 older rows have been dropped.` plus the existing consequence sentence. The stored run
record round-trips the field, and a record without it reads as today. `rowCap` in that record is the stored-rows cap; the notice branch comes before the run-cap one. `GET .../ingest-token` gains `stored {rowCount, byteCount, droppedRows, lastDroppedAt?}`.
The count is since the last replace.

**D10. Preview** of an `incremental` source reads only the newest deliveries that hold 10 rows and shows those 10, in arrival order: a user who sends a test event
looks for it there. It goes through the same engine path with the stored `shape`. `replace` keeps the first 10. The sample service still reads the whole store.

**D11. Switching** goes through the existing config edit route, which accepts only `syncMode` for this kind, behind the flag like the other gated kinds; every other key
is refused as before. A name in the same request is written with it. The switch changes no rows (D7 prices them). To `incremental`: later deliveries add to what is there. To `replace`: the rows stay until the next delivery, which
removes them all. The page asks for confirmation when rows are stored and says this with the count.

**D12. Text.** Form: "Replace all rows" / "Add to the existing rows", "Keeps the newest rows, up to 10,000; fewer when the rows are large.", and "If a sender repeats a delivery, for example after a timeout, its rows are added twice."
The page shows mode, stored rows, dropped rows and when, and the same repeat note. "Each delivery replaces all of them" appears only in `replace` mode.

## Measurements (AC 8)

At 10,000 and 25,000 rows, for one-event and for full deliveries, with typical (10 fields, about 300 B), wide (200 fields) and widest rows, saying which limit binds first in each case (estimates: 200-field events sent one at a time stop near 900 rows, 10-field ones near 17,000): table size with TOAST after filling
and after 100 further trims; append and lock time, WAL; peak live heap of a run and of a preview against the claim, counting the text read before the claim; run time; whether a pass-through pipeline still auto-runs.

## Risks / Trade-offs

- [A pipeline over several full sources can claim more than the 352 MiB pool and would then always answer "busy", as several large CSVs can today] → verify it, measure how many typical full sources fit, report it.
- [Up to 10,000 one-row payloads per source, trimmed at every delivery] → measured; the cumulative scan reads no TOASTed text.
- [A 10,000-row delivery displaces everything] → equal to today's replace; the page shows the dropped count.
- [Stale columns after rows are dropped] → they read as empty; switching to replace resets the list at the next delivery.
- [During a deploy an old instance would replace an incremental source's rows] → the flag is off; roll out before turning it on.

## Migration Plan

V172, tested on the real chain as a non-superuser under FORCE RLS. Re-check the number on `origin/main` before the merge. Rollback: drop the table and both columns; sources in
`incremental` mode then behave as `replace`.

## Planner Notes

Self-approved: mode switchable; widening instead of refusing; newest rows in the preview; the three limits. Owner decides: the cap's numbers. Driver ruled: the split (option A).
Unmerged neighbours: HEL-2257 adds a kind to the same enumerations (merge from main before the final gate); no overlap with HEL-595 or HEL-2274.
