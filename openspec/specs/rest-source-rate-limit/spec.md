# rest-source-rate-limit Specification

## Purpose
Lets a REST source's pipeline-run read survive an API's rate limit: retry an HTTP 429 (and optionally 503) within
bounds, honoring `Retry-After`, and optionally pace its own requests.

## Requirements

### Requirement: A REST source may declare rate-limit handling

A REST source config SHALL accept an optional `rateLimit` object with `maxRetries` (integer 0..10, default 3),
`maxWaitSeconds` (integer 1..120, default 60), `retryOn503` (boolean, default false) and `minIntervalMs` (integer
0..60000, default 0). A value of the wrong type or out of range, a non-object `rateLimit`, or any other key inside it
SHALL be rejected with `400` naming the field, on source create, infer/test requests, inline pipeline roots and
proposal- or assistant-authored REST roots. A stored `rateLimit` SHALL round-trip unchanged; a config without it SHALL
decode as before.

#### Scenario: Unknown key
- **WHEN** a REST source is created with `rateLimit: {"maxRetries": 2, "retries": 5}`
- **THEN** the response is `400` naming `rateLimit.retries` and nothing is created

#### Scenario: Proposal-authored source keeps it
- **WHEN** a pipeline proposal's inline REST root carries a valid `rateLimit` and is applied
- **THEN** the created source's config carries the same `rateLimit`

### Requirement: A pipeline-run read retries HTTP 429

When a request of an engine read of a REST source (any page of a pipeline run or dry run, the source sample route and
pipeline step/Output previews) receives
`429`, the system SHALL retry it up to `maxRetries` times. The delay SHALL honor `Retry-After` (delta-seconds or
HTTP-date) plus a small random jitter; without a usable `Retry-After` it SHALL be exponential backoff with jitter. The
system SHALL NOT block a thread while waiting. Every retry SHALL pass the egress guard and same-origin check again
before any connection is opened. A retry SHALL NOT count against the paging `maxRequests` bound.

#### Scenario: API recovers within the cap
- **WHEN** page 2 returns `429` with `Retry-After: 2` and then `200`
- **THEN** the read waits about 2 seconds, retries page 2, and the run succeeds with every page's rows

#### Scenario: Guard runs before a retry
- **WHEN** the host passes the egress guard on the first attempt but is blocked when re-resolved for the retry
- **THEN** the retry is refused with the guard's error and no retry request is sent

### Requirement: Retry waiting is bounded and fails fast

A request SHALL wait no more than `maxWaitSeconds` in total across its retries, and a paged read SHALL never wait past
its total time budget nor start any request (retry included) after it. A delay that would exceed either bound (including a huge or hostile `Retry-After`) SHALL fail
the request immediately without waiting. Exhausted or refused retries SHALL fail with a curated message naming the
status and the bound, containing no response body, URL or credential; a paged read keeps its `Page N: ` prefix.

#### Scenario: Exhausted retries
- **WHEN** every attempt returns `429` and `maxRetries` is 3
- **THEN** exactly 4 requests are made and the read fails with `HTTP 429: still rate limited after 3 retries`

#### Scenario: Waits exhaust the paging budget
- **WHEN** each of three pages first returns `429` with `Retry-After: 50` under a 120 second paging budget
- **THEN** page 3 fails at once naming the time left, without waiting past the budget, and no further request is sent

#### Scenario: Hostile Retry-After
- **WHEN** a `429` carries `Retry-After: 99999999`
- **THEN** the read fails at once, without waiting, with a message naming the requested wait and the allowed wait

### Requirement: Other statuses keep their terminal behavior

A `503` SHALL be retried only when `retryOn503` is true. Every other non-2xx status, and any status when `maxRetries`
is 0, SHALL fail exactly as before this change, with the same message and a single request.

#### Scenario: 503 without opt-in
- **WHEN** a request returns `503` and `retryOn503` is not set
- **THEN** one request is made and the error is today's `HTTP 503: <body prefix>`

### Requirement: Interactive single-request paths do not retry or throttle

Source create, infer, the source preview route (`GET /api/data-sources/:id/preview`), connection test and the propose-time root-schema dry run SHALL make a single request
and return a `429` exactly as before, whatever `rateLimit` says.

#### Scenario: Infer against a rate-limited API
- **WHEN** `POST /api/sources/infer` hits an API that returns `429`
- **THEN** one request is made and the error is unchanged from before this change

### Requirement: An optional throttle paces one read

When `minIntervalMs` is greater than 0, the start of each request of one pipeline-run read (pages, retries and the
early-stop probe) SHALL be at least `minIntervalMs` after the start of the previous request of that read. The first
request SHALL NOT be delayed, and throttle waiting SHALL count against the paging time budget.

#### Scenario: Paced pages
- **WHEN** a four-page read has `minIntervalMs: 500`
- **THEN** consecutive request starts are at least 500 ms apart and the first request is sent immediately

### Requirement: An unpaged run read has one time limit across its retries
An engine read of a REST source without `pagination` SHALL end within 60 seconds plus its effective `maxWaitSeconds`,
counted from its first request and including every retry and every wait before a retry; time spent waiting for shared
read capacity before the first request SHALL NOT count, and before a retry it SHALL. No retry SHALL start after the limit, and a retry wait that would
cross it SHALL fail the read at once with a curated message naming the status and the time left.

#### Scenario: Slow rate-limited answers do not add up without bound
- **WHEN** every attempt of an unpaged run read is answered with a `429` only after most of a minute
- **THEN** the read fails within its limit instead of using a full request time per retry

#### Scenario: A normal rate-limited read is unchanged
- **WHEN** an unpaged run read gets a `429` with `Retry-After: 2` and then `200`
- **THEN** it waits about 2 seconds, retries and succeeds
