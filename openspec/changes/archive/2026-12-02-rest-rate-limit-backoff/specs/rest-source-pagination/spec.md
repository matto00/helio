## MODIFIED Requirements

### Requirement: A failure partway through pagination fails the whole fetch

A non-2xx response, an unparseable body, an oversize body, a missing root selector, a transport failure or a repeated cursor/next URL on any page after the first SHALL fail the whole fetch. A `429` (and a `503` when `retryOn503` is set) SHALL first be retried as the `rest-source-rate-limit` capability specifies, and SHALL fail the whole fetch only once those retries are exhausted or refused. The curated error SHALL name the page number and follow the existing curated error conventions (no credentials). It SHALL surface as the source's `fetchError`, never as a partial result reported as success.

#### Scenario: 500 on page 2
- **WHEN** page 2 of a paged source returns `500`
- **THEN** the fetch fails with an error naming page 2 and the status, and no rows from page 1 are returned

#### Scenario: 429 on page 3
- **WHEN** page 3 returns `429` on every attempt
- **THEN** after the configured retries the fetch fails with an error naming page 3, and no rows are returned
