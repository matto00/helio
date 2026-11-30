# mcp-rate-limit-handling Specification

## Purpose
Defines how the helio-mcp server's HTTP client handles backend 429 rate-limit responses so a throttled tool call either succeeds after a short transparent wait or fails fast with an actionable rate-limit error, never with an opaque MCP request timeout.

## Requirements

### Requirement: Bounded transparent retry of rate-limited requests

The helio-mcp HTTP client SHALL retry a generic 429 response (one not carrying the `CHAT_LIMIT_REACHED` code) after
waiting the server's `Retry-After` delta-seconds, or an exponential backoff when no usable `Retry-After` is present.
The total time spent waiting across all retries SHALL NOT exceed a fixed wait budget, and that budget SHALL be at most
half of the installed MCP SDK's default request timeout. When requests are made on behalf of one MCP tool invocation
or resource read, the budget SHALL be shared by every HTTP request made during that invocation, so the invocation's
cumulative wait never exceeds it. Requests made outside any tool invocation SHALL each have their own budget.

#### Scenario: Short Retry-After is waited out transparently

- **WHEN** the backend answers 429 with `Retry-After: 7` and then succeeds
- **THEN** the client waits 7 seconds, re-sends, and returns the successful response to the tool

#### Scenario: Cumulative waits never exceed the budget

- **WHEN** the backend keeps answering 429 with any sequence of `Retry-After` values, or none
- **THEN** the sum of all waits the client performs for that one request is no greater than the wait budget

#### Scenario: Waits across one tool invocation share the budget

- **WHEN** one tool invocation makes several HTTP requests in sequence and two of them are each answered 429 with
  `Retry-After: 25` before succeeding
- **THEN** the first 25-second wait is performed, the second is not, and the invocation fails with a rate-limit error
  reporting a retry-after of 25 seconds

#### Scenario: Multi-request tool caller sees a rate-limit error, not a timeout

- **WHEN** an MCP client with the SDK's default request timeout calls a tool that makes several HTTP requests, two of
  which are answered 429 with `Retry-After: 25`, and the backend round trips plus those waits would together exceed
  that timeout
- **THEN** the call resolves with an `isError` result whose text names the rate limit and the 25 s retry-after, rather
  than rejecting with request-timeout error `-32001`

#### Scenario: Budget stays below the SDK timeout

- **WHEN** the installed `@modelcontextprotocol/sdk` default request timeout is read
- **THEN** the wait budget is at most half of it

#### Scenario: Cancelled invocation stops waiting

- **WHEN** the caller cancels a tool invocation while the client is waiting out a 429
- **THEN** the client stops waiting, does not re-send, and fails that request

### Requirement: Rate-limit error instead of an over-long wait

When the wait a 429 asks for would push the cumulative waiting past the budget (the request's own, or the shared
budget of the tool invocation it belongs to), or the retry attempts are exhausted, the client SHALL NOT sleep or
re-send again. It SHALL fail the request with a rate-limit error that has status 429, carries the server's retry-after
in seconds when the server sent one, and whose message states that the request was rate limited and, when the server
sent a retry-after, after how many seconds to retry (otherwise that no retry-after was given). The tool result surfaced
to the MCP caller SHALL be an `isError` result containing that message, returned before the caller's request timeout.

#### Scenario: Near-timeout Retry-After surfaces immediately

- **WHEN** the backend answers 429 with `Retry-After: 59`
- **THEN** the client performs no wait and no re-send, and fails with a rate-limit error reporting a retry-after of 59 seconds

#### Scenario: Tool caller sees a rate-limit error, not a timeout

- **WHEN** an MCP client with the SDK's default request timeout calls a tool whose backend request is answered 429 with `Retry-After: 59`
- **THEN** the call resolves with an `isError` result whose text names the rate limit and the 59 s retry-after, rather than rejecting with request-timeout error `-32001`

#### Scenario: Daily chat cap is still not retried

- **WHEN** the backend answers 429 with body code `CHAT_LIMIT_REACHED`
- **THEN** the client surfaces it immediately with the code, without waiting, exactly as before

### Requirement: Workspace-context build survives rate-limited fetches

Building the workspace context (`get_workspace_context` and the `workspace-context` resource) SHALL never leave a
rejected promise unobserved. A failure of the Outputs fetch SHALL degrade only the Outputs section: every pipeline's
`outputs` SHALL be `[]` and the context SHALL carry a top-level `outputsError` string describing the failure (absent
when the Outputs fetch succeeded). A failure of the core fetches (data sources, dashboards, pipelines, pipeline shapes)
SHALL fail the call with the rate-limit error surfaced as an `isError` tool result, and the helio-mcp process SHALL keep
running. The process SHALL also install an `unhandledRejection` handler that logs a bounded message to stderr and keeps
serving.

#### Scenario: Core and Outputs fetches both rate limited past the budget

- **WHEN** `listDataSources` and `listAllOutputs` both answer 429 past the retry budget during `get_workspace_context`
- **THEN** the tool returns an `isError` result whose text names the rate limit
- **AND** no `unhandledRejection` is emitted and the process keeps serving further tool calls

#### Scenario: Only the Outputs fetch fails

- **WHEN** the core fetches succeed and `listAllOutputs` fails
- **THEN** `get_workspace_context` succeeds, every pipeline's `outputs` is `[]`, and `outputsError` carries the failure
  message

#### Scenario: Stray unhandled rejection

- **WHEN** any promise rejection in the helio-mcp process goes unhandled
- **THEN** a bounded line is written to stderr and the process does not exit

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
