## ADDED Requirements

### Requirement: A clamped page size on page one is detected without false positives

During a paged fetch (a pipeline run, dry runs included; pipeline preview, backfill and source-sample loads share
the loop and send the probe too, but record nothing), when a `page`-style source with `pageSize` set or an `offset`-style source
receives a non-empty page one with fewer rows than `pageSize` (respectively `limit`), the row cap is not exceeded and
`maxRequests` is at least 2, the fetch SHALL issue exactly one probe request for the rows after page one: for `page`,
the page parameter set to `startPage + 1` with the same page-size parameter; for `offset`, the offset parameter set to
the number of rows page one returned with the same limit. The probe passes the same egress guard, origin check and
credential handling as every page.

- If the probe returns rows that are not identical to page one's rows, the fetch SHALL record a `page_size_clamped`
  early stop naming the requested size and the size the server returned.
- If the probe returns zero rows, or rows identical to page one's (the server ignores the paging parameter), no early
  stop is recorded.
- In every case the fetch SHALL return page one's rows only; probe rows are never returned.
- The probe is advisory: a probe that fails (any non-2xx, transport, parse or guard failure, or the time budget
  passing during it) SHALL NOT fail the fetch and SHALL NOT record an early stop; the fetch returns page one as today.
  Such a read is inconclusive: it neither sets nor clears the source's warning.
- A short, non-empty page one whose probe is not issued (`maxRequests` is 1, or no time budget is left) is also
  inconclusive. Every other page-one ending is conclusive: an empty page one, a full page one followed by later pages,
  or a probe answer (clean or clamped).
- The probe is not a page: it is never counted in `pagesFetched` and never returns rows, but it does count as a request
  toward `maxRequests` and runs inside the same total time budget.
- The probe is not issued once the time budget has passed. If the budget passes while the probe is outstanding, the
  fetch SHALL complete at the deadline with page one's rows and no early stop.
- A short page after one or more full pages SHALL end paging as today, with no probe and no early stop.

#### Scenario: Server clamps the page size
- **WHEN** a `page`-style source with `pageSize: 4` reads a server that returns at most 2 rows per page over 6 rows
- **THEN** exactly two requests are made (page 1, probe page 2), the run gets page one's 2 rows, and a
  `page_size_clamped` early stop with requested size 4 and returned size 2 is recorded

#### Scenario: Data genuinely fits on one page
- **WHEN** a `page`-style source with `pageSize: 4` (and separately an `offset` source with `limit: 4`) reads a server
  holding 2 rows in total
- **THEN** the probe returns zero rows and no early stop is recorded

#### Scenario: Legitimately short final page
- **WHEN** a `page`-style source with `pageSize: 2` reads 2 full pages and a third page of 1 row
- **THEN** paging ends after page 3 with no probe and no early stop

#### Scenario: Probe failure keeps today's result
- **WHEN** page one is short and the probe request returns `404`
- **THEN** the fetch succeeds with page one's rows, no early stop is recorded, and an existing source warning is kept

#### Scenario: Probe skipped at maxRequests 1 keeps the warning
- **WHEN** a source with a warning and `maxRequests: 1` is read by a run whose page one is short and non-empty
- **THEN** no probe is sent and the warning is still present

#### Scenario: Probe that never answers
- **WHEN** page one is short and the probe request never completes
- **THEN** at the time budget the fetch succeeds with page one's rows, no early stop and no error

### Requirement: A missing next-page path on page one is detected when the response signals more pages

For a `next_url` or `cursor` source, when the configured path (`nextUrlPath`, respectively `cursorPath`) is absent from
page one's body (the key or a parent along the path does not exist; a present `null` or empty string is a legitimate
end) and the same response signals more pages, the fetch SHALL record a `next_path_missing` early stop naming the
path and SHALL return page one's rows. A response signals more pages when it carries a `Link` header with
`rel="next"`; otherwise, considering its top-level object and any `links`, `meta` or `pagination` object inside it,
when none of them holds `has_more` or `hasMore` equal to `false` and at least one holds `has_more` or `hasMore` equal
to `true`, or any of `next`, `next_url`, `nextUrl`, `next_page`, `nextPage`, `cursor`, `next_cursor`, `nextCursor`
with a value that is not `null`, `false` or an empty string. A path whose value is a present `null` or empty string, or that runs through a `null` object, is a legitimate end
and never an early stop. A path absent on a page after
the first SHALL end paging as today with no early stop.

