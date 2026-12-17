# csp-violation-reports Specification

## Purpose
Collect browser reports of content-policy violations through a public, log-only endpoint that never records a URL path, token, address or user.

## Requirements

### Requirement: Public violation report endpoint
`POST /api/csp-reports` SHALL accept a browser's `application/csp-report` body from any visitor with no credential, from any or a `null` Origin, and answer `204` with no body. It SHALL store nothing in the database and offer no way to read reports.

#### Scenario: Report from a token page on another origin
- **WHEN** a browser on a `no-referrer` page of the frontend origin reports a violation to the API origin
- **THEN** one `csp_violation` line is logged and the answer is `204`

#### Scenario: Ignored input
- **WHEN** the content type is another one, the body is over 16 KiB, is not JSON or lacks the report
- **THEN** the answer is `204` and no violation line is logged

### Requirement: A log line never carries a token or a person
The line SHALL hold only: a known directive name, the blocked resource's origin or keyword, a fixed route pattern, the disposition and whether a browser extension is the likely source. It SHALL NOT hold a path, query, fragment, user info, referrer, script sample, IP address, user id or user agent, nor a control character.

#### Scenario: A token in every field
- **WHEN** a report has a token in each of its fields, and in the request's URL, cookies and headers
- **THEN** no log output of the request contains it

#### Scenario: Unknown values
- **WHEN** the directive, page or disposition is not known
- **THEN** it is logged as `other`

### Requirement: Logging is bounded
Each instance SHALL log at most 60 violation lines per minute, and SHALL write one line when that limit is first passed in a minute. Requests SHALL also be limited per client address by the shared address limiter (see the next requirement).

#### Scenario: Flood
- **WHEN** 1,000 valid reports arrive in one minute
- **THEN** 60 violation lines are logged, one budget-reached line is logged, and every answer is `204` or `429`

### Requirement: Reports are limited per client address
`POST /api/csp-reports` SHALL accept at most `CSP_REPORT_IP_LIMIT` requests (default 20) from one client address in a fixed 60-second window, using the address resolution of the other per-address limits (`RATE_LIMIT_TRUSTED_PROXY_HOPS`), as a budget of its own that shares nothing with the anonymous, sign-up, sign-in or Google start budgets. The count SHALL be taken after the path and method match and before the request body is looked at. A request over the limit SHALL get `429` with `Retry-After` and SHALL log no violation line; every other answer keeps its `204` rule. The route SHALL stay outside cors, CSRF and the general `/api` limit. A request whose address cannot be known SHALL NOT be limited.

#### Scenario: The 21st report from one address
- **WHEN** one address posts 21 valid reports in a minute
- **THEN** the first 20 get `204` and a violation line each, and the 21st gets `429` with `Retry-After` and no line

#### Scenario: Another address
- **WHEN** the first address is over its limit and a second address posts a valid report
- **THEN** the second gets `204` and its line

#### Scenario: Separate budgets
- **WHEN** one address has used up the report budget, or has used up the anonymous budget
- **THEN** its anonymous, sign-up and sign-in budgets are untouched in the first case, and its reports still get `204` in the second

#### Scenario: Wrong method or path
- **WHEN** a request to `/api/csp-reports` has another method, or a path next to it, such as `/api/csp-reports/extra`
- **THEN** it counts nothing against the report budget

#### Scenario: Body is not looked at first
- **WHEN** a report is oversized, of the wrong content type or empty
- **THEN** it still counts against the report budget
