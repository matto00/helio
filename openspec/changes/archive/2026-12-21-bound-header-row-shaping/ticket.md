# HEL-2203: Header-row shaping can exhaust the backend's memory: bound header numbers and the column × row count

## Description

HEL-504 added `rowShape: "header_row"`, which turns the first row of a response into column names. Two steps in it have no size limit, so a small response can make the backend run out of memory. Any signed-in user can set `rowShape` on a REST source that points at a server they control.

This is on main (5fc21aba1) and not in any release tag. Fix it before the next release.

The two problems:

1. A header number is written out in full. A header cell of `1E+1500000000` is a few bytes, but writing it as plain text needs about 1.5 billion characters.
2. Every row is padded to the header's width. A wide header followed by many empty rows (`[]`) builds columns × rows cells before any row limit applies.

Also in this ticket: reply bodies can reach the log. When a connector gets a 200 reply that isn't valid JSON, the backend logs the parser error, and that error quotes the reply. REST, Sheets and BigQuery reads share this line (`RestRequestIssuer.scala`, around line 169).

Also in this ticket: the Convert format step reads over-long CSV lines in full. `ConvertFormatStep.parseCsvRows` stores every field of an uneven row before refusing it.

## Acceptance criteria

1. A header number that is too long as plain text is refused with a clear error, before it is expanded. Normal numbers such as `2024` and `1E+3` still work.
2. Column count, header name length, and total cells (columns × rows) are bounded before rows are built, with a clear error.
3. Rows past the row limit are not built.
4. Each limit has a test that fails on today's code and does not itself exhaust memory.
5. Create, preview, refresh, test and pipeline run all give the normal fetch error, never a 500.
6. A reply that isn't valid JSON is logged without any of its body, proven by a test with a fake token.
7. The Convert format step still refuses uneven rows, but stops storing fields once a row is wider than its header.

## Agent notes

- `RestRowShape.scala`: `name` (line 59), `headerRow` (line 33). Callers go through `RestApiConnectorDriver.toRowsEither` and `SourceRefreshPreviewOps`.
- `SourceReadLimits.MaxJsonValues` (750,000) is a candidate cell budget.
- The duplicate-name message echoes the header name, which needs a length bound.
- Driver brief: prefer an existing limit; a normal wide or long Google Sheet must still load; look for the same pattern elsewhere in the connector and CSV code, fix it if it is the same small change, otherwise report it; check connector code for sibling log calls that pass a parser exception.
- Out of scope: Sheets UI (HEL-514), empty-cell and mixed-type semantics (HEL-518). No migrations.