#### Scenario: Misconfigured cursor path with a more-pages signal
- **WHEN** a `cursor`-style source with `cursorPath: "meta.next"` reads a page one whose body is
  `{"data": [...], "meta": {"next_cursor": "abc"}}`
- **THEN** one request is made and a `next_path_missing` early stop naming `meta.next` is recorded

#### Scenario: Single-page API that omits the key
- **WHEN** a `next_url`-style source reads a page one with no `nextUrlPath` key and no more-pages signal
- **THEN** no early stop is recorded

#### Scenario: Explicit no-more signal vetoes a present cursor
- **WHEN** a `cursor`-style source with a misconfigured `cursorPath` reads a page one whose body is
  `{"data": [...], "has_more": false, "cursor": "abc"}`
- **THEN** no early stop is recorded

#### Scenario: Present null is a legitimate end
- **WHEN** page one carries the configured path with value `null` and `has_more: true`
- **THEN** no early stop is recorded

### Requirement: An early stop is reported on the run record

A run's persisted truncation record (`truncation` in run history) SHALL carry `pagingStops`, an array with one entry
per source that stopped early in that run (deduplicated by source; the lowest-position root's source first, then the
rest by data source name), empty when none stopped early. It is written with the early stops by the runs that persist
truncation reads (succeeded and dry run); a blocked or failed run's record carries `pagingStops: []` as it carries
`reads: []`. A record written before this change has no `pagingStops` (not recorded), never `[]`. Only the facts are
persisted; `message` is composed when the record is read, so a wording change reaches every stored entry. The live
run result response is unchanged. An entry holds `dataSourceName`, `reason` (`page_size_clamped` or `next_path_missing`),
`rowsRead`, `message`, and for `page_size_clamped` `requestedPageSize` and `returnedPageSize`, for `next_path_missing`
`path` (the source id is persisted for deduplication but not returned). An early stop SHALL NOT add a `reads` entry
and SHALL NOT change `truncated` or `notice`. A malformed `pagingStops` value degrades only `pagingStops` to not
recorded, never the rest of the record. The message SHALL be, for a clamp,
`Paging stopped after page 1: the server returned <returned> rows when <requested> were requested, but more rows
exist. The server likely limits page size to <returned>; set pageSize (or limit) to <returned> or lower.` and, for a
missing path, `Paging stopped after page 1: <path> was not found in the response, but the response indicates more
pages. Check the next-page path.`

#### Scenario: Clamped source in run history
- **WHEN** a run reads a clamped source as its primary or as a join/union/lookup secondary
- **THEN** the run's `truncation.pagingStops` in run history has one entry for that source with the clamp message

### Requirement: An early stop is a warning on the source's status

A REST source SHALL carry a persisted `pagingWarning` (`reason`, `message`, `observedAt`) that its read response
includes only when set. Every pipeline run (dry runs included; previews, backfill and source samples excluded) that
completes a read of the REST source SHALL set it when that read stopped early and clear it when that read did not
stop early (a read with no `pagination` never stops early; an inconclusive probe neither sets nor clears), whether the
run later succeeds, is blocked or fails. The stored warning holds facts only; its `message` is composed on read. A read that fails leaves it unchanged. Each read's observation
time is the instant its fetch completed, and it is stored on clean reads as well as early stops; an observation SHALL
NOT overwrite a stored observation that is newer, whether it would set or clear the warning. Writing it SHALL NOT
change the source's `updatedAt` and SHALL never fail or delay the run's own outcome.

#### Scenario: Warning set then cleared
- **WHEN** a run reads a clamped source, then the source's server stops clamping and another run reads it
- **THEN** after the first run the source list shows the source's `pagingWarning`, and after the second it is absent

#### Scenario: Removing pagination clears the warning
- **WHEN** a source has a warning, its `pagination` is removed, and a run reads it
- **THEN** its `pagingWarning` is absent

#### Scenario: A missing next path is reported in both places
- **WHEN** a run reads a `cursor`-style source whose `cursorPath` is misconfigured and whose page one signals more
  pages
- **THEN** run history carries a `next_path_missing` entry naming the path, and the source carries a `pagingWarning`
  with reason `next_path_missing`

#### Scenario: A stale early stop cannot resurrect a cleared warning
- **WHEN** a clean read observed at time T2 has cleared the warning, and an early stop observed at T1 < T2 is written
  afterwards
- **THEN** the source's `pagingWarning` stays absent
