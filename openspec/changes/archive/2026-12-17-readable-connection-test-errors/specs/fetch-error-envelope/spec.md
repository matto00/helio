## MODIFIED Requirements

### Requirement: REST remote error text is capped at the connector
When a REST connector fetch receives a non-2xx response, the error text the connector returns (`HTTP <code>: <body>`)
SHALL be at most 500 Unicode code points, never splitting a surrogate pair, followed by the marker ` … [truncated]`
when it was cut. This SHALL be the same cap and marker as the propose-time dry-run cap, implemented by one shared
function. Text at or under the cap SHALL pass through unchanged. Every consumer of a fetch error (the proposal-apply
blocked-run reason, source `fetchError`, the run `error_log`) SHALL receive only the capped text. A REST connection
test (`POST /api/sources/test`, the assistant `test_connection` tool) does not return `HTTP <code>: <body>`: its
`error` is the readable message defined by the `connection-test-endpoint` capability, which never carries body text
beyond one redacted, markup-free JSON message of at most 160 code points.

#### Scenario: Oversized body on a connection test
- **WHEN** the assistant calls `test_connection` for an inline REST config whose endpoint returns HTTP 500 with a
  100,000-character body
- **THEN** the tool result's error names HTTP 500 and contains none of the body's text (or, for a JSON body, at most
  its 160-code-point message)

#### Scenario: Oversized body on proposal apply
- **WHEN** a proposal is applied with an inline REST root whose endpoint returns HTTP 500 with a 100,000-character body
- **THEN** the blocked-run reason quotes only the capped error text, not the full body

#### Scenario: Surrogate pair at the cut
- **WHEN** the 500th and 501st UTF-16 units of the error text are one astral character's surrogate pair
- **THEN** the capped text ends with whole code points (no lone surrogate) followed by ` … [truncated]`

#### Scenario: Short error unchanged
- **WHEN** the error text is 500 code points or fewer
- **THEN** it is returned exactly, with no marker

### Requirement: REST remote error body is read with a byte bound
When a REST connector request (a fetch or a connection test) receives a non-2xx response, the connector SHALL read at
most a small fixed number of body bytes (4 KiB) and then stop reading and release the connection, rather than reading
the whole body before capping. For a fetch, the resulting error text SHALL equal what `HTTP <code>: <body>` capped at
500 code points would be for the full body, for every body the previous implementation returned capped text for; a
body that is larger than the previous whole-body read ceiling, or never ends, SHALL yield the capped text once the byte
bound is reached, instead of a generic request failure. A connection test builds its readable message from the same
bounded prefix. A 2xx response's handling and size ceiling SHALL be unchanged; a 2xx body over its body limit SHALL
fail with the curated body-limit message (naming the limit in force and how to raise it) on a fetch and on a
connection test. Any other 2xx body failure (a truncated entity, a timeout) SHALL keep `Request failed` on a fetch; on
a connection test it SHALL give the readable transport message of the `connection-test-endpoint` capability.

#### Scenario: Very large error body
- **WHEN** a REST endpoint answers HTTP 500 with a body far larger than 8 MiB
- **THEN** a fetch returns `HTTP 500: ` plus the head of the body capped at 500 code points with ` … [truncated]`,
  having held no more than the byte bound plus one received chunk of the body, and having stopped reading it

#### Scenario: Never-ending error body
- **WHEN** a REST endpoint answers HTTP 500 and streams body bytes slowly without ever completing
- **THEN** the connector returns its error once the byte bound is reached, without waiting for the request timeout

#### Scenario: Ordinary error body unchanged
- **WHEN** a REST endpoint answers non-2xx to a fetch with a body that is short, or long but under the old ceiling
- **THEN** the error text is identical to the text produced by capping `HTTP <code>: <full body>`

#### Scenario: Success path unchanged
- **WHEN** a REST endpoint answers 2xx with a body at or under its body limit
- **THEN** the fetch result is the parsed JSON, and a connection test's result is the same as before

#### Scenario: 2xx body over the limit
- **WHEN** a REST endpoint answers 2xx with a body over the body limit in force (8 MiB by default, or the source's
  `maxResponseBytes`), with a declared Content-Length or chunked
- **THEN** the fetch and the connection test fail with `The response body is larger than the <limit>-byte limit; raise
  the source's maxResponseBytes (at most 16777216) or narrow the response` (at the ceiling, the ceiling variant), not
  `Request failed`

#### Scenario: 2xx body that is not a size failure
- **WHEN** a REST endpoint answers 2xx and the connection closes before the declared Content-Length is received
- **THEN** the fetch fails with `Request failed` and the connection test fails with a readable transport message
