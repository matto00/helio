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

Rows from every fetched page SHALL be concatenated in page order. The effective row cap is the cap the caller applies (today 1000).

#### Scenario: Multi-page fetch for each idiom
- **WHEN** a source of each style reads a local paged fixture of three pages of 2 rows each, under the cap
- **THEN** all 6 rows are returned in page order
- **AND** `link`, `next_url` and `cursor` make three requests, the last page signalling the end
- **AND** `page` and `offset` end only on a short or empty page, so when every page is full the fixture needs one further request that returns an empty page (here 6 rows at a page size or limit of 3 are two full pages plus an empty third, three requests; at a page size of 2 they would take four)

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

A non-2xx response (including `429`), an unparseable body, an oversize body, a missing root selector, a transport failure or a repeated cursor/next URL on any page after the first SHALL fail the whole fetch. The curated error SHALL name the page number and follow the existing curated error conventions (no credentials). It SHALL surface as the source's `fetchError`, never as a partial result reported as success. No backoff or retry is performed.

#### Scenario: 500 on page 2
- **WHEN** page 2 of a paged source returns `500`
- **THEN** the fetch fails with an error naming page 2 and the status, and no rows from page 1 are returned

#### Scenario: 429 on page 3
- **WHEN** page 3 returns `429`
- **THEN** the fetch fails with an error naming page 3, and no retry is made

### Requirement: Each page response keeps the existing per-response size limit

Each page's 2xx body SHALL be read under the existing per-response limit (Pekko `max-to-strict-bytes`, 8 MiB by default), applied per page. Total ingestion is bounded by the row cap and `maxRequests`.

#### Scenario: Oversize second page
- **WHEN** page 2's body exceeds the per-response limit
- **THEN** the fetch fails with a curated error naming page 2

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

The agent tool surface SHALL forward a REST source's `pagination` unchanged on source creation and on inline pipeline REST roots. It SHALL relay `pagingNotice` and `pagesFetched` to the agent.

#### Scenario: Agent creates a paged source
- **WHEN** the agent's create-REST-source tool is called with a `pagination` object
- **THEN** the backend create request carries the same `pagination` object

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
