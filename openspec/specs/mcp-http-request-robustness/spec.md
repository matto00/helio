# mcp-http-request-robustness Specification

## Purpose
Defines how the helio-mcp HTTP client bounds each backend request in time, honours tool-invocation cancellation, turns
empty or non-JSON success bodies into typed results, and releases response bodies it discards.

## Requirements

### Requirement: Per-request timeout

Each attempt of a helio-mcp backend request (the fetch and the reading of its response body) SHALL be abandoned when
it has not completed within the request timeout, and the request SHALL fail with a timeout error that is a
`HelioApiError`, carries the request URL, and whose message states that the backend did not respond within the timeout
in seconds. The message SHALL NOT contain the configured base URL. The request timeout SHALL be
`HELIO_API_TIMEOUT_SECONDS` (an integer from 1 to 300, default 30). Time spent sleeping on 429 retries SHALL NOT count
against it.

#### Scenario: A fetch that never resolves times out

- **WHEN** the backend never answers a request and the timeout is 30 seconds
- **THEN** after 30 seconds the request fails with a timeout `HelioApiError` naming 30 s, and no earlier

#### Scenario: A body that never finishes times out

- **WHEN** the backend sends 200 headers but the body never completes
- **THEN** the request fails with the same timeout error once the timeout elapses

#### Scenario: Invalid configured timeout is refused

- **WHEN** `HELIO_API_TIMEOUT_SECONDS` is `0`, `301`, `1.5`, negative or non-numeric, in stdio or HTTP mode
- **THEN** configuration loading fails with a message naming the variable and its 1..300 range

### Requirement: Model-backed routes get a longer timeout

Requests to `POST /api/dashboards/:id/ask` and `POST /api/refinements` SHALL use a timeout of 120 seconds, or the
configured request timeout when that is larger.

#### Scenario: Ask is not cut at 30 seconds

- **WHEN** an ask request takes 90 seconds with the default configuration
- **THEN** it completes normally, and it would time out only after 120 seconds

### Requirement: Cancelled invocation aborts in-flight requests

When the MCP tool invocation a request belongs to is cancelled, the client SHALL abort that request's in-flight fetch
or body read, not re-send it, and fail it with a `HelioApiError` whose message states that the invocation was cancelled.

#### Scenario: Cancel during a stalled fetch

- **WHEN** a tool invocation's signal aborts while its request is waiting on the backend
- **THEN** the fetch's own signal is aborted and the request fails at once with a cancellation `HelioApiError`

### Requirement: Typed handling of empty and non-JSON success bodies

A 2xx response other than 204 with an empty body SHALL resolve to `undefined`. A 2xx response whose body is not valid
JSON SHALL fail with a `HelioApiError` carrying the response status and the request URL, and SHALL NOT surface a raw
`SyntaxError`.

#### Scenario: Empty 200

- **WHEN** the backend answers 200 with an empty body
- **THEN** the request resolves to `undefined`

#### Scenario: HTML 200

- **WHEN** the backend answers 200 with an `<html>` body
- **THEN** the request fails with a `HelioApiError` whose status is 200 and whose url is the request URL

### Requirement: Discarded response bodies are released

A 401 response body SHALL be cancelled before the auth error is thrown, and the body of every 429 that is retried
SHALL be consumed before the retry.

#### Scenario: 401 body cancelled

- **WHEN** the backend answers 401
- **THEN** the response body stream is cancelled and `HelioAuthError` is thrown

#### Scenario: Retried 429 body consumed

- **WHEN** the backend answers 429 with a body and the client retries
- **THEN** that 429 response's body has been read to completion before the retry is sent
