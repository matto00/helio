# rest-source-pagination Specification

## Purpose
Lets a REST source declare how its API pages, so the source can follow pages up to the row cap. Truncation, request-bound breaches and mid-pagination failures are each reported loudly, never as a silent first-page result.

## Requirements

### Requirement: A REST source may declare one paging idiom

A REST source config SHALL accept an optional `pagination` object whose `style` is one of `link`, `next_url`, `cursor`, `page` or `offset`, plus the parameters that style needs:

- `next_url` requires `nextUrlPath`, a dot path into the response body.
- `cursor` requires `cursorPath` (a body dot path) and `cursorParam` (the query parameter the cursor is sent back in).
- `page` takes optional `pageParam` (default `page`), `startPage` (default 1), `pageSizeParam` and `pageSize`.
- `offset` takes optional `offsetParam` (default `offset`), `limitParam` (default `limit`), and requires `limit`.

`maxRequests` is optional, an integer from 1 to 100, with a default of 20. A config with an unknown style, a missing required parameter, an out-of-range integer or an unknown key inside the `pagination` object SHALL be rejected (the rest of the REST config keeps its existing unknown-key tolerance) with `400` on REST source create, infer and test, and on an inline pipeline REST root. There is no REST config update route.

#### Scenario: Valid paging config is stored and echoed back
- **WHEN** a REST source is created with `pagination: {style: "cursor", cursorPath: "meta.next", cursorParam: "after"}`
- **THEN** the create succeeds and the source's config carries the same `pagination` object on read

#### Scenario: Invalid paging config is rejected
- **WHEN** a REST source is created with `pagination: {style: "offset"}` (no `limit`) or with `maxRequests: 0` or `101`
- **THEN** the request is rejected with `400` and a message naming the offending field

### Requirement: A source with no paging config is unchanged

A REST source without `pagination` SHALL issue exactly one request, identical to the request issued before this change. It SHALL produce identical rows and identical truncation fields. It SHALL never follow a `Link` header or a `next` field.

#### Scenario: No-config source against a paged server
- **WHEN** a source with no `pagination` is fetched from a server whose response carries `Link: <...>; rel="next"` and a body `next` field
- **THEN** exactly one request is made, and the rows are page one's rows with the same truncation fields as before this change

### Requirement: A configured source follows pages up to the effective row cap

During a pipeline run, a source with `pagination` SHALL keep requesting the next page, derived per its style, until one of the following:

- (a) the style signals the end:
  - `link`: no `rel="next"` link
  - `next_url`: the path is absent, null or empty
  - `cursor`: the path is absent, null or empty
  - `page` and `offset`: a page with zero rows, or fewer rows than the configured page size or limit
- (b) it holds more rows than the effective row cap.

Rows from every fetched page SHALL be concatenated in page order. The effective row cap is the source's `rowCap` when
set, else 1000.

#### Scenario: Multi-page fetch for each idiom
- **WHEN** a source of each style reads a local paged fixture of three pages of 2 rows each, under the cap
- **THEN** all 6 rows are returned in page order
- **AND** `link`, `next_url` and `cursor` make three requests, the last page signalling the end
- **AND** `page` and `offset` end only on a short or empty page, so when every page is full the fixture needs one further request that returns an empty page (here 6 rows at a page size or limit of 3 are two full pages plus an empty third, three requests; at a page size of 2 they would take four)

#### Scenario: Paging past 1000 rows under an override
- **WHEN** a paged source with `rowCap: 3000` reads a fixture of 2,500 rows across pages
- **THEN** all 2,500 rows are returned and no truncation is reported

### Requirement: Stopping at the cap is reported as paged truncation

When paging stops because more rows than the cap were collected, the fetch SHALL report `truncated = true` with `rowsRead` equal to the cap. It SHALL report the number of pages fetched as `pagesFetched`, carried on that source's `truncatedReads` entry in the run result and in persisted run history. `availableRowCount` SHALL be absent unless the true total is known. A single-request truncation SHALL carry no `pagesFetched`. Pagination SHALL never deliver more rows than the cap.

