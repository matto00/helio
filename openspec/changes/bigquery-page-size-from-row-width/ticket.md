# HEL-2218: BigQuery: a wide but ordinary read can be refused at the 8 MiB page limit

## Description

A BigQuery read is refused when one page of results is over 8 MiB. Helio asks BigQuery for large pages, so an ordinary wide table can trip this. For example, 10,000 rows × 50 columns is about 10 MB per page. The user sees a read-limit error for a table that would fit well within the 192 MB total.

## Acceptance Criteria

* Helio asks BigQuery for pages small enough to stay under the page limit, for example by setting a page size from the column count, or using a byte-based size.
* A 50-column table of 25,000 rows reads in query and table mode.
* The 8 MiB page limit and the 192 MB total limit are unchanged.

+++ Agent notes

* Reported by [HEL-2211](https://linear.app/helioapp/issue/HEL-2211/a-bigquery-read-has-no-total-size-limit-across-its-pages)'s orchestrator; it was out of scope there.
* Code: `BigQueryReader` (`maxResults`) and `BigQueryConnectorDriver`.
* Not measured against real BigQuery yet; use the existing stub.

+++

origin_kind: followup
origin_ticket: [HEL-2211](https://linear.app/helioapp/issue/HEL-2211/a-bigquery-read-has-no-total-size-limit-across-its-pages)

## Owner ruling (escalation 1, design gate 1)

The design-gate skeptic found that the 50 x 25,000 criterion cannot hold with the 192 MB total unchanged, because the
row estimate prices each 50-column row at least 9,656 B. The owner chose `b-tighten-row-estimate`: in this ticket,
re-measure what a BigQuery row holds on the heap (HEL-2211's method), show red first that today's estimate over-prices
it at 50 columns, refit `BigQueryRowEstimate` with a margin of at least 1.10x over every measured shape, and keep both
limits. Added acceptance: a read really over 192 MB is still refused. If the margin-held refit still prices
50 x 25,000 over 192 MB, stop and report the numbers.

## Owner ruling 2 (escalation 2, after the heap measurement)

The owner chose `a-refit-with-margin-accept-boundary`: the page-size fix plus a refit that follows the measured heap at
a margin of 1.10x or more on every measured shape, checked in CI; the 192 MB and 8 MiB limits unchanged. Acceptance as
restated: 50 x 25,000 reads for strings of 8 characters or fewer and for nulls; longer strings stop at about 24,900 rows
and 50 numeric columns at about 23,600, with the total-size message. The PR states exactly where the boundary is, and
that the engine's MaxLiveCells and MaxPostWalkCells can still stop some pipeline shapes. Declined: a 1.05x margin, a
224 MB limit, and the page fix alone.

Priority: Medium. Labels: Bug, Follow-up. Project: Helio — Platform Readiness. Related: HEL-527, HEL-2211.
