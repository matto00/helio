## ADDED Requirements

### Requirement: Only integer delta-seconds Retry-After is honoured

When a helio-mcp request is answered 429, the client SHALL honour the response's `Retry-After` header only when its value is a non-negative integer written as ASCII digits only (RFC 9110 delta-seconds), waiting that many seconds. Any other value, including an empty or whitespace-only value, a hexadecimal, negative, fractional or non-numeric value, and the HTTP-date form, SHALL be treated as absent: the client falls back to its exponential backoff (1 s, 2 s, 4 s, ...) and the rate-limit error it eventually raises reports no retry-after value. No random jitter is added to either wait.

#### Scenario: Integer delta-seconds is waited out

- **WHEN** the backend answers 429 with `Retry-After: 3` and then succeeds
- **THEN** the client waits exactly 3000 ms before re-sending and returns the success

#### Scenario: Blank or whitespace Retry-After falls back to backoff

- **WHEN** the backend answers 429 with `Retry-After` set to `""` or `" "` and then succeeds
- **THEN** the client waits 1000 ms (the base backoff) before re-sending, never 0 ms

#### Scenario: Malformed Retry-After falls back to backoff

- **WHEN** the backend answers 429 with `Retry-After` set to `0x10`, `-1`, `abc` or `1.5`
- **THEN** the client waits the exponential backoff for that attempt instead of a value derived from the header

#### Scenario: Repeated blank Retry-After never retries back-to-back

- **WHEN** the backend answers every request 429 with a blank `Retry-After`
- **THEN** the client's waits follow the exponential backoff schedule within the wait budget and the raised rate-limit error reports no retry-after value