#### Scenario: Paged fixture larger than the cap
- **WHEN** a paged source's fixture holds more rows than the cap
- **THEN** the run's `truncatedReads` entry for that source has `rowsRead` equal to the cap and a `pagesFetched` value, and no further pages are requested after the cap is exceeded

#### Scenario: Single-request truncation is distinguishable
- **WHEN** a no-config source returns more rows than the cap in one response
- **THEN** its `truncatedReads` entry has no `pagesFetched`

### Requirement: The request bound is enforced loudly

If `maxRequests` responses have been fetched, the cap has not been exceeded, and the last response still signals a next page, the fetch SHALL fail with a curated error naming the `maxRequests` value. It SHALL NOT return the rows collected so far.

#### Scenario: Endless next links
- **WHEN** a `link`-style source with `maxRequests: 3` reads a server that always returns a next link and fewer rows than the cap
- **THEN** exactly 3 requests are made and the fetch fails with an error naming the bound of 3

### Requirement: Every followed URL passes the egress guard

Each page request, including URLs taken from a `Link` header or a body path, SHALL be checked by the same SSRF egress guard as the first request before any connection is opened. Each request SHALL be pinned to its own validated address. A followed URL on a different origin (scheme, host or port) from the first request SHALL be refused, so credentials are never sent to another host.

#### Scenario: Page 2 next points at a blocked host
- **WHEN** page 1 is served from an allowed host and its next link points at a blocked address
- **THEN** the fetch fails with the egress guard's refusal, and no request reaches the blocked address

#### Scenario: Next link to another origin
- **WHEN** a next link points at a different, allowed origin
- **THEN** the fetch fails with a curated cross-origin error and no request is sent to that origin

### Requirement: A failure partway through pagination fails the whole fetch

A non-2xx response, an unparseable body, an oversize body, a missing root selector, a transport failure or a repeated cursor/next URL on any page after the first SHALL fail the whole fetch. A `429` (and a `503` when `retryOn503` is set) SHALL first be retried as the `rest-source-rate-limit` capability specifies, and SHALL fail the whole fetch only once those retries are exhausted or refused. The curated error SHALL name the page number and follow the existing curated error conventions (no credentials). It SHALL surface as the source's `fetchError`, never as a partial result reported as success.

#### Scenario: 500 on page 2
- **WHEN** page 2 of a paged source returns `500`
- **THEN** the fetch fails with an error naming page 2 and the status, and no rows from page 1 are returned

#### Scenario: 429 on page 3
- **WHEN** page 3 returns `429` on every attempt
- **THEN** after the configured retries the fetch fails with an error naming page 3, and no rows are returned

### Requirement: Each page response keeps the existing per-response size limit

Each page's 2xx body SHALL be read under the source's effective per-response body limit, applied per page: the
source's `maxResponseBytes` when set, else the existing server limit (Pekko `max-to-strict-bytes`, 8 MiB by default).
Total ingestion is bounded by the source's effective row cap and `maxRequests`.

#### Scenario: Oversize second page
- **WHEN** page 2's body exceeds the source's effective per-response limit
- **THEN** the fetch fails with a curated error naming page 2

#### Scenario: A raised limit applies to every page
- **WHEN** a paged source with `maxResponseBytes` above 8 MiB receives a 9 MiB second page
- **THEN** the page is read and the fetch continues

### Requirement: Only pipeline runs page; create, infer, preview and test read one page

Schema inference on create, `POST /api/sources/infer`, source preview, connection test and the inline pipeline root-schema dry run (not a dry pipeline run, which pages like any run) SHALL each issue exactly one request, whether or not `pagination` is set. A `pagination` object on an infer or test request SHALL be validated (malformed gives `400`) but not followed. For a source with `pagination`, create SHALL NOT state a row count measured from that single page as the source's size, so no row-cap notice is derived from page one.

#### Scenario: Create a paged source
- **WHEN** a source with `pagination` is created against a three-page fixture
- **THEN** exactly one request is made, the schema is inferred from page one, and no row-cap notice is returned

