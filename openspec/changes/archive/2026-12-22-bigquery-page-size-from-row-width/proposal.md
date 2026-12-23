## Why

A BigQuery read asks for pages of up to 10,000 rows (`maxResults`), whatever the row width. With a row cap above
about 8,000, a 50-column table of short values produces a page of about 10 MB, over the 8 MiB page limit, and the read
fails. Behind that, the total-size check prices every 50-column row at least 9,656 B, so even with small pages a
50 x 25,000 read is priced at 241 MB and refused at 192 MB, while HEL-2211's own measurement shows that estimate is
about 1.5x what such rows really hold.

## What Changes

- The reader sizes each page from the bytes rows take on the wire: after a reply, the next `maxResults` is the number
  of rows that fit half the page limit at the largest bytes per row of any reply so far, capped by the rows still
  wanted and by 10,000. The first page asks for at most 1,000 rows, fewer in table mode when the column count says so.
- A page still over the page limit is refused with the same message as today; it is not retried or split.
- The BigQuery row estimate is refitted to a fresh heap measurement (owner ruling), with at least a 1.10x margin over
  every measured shape, so a 50-column, 25,000-row read of strings up to 8 characters (or nulls) fits the unchanged
  192 MB total; longer strings and numeric columns stop earlier with the total-size message (owner ruling 2).
- The 8 MiB page limit, the 192 MB total limit and the shared-pool accounting are unchanged; every page is still
  counted against them, and a read really over 192 MB is still refused.

## Non-goals

- No change to any limit, the rows pool, the row cap ceiling (25,000) or the 30 s deadline.
- No retry of a refused page with a smaller size; no change to REST, SQL or Sheets estimates.
- No test against real BigQuery; the local stub is used.

## Capabilities

### New Capabilities

None.

### Modified Capabilities

- `bigquery-connector`: adds "Pages are sized to stay under the page limit" and "The row estimate is measured, with a
  margin" (existing requirements are unchanged).

## Impact

- `BigQueryReader.scala`, `BigQueryRowEstimate.scala`, a small page-size helper, `PageResponse` (a defaulted field) and
  `RestRequestIssuer` (sets it), `BigQueryConnectorDriver` (passes it through).
- Specs under `backend/src/test/scala/com/helio/domain/connectors/` (new and extended, including the heap measurement).
- `backend/src/main/scala/com/helio/domain/connectors/README.md`. No API, schema, migration or frontend change.
