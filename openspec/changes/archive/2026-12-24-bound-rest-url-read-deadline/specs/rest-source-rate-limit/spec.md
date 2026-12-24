## ADDED Requirements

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
