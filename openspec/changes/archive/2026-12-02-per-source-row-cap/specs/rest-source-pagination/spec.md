## MODIFIED Requirements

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