#### Scenario: First page request shape for page and offset styles
- **WHEN** a pipeline run reads a `page`-style source with `pageSize: 2`, and separately an `offset`-style source with `limit: 2`
- **THEN** request one carries the page parameter set to `startPage` and the page-size parameter set to 2 (for offset: `offset=0` and `limit=2`), and each next request increments the page by one (for offset: increases the offset by `limit`)

### Requirement: Paging has a total time budget

A paged fetch SHALL fail with a curated error naming the budget, and return no rows, if all of its pages have not completed within 120 seconds of the first request. This includes the case where the deadline passes during the last page. No page request SHALL be started after the deadline.

#### Scenario: Slow pages exceed the budget
- **WHEN** pages arrive slowly enough that the total budget elapses before the last page
- **THEN** the fetch fails with an error naming the time budget, no rows are returned, and no further page is requested

#### Scenario: Deadline passes during the final page
- **WHEN** the last page completes after the deadline
- **THEN** the fetch fails with the time-budget error, not success

### Requirement: Create and infer warn when an unconfigured response looks paged

When a REST source with no `pagination` is created or inferred, and its single response carries a `Link` header with `rel="next"` or a top-level body field commonly used for paging, the inferred-schema object in the create response and the infer response SHALL carry a non-blocking `pagingNotice` string. Such fields are `next`, `next_url`, `nextUrl`, `next_page`, `nextPage`, `cursor`, `next_cursor`, `nextCursor`, `has_more`, `hasMore`, or a `links` object holding `next`. The notice says the source may be limited to its first page and that paging can be configured. This applies to both connector-based and bare-URL infer requests. Rows, schema, stored config and run results SHALL be unaffected, and no idiom SHALL be chosen automatically.

#### Scenario: Unconfigured source with a Link next header
- **WHEN** a REST source without `pagination` is created against a response carrying `Link: <...>; rel="next"`
- **THEN** the create response's `inferredSchema.pagingNotice` is present, and the stored config has no `pagination`

#### Scenario: Unconfigured infer with a next field
- **WHEN** `POST /api/sources/infer` reads a response whose top-level object has `has_more: true`
- **THEN** the response's `pagingNotice` is present

#### Scenario: Configured or unpaged source gets no notice
- **WHEN** a source is created with `pagination` set, or its response carries no paging signal
- **THEN** no `pagingNotice` is returned, and the response body is byte-identical to today's shape

### Requirement: The agent surface carries paging config and signals

The agent tool surface SHALL forward a REST source's `pagination` unchanged on source creation and on inline pipeline REST roots. It SHALL relay `pagingNotice` and `pagesFetched` to the agent. It SHALL also relay HEL-1901's early-stop signals: the run-pipeline tool's result SHALL carry `pagingStops` exactly as the persisted run record for that run's `runId` carries `truncation.pagingStops` (entries unchanged, `[]` when the record has none), and SHALL omit `pagingStops` when it is not known (the record has no `pagingStops` or no `truncation`, the run has no `runId`, the record is not found, or the record read fails, including against a backend that does not serve the single-record read); a failed record read SHALL NOT fail or alter the rest of the run result. The run-pipeline tool SHALL obtain that record with one bounded read of that run's record alone and SHALL NOT read the pipeline's full run history for this purpose. The source-list tool and the workspace context's data-source entries SHALL carry a REST source's `pagingWarning` unchanged when the source has one and omit it otherwise. The tool descriptions SHALL state what `pagingStops` and `pagingWarning` mean and that an absent `pagingStops` is not the same as `[]`.

#### Scenario: Agent creates a paged source
- **WHEN** the agent's create-REST-source tool is called with a `pagination` object
- **THEN** the backend create request carries the same `pagination` object

#### Scenario: A run whose source stopped early
- **WHEN** the agent runs a pipeline and the run's persisted record carries a `page_size_clamped` or
  `next_path_missing` entry in `truncation.pagingStops`
