# HEL-2211: A BigQuery read has no total size limit across its pages

## Description

BigQuery returns results in pages. Helio limits the size of each page, but it keeps every page in memory until the read
finishes and never checks the total. A table with very large cells could use up the backend's memory and affect every
user. The only stops today are the row limit and the 30-second read limit.

Found by reading the code; not measured. BigQuery support is not in a release yet. **Fix this before the first release
that includes it.**

## Acceptance Criteria

- A BigQuery read stops with a clear message once the data it is holding passes a total size limit, in both table and
  query mode.
- The memory being held counts against the shared limit on source reads while pages arrive, not only after the last one.
- A test with several pages, each within the page limit, fails on today's code.
- Ordinary reads that need several pages still work.

## Agent notes

- `BigQueryReader.results` and `tableRows` append each page to `held` with no byte count.
- In `BigQueryConnectorDriver.fetchInUnit`, `account.charge(RestRowEstimate.bytes(kept))` runs only after `read` returns.
- Check how the SQL and REST reads bound this, and reuse that.
- Driver brief: charge before the next page is requested, for fetch, preview and inference; release on success, error,
  deadline and cancellation; `isLimitError` recognises the message; settle empty-page loops, the schema reply and
  whether parsing one page is bounded. Out of scope: HEL-2203 (column/row shaping), HEL-2212 (plain REST colliding
  keys), HEL-2209 (editing BigQuery sources).
