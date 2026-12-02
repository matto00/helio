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

Requests to `POST /api/dashboards/:id/ask` and `POST /api/refinements`, the synchronous pipeline run
`POST /api/pipelines/:id/run` (dry or real), the multipart CSV content upload `POST /api/data-sources`, and the two
proposal-apply routes that run a pipeline synchronously, `POST /api/pipelines/apply-proposal` and
`POST /api/proposals/apply`, SHALL use a timeout of 120 seconds, or the configured request timeout when that is larger.
Every other request, including the image upload `POST /api/uploads/image`, a CSV source created from a URL, and the
dashboard-only proposal apply `POST /api/dashboards/apply-proposal`, SHALL use the configured request timeout.

#### Scenario: Ask is not cut at 30 seconds

- **WHEN** an ask request takes 90 seconds with the default configuration
- **THEN** it completes normally, and it would time out only after 120 seconds

#### Scenario: A synchronous pipeline run is not cut at 30 seconds

- **WHEN** `run_pipeline` waits on the backend with the default configuration
- **THEN** the request is not abandoned at 30 seconds, and it times out only after 120 seconds

#### Scenario: A CSV content upload is not cut at 30 seconds

- **WHEN** `create_csv_data_source` uploads `content` and the backend has not answered within 30 seconds, with the default configuration
- **THEN** the request is not abandoned at 30 seconds, and it times out only after 120 seconds

#### Scenario: A pipeline or combined proposal apply is not cut at 30 seconds

- **WHEN** `apply_pipeline_proposal` or `apply_combined_proposal` waits on the backend with the default configuration
- **THEN** the request is not abandoned at 30 seconds, and it times out only after 120 seconds

#### Scenario: A configured timeout above 120 seconds wins

- **WHEN** `HELIO_API_TIMEOUT_SECONDS` is 200 and a pipeline run, CSV content upload, pipeline or combined proposal apply, ask or refinement request waits on the backend
- **THEN** the request times out after 200 seconds

#### Scenario: Other requests keep the configured timeout

- **WHEN** any other request, such as a pipeline read, an image upload or a dashboard-only proposal apply, waits on the backend with the default configuration
- **THEN** it times out after 30 seconds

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

### Requirement: Typed handling of a broken success-body read

When the backend answers 2xx (other than 204) and reading the response body then fails for any
reason other than helio-mcp's own timeout or invocation-cancel abort (for example the connection is
reset, or closed before the declared body length), the request SHALL fail with a
`HelioBodyReadError`, a subclass of `HelioApiError`, whose `status` is the response status and
whose `url` is the request URL. Its message SHALL name the status, the HTTP method and the request
path, and SHALL NOT name the base URL or origin other than inside the underlying cause text. Neither its `url` nor its message SHALL contain the userinfo of the configured base URL. The
request SHALL NOT be retried. A raw `TypeError` (or other non-helio-mcp error) SHALL NOT surface.

#### Scenario: Connection reset mid-body

- **WHEN** the backend sends 200 headers and part of the body, then resets the connection
- **THEN** the request fails with a `HelioBodyReadError` whose status is 200, whose url is the request URL, and whose message names the method and request path

#### Scenario: Connection closed before the declared length

- **WHEN** the backend sends 200 headers declaring a content-length, writes fewer bytes, then closes the connection cleanly
- **THEN** the request fails with a `HelioBodyReadError` whose status is 200

#### Scenario: Userinfo in the base URL never leaks

- **WHEN** the configured base URL carries userinfo and a 2xx body read fails with a cause whose text embeds that URL
- **THEN** neither the error's url nor its message contains the username or password

#### Scenario: Own timeout keeps its error

- **WHEN** the body read stalls past the request time limit
- **THEN** the request fails with `HelioTimeoutError`, not `HelioBodyReadError`

#### Scenario: Own cancel keeps its error

- **WHEN** the invocation is cancelled while the 2xx body is being read
- **THEN** the request fails with the existing cancellation `HelioApiError`, not `HelioBodyReadError`