- **THEN** the run-pipeline tool's result carries that entry in `pagingStops`, `message` included, unchanged

#### Scenario: A clean run and an unknown run
- **WHEN** the run's record carries `pagingStops: []`
- **THEN** the result carries `pagingStops: []`
- **WHEN** the record has no `pagingStops`, or the record read fails
- **THEN** the result has no `pagingStops` key and every other field is as it would be without this relay

#### Scenario: The relay makes one bounded read
- **WHEN** the agent runs a pipeline and the result has a `runId`
- **THEN** the relay makes exactly one request, for that run's single record, and no request for the pipeline's run history

#### Scenario: A backend without the single-record read
- **WHEN** the single-record read answers `404` (an older backend)
- **THEN** the result has no `pagingStops` key, every other field is unchanged, and no full-history read is made as a fallback

#### Scenario: A source with a paging warning
- **WHEN** a REST source carries `pagingWarning`
- **THEN** the source-list tool's entry and the workspace context's data-source entry carry the same `pagingWarning`,
  and a source without one carries no `pagingWarning` key

### Requirement: Proposal- and assistant-authored REST roots keep their paging config

An inline `rest_api` root in a pipeline proposal (apply-proposal, the pipeline half of a combined proposal, and a proposal emitted by the workspace assistant's proposal tools) SHALL accept the same optional `pagination` object as REST source create. When the proposal is applied, the created source's stored config SHALL carry that `pagination` object unchanged, and a pipeline run over that source SHALL follow pages exactly as for a directly created source. A malformed `pagination` on such a root SHALL be rejected with `400` at proposal validate, analyze and apply, before anything is created; the message SHALL be the REST source create message for the same `pagination` (which names the offending field) prefixed with the root's address `roots[<i>].config: `. An inline REST root without `pagination` SHALL behave exactly as before this change. A proposal's root-schema dry run SHALL still issue exactly one request whether or not `pagination` is set.

#### Scenario: Proposal-authored paged source is stored with its paging config and pages on run
- **WHEN** a pipeline proposal (and, separately, a combined proposal) whose inline `rest_api` root carries `pagination: {style: "page", pageSize: 2}` is applied against a stub serving pages 1 and 2 of 2 rows each and an empty page 3
- **THEN** the created source's config carries the same `pagination` object on read, and a pipeline run over it makes exactly three requests (pages 1, 2, 3) and returns the 4 rows in page order

#### Scenario: Assistant-authored paged source keeps its paging config
- **WHEN** the assistant tests a `rest_api` config carrying `pagination` with `test_connection` and then proposes a pipeline whose inline root has that exact config
- **THEN** the proposal is accepted as verified, the emitted proposal carries the same `pagination` object, and applying that emitted proposal stores that object on the created source and a run over it pages exactly as in the proposal-authored scenario

#### Scenario: Assistant config tested without paging config is not verified for a paged proposal
- **WHEN** the assistant tests a `rest_api` config with no `pagination` and then proposes the same config with `pagination` added
- **THEN** the proposal is refused as unverified (test this exact config), while a `pagination: null` on either side is treated as absent

#### Scenario: Malformed paging config on a proposal root is rejected
- **WHEN** a proposal's inline `rest_api` root carries `pagination: {style: "offset"}` (no `limit`) or `maxRequests: 101`
- **THEN** proposal validate, analyze and apply each answer `400` with message `roots[0].config: pagination.limit is required` (respectively `roots[0].config: pagination.maxRequests must be an integer from 1 to 100`), and no source, connector or pipeline is created

#### Scenario: Proposal root without paging config is unchanged
- **WHEN** a proposal's inline `rest_api` root has no `pagination`
- **THEN** the created source's config has no `pagination` and a run against the same paged stub issues exactly one request, as before this change

#### Scenario: Proposal root-schema dry run stays single-request
- **WHEN** a proposal whose inline `rest_api` root carries `pagination` is analyzed or validated (root-schema dry run) against the paged stub
- **THEN** exactly one request reaches the stub

### Requirement: The web add-source form can configure paging

The web client's add-source REST form SHALL offer an optional pagination section. In it the user chooses no paging
or one of the styles `link`, `next_url`, `cursor`, `page` or `offset`, fills that style's parameters, and optionally
sets `maxRequests`. The form SHALL show only the chosen style's parameters. The user SHALL be able to change the
style and clear the section (back to no paging) at any point before the source is created. Editing an existing
source's paging is out of scope, because no REST config update route exists.

The config the form sends on infer, test and create SHALL carry `pagination` only when a style is chosen. It SHALL
hold `style`, that style's required parameters, and only the optional parameters (`maxRequests` included) the user
filled. String values are sent trimmed. With no style chosen, the config SHALL carry no `pagination` key at all. A
style-specific parameter the user filled for a previously chosen style SHALL never be sent under a different style.
`maxRequests` belongs to the whole section, not to a style: it survives a switch between two styles, and choosing
no paging clears it along with everything else.

#### Scenario: A configured style reaches the create request exactly
- **WHEN** the user chooses `cursor`, enters `meta.next` as the cursor path and `after` as the cursor parameter, leaves
  max requests empty and creates the source
- **THEN** the create request's config carries `pagination: {style: "cursor", cursorPath: "meta.next", cursorParam: "after"}`
  and nothing else under `pagination`, and the stored source config holds that same object

#### Scenario: No paging sends no pagination key
- **WHEN** the user never opens the pagination section, or chooses a style and then clears it, and creates the source
- **THEN** the create request's config has no `pagination` key, and the stored source config has none either

#### Scenario: Changing style drops the previous style's parameters
- **WHEN** the user chooses `offset` with limit `50`, then switches to `link` and creates the source
- **THEN** the request carries `pagination: {style: "link"}` with no `limit`

#### Scenario: Max requests survives a style switch and is cleared by no paging
- **WHEN** the user chooses `offset` with limit `50` and max requests `30`, then switches to `link`
- **THEN** the request carries `pagination: {style: "link", maxRequests: 30}`
- **WHEN** the user instead chooses no paging and then `link` again
- **THEN** the max requests field is empty and the request carries `pagination: {style: "link"}`

### Requirement: The add-source form validates paging as the server does

The form SHALL reject, before any request is sent, exactly the paging configs the server's paging parser rejects:
a missing required parameter (`nextUrlPath`; `cursorPath` and `cursorParam`; `limit`), a string parameter that is
empty after trimming, and an integer outside its bounds or not a whole number (`maxRequests` 1 to 100, `startPage`
0 to 1000000, `pageSize` 1 to 10000, `limit` 1 to 10000). Each error SHALL be shown on the offending field. Every
config the form accepts SHALL be one the server's parser accepts. The bounds SHALL come from one client source that
a test pins to the server's limits and the JSON schema. The form MAY also refuse integer text that is not plain
decimal (for example `1e2`, `2.0` or `0x10`) even though the server would accept the number it parses to.

#### Scenario: An out-of-range max requests is refused in the form
- **WHEN** the user enters `0` or `101` as max requests, or `2.5`, and tries to preview or create
- **THEN** no request is sent and the max requests field shows an error stating the 1 to 100 range

#### Scenario: A required parameter is enforced
- **WHEN** the user chooses `offset` and leaves limit empty, or chooses `next_url` and enters only spaces as the path
- **THEN** no request is sent and that field shows a required error

#### Scenario: Client and server agree on every fixture case
- **WHEN** each case of the shared paging fixture is run through the client's validator/composer and the server's parser
- **THEN** both accept or both reject it, and for an accepted case the server writes back exactly the object the
  client sent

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

### Requirement: The paging time budget ends the request in flight
When a paged fetch's total time budget passes while a page or the early-stop probe is being requested, the system SHALL
close that request's connection, whatever stage it is in, in addition to answering the caller as the total time budget
requirement says.

#### Scenario: A page never finishes
- **WHEN** a paged read's second page sends headers or body bytes without end
- **THEN** at the budget the read fails with the time-budget error and the server sees the connection close
