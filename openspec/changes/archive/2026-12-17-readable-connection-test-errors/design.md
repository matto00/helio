## Context

- `RestRequestIssuer.issueTest` (domain/connectors) is the one place a REST connection test is issued, for a persisted
  connector (`RestApiConnectorDriver.testConnection`) and for a bare URL (`testConnectionEphemeral`). A non-2xx answer
  becomes `RestResponseReads.errorText` = `RemoteErrorText.cap("HTTP <code>: <body prefix>")` (500 code points, HEL-1841
  and HEL-1877). Any transport exception becomes `Left("Request failed")` after `log.error(..., e)`.
- Before `issueTest`, the SSRF guard (`ContentSourceEgressOps`, lines ~99-106) resolves the host and refuses an
  unresolvable one with the curated `Could not resolve host '<host>'`; the connection is then pinned to the checked
  address, so `issueTest` never sees an `UnknownHostException`. The DNS case is owned by the guard and already readable.
- `POST /api/sources/test` runs under Pekko's 20 s server `request-timeout` (application.conf); the outgoing client's
  30 s idle timeout fires after it, so today a hung upstream yields a 503 to the client, never a test message.
- `ConnectionTest.run` (services/sources) wraps any SPI result (SQL and REST) into `TestConnectionResponse(ok, error)`;
  `SourceInferTestOps.testRest` calls it for `connectorId` and builds the bare-URL response itself.
- Consumers of the REST `error`: `TestConnectionAffordance` (inline `InlineError`; used by `RestApiForm` in the Add
  Source modal and by `ConnectorRow` on `/connectors` at 1100 px and wider), `ConnectorsPage.handleTestConnectionFromMenu`
  (toast, under 1100 px), and the assistant's `test_connection` tool (via `SourceService.testRest`). helio-mcp has no
  connection-test tool.
- `AssistantTlsConsent.withAskInstruction` matches `error` exactly against `SqlTls.RefusedMessage`; SQL messages are
  out of scope and must not pass through any new REST logic.
- `errorText` is also used by `issuePage` (source fetch, refresh, runs); those consumers are out of scope.

## Goals / Non-Goals

**Goals:** a readable, bounded, markup-free `error` for every REST test failure; the reason named for status, TLS,
refused, connect failure and timeout; no credential echoed; the raw detail in the backend log; one message, including
the thrown-request fallback, on every UI path and in the assistant.

**Non-Goals:** changing source fetch/run error text; SQL test messages; DNS text (the guard owns it); a new UI
element; a wire shape change.

## Decisions

**D1. Build the message where the failure is classified: in `issueTest`, through a new pure helper.** A new object
`ConnectionTestFailure` (domain/connectors, beside `RemoteErrorText`) holds pure functions `forStatus`,
`forException`, `excerpt` and `redact`. `issueTest` calls `forStatus` instead of `errorText` (it still reads at most
`RemoteErrorText.MaxBodyBytes` with `readBodyPrefix`) and `forException` in its generic `recover` case. The 2xx
size-limit case (`isBodyTooLarge`) is unchanged. Rejected: classifying in the service from the string (the exception
type is gone; parsing `HTTP <code>:` is fragile).

**D2. Status message.** `The server answered HTTP <code> (<reason>).` where `<reason>` is the reason phrase of the
code Pekko registers (`StatusCodes.getForKey(code)`), never the response's own status-line text (Pekko keeps an
unregistered code's reason phrase from the wire, up to 64 upstream-chosen characters); an unregistered code reads
`The server answered HTTP <code>.` A test sends `599 <b>x</b>` and asserts no `<` and no `x` text. Plus one hint:
3xx `It redirects to <scheme>://<host>: check the base URL.` (scheme and host parsed from `Location` with Pekko's
`Uri`, host at most 100 code points, else the fallback; when absent or unparseable, `It redirects to another address:
check the base URL.`); 404 `Check the base URL
and path.`; 401/403 `Check the connector's credential.`; 429 `It is limiting requests: try again later.`; 5xx `The
server had an error: try again later.`; other 4xx no hint. When the content type is JSON, or the trimmed body starts
with `{`, and it parses to an object, the first string found at `message`, `error`, `detail`, `error.message`,
`errors[0].message` (in that order) is appended as ` It said: "<text>".`, after: `redact` (D4a), collapsing whitespace
to one line, and a cap of 160 code points plus `…`. If that text contains `<` or `>` it is dropped entirely (never
partially stripped). Nothing else from the body is ever in the message.

**D3. Exception message.** Walk the cause chain (at most 10 deep): `javax.net.ssl.SSLException` (any subclass) → `The
TLS handshake with the server failed, or its certificate could not be verified.`; a connect failure whose message says
the connection was refused → `The server refused the connection.`; a connect timeout → `The server did not accept the
connection in time.`; any other connect failure → `Could not connect to the server.`; anything else → `The request
could not be completed.` The exact exception class and message Pekko raises for each case are fixed by probes against
a real local server (D7), not assumed; `ConnectException` alone never means "refused".

**D3a. A test deadline under the server request timeout.** `issueTest` races the whole test (connect, headers, the
2xx size count and the error body prefix) against `ConnectionTestFailure.TestDeadline` = 15 s (named constant, < 20 s request timeout, scheduled
with `pekko.pattern.after`). On expiry it answers `Left("The server did not respond within 15 seconds.")`; a late
response that arrives after the deadline has its body stream cancelled (`Sink.cancelled`, cycle 3: a drain would hold
the connection for an endless body). A spec-only constructor parameter
may shorten the deadline; a test asserts the production value is below the server `request-timeout` loaded from
the application config (not a literal 20). The SSRF guard's DNS lookup runs before the deadline starts and is out of
scope (stated residual).

**D4. One guard on the REST test paths only.** `SourceInferTestOps.testRest` maps both branches (`connectorId` via
`ConnectionTest.run`, bare URL via `testConnectionEphemeral`) through `ConnectionTest.restUserFacing(err)`: unchanged
unless the text contains markup (`<` followed by a letter, `/` or `!`) or exceeds `RemoteErrorText.MaxCodePoints`, then
`The connection test failed.` with the original logged at warn (bounded, redacted). `ConnectionTest.run` itself and the
SQL path are untouched. A test feeds every D2/D3/D3a output and every curated REST message (SSRF refusals, size and
read limits, missing credential) through the guard and asserts each comes out unchanged.

**D4a. No credential echo.** `redact(text, request)` builds a secret set from the outgoing request and replaces every
occurrence (longest first) with `[redacted]` in the JSON-sourced text and in the log excerpt. The set holds, each when
4 or more characters: every request header's whole value AND every whitespace-separated part of it (so `Bearer t`
yields the bare token `t`, and `Basic b64` yields `b64`); for a `Basic` value, the base64-decoded `user:password`
and the password alone; every query parameter value in decoded and in raw percent-encoded form; the URI user-info
and its password. This covers bearer, basic, API-key header and API-key query without plumbing the credential. Echo
tests: the upstream answers 401 echoing, one case each, the bare bearer token, the API-key header value and the
query value (raw and percent-decoded), each in a JSON `message` and in an HTML body; neither the response `error` nor
the log line contains any of them.

**D5. Detail goes to the log, not the wire.** One warn line per failed REST test: request host (no path, query or
user-info), connector id when known (passed to `issueTest` as an optional label; absent for a bare URL), status code
or exception class name, content type, and `excerpt(bodyPrefix)` = redacted, markup removed, whitespace collapsed, at
most 200 code points. Never request headers. The transport case keeps the stack trace. No API field is added: the
ticket names "log" as acceptable, the status code is in the message, and a copy button would need a wire field.

**D6. Frontend: one message source.** A small helper (`connectionTestErrorText(result | undefined)`, in
`features/sources/services/`) gives the text for `ok = false` (`result.error` or `The connection test failed.`) and for
a thrown request (`The connection test could not run. Try again.`). `TestConnectionAffordance` and
`ConnectorsPage.handleTestConnectionFromMenu` both use it, so the inline (≥ 1100 px), folded toast (< 1100 px) and Add
Source (`RestApiForm`) paths show identical text. Follow DESIGN.md; compare in the running app, both themes, 390 and
1280 px, on `/connectors` (both widths) and the Add Source modal.

**D7. Red first, real wire.** Before any implementation: a route-level spec (`POST /api/sources/test`, real JSON) with
real local servers bound in the spec and stopped in `afterAll`, the SSRF guard opened for loopback through the
existing test seam: 301 with HTML and a `Location`, 500 HTML, 401 JSON `{"error":{"message":...}}`, 401 echoing the
credential, a hung response (shortened deadline: 200 with the D3a message, not a 503), a closed port (refused), and
an `https://` URL to a plain-HTTP server (TLS). The run on unchanged main is committed verbatim as `.txt`. The DNS
(`.invalid`) case is a regression guard that already passes on main, labelled as such, not red evidence. A connect
timeout without a deterministic local repro is covered by a classifier unit test using the exception Pekko constructs
(cite the Pekko source), labelled as a guard.

## Risks / Trade-offs

- Existing specs may assert `Request failed` or `HTTP <code>:` on the test path; update only those covering
  `issueTest` and list them in the PR.
- A request still in flight at the deadline is not cancelled; it ends on the client's idle timeout. Bounded by the
  pool; accepted.
- Redaction by value can over-redact a short common value; the 4-character floor limits that.

## Planner Notes

- Self-approved: no wire shape change (D5), so `schemas/` and the OpenAPI stay; the contract skill gains one sentence.
- Self-approved: scope limited to the REST connection test; the same raw-body text in source `fetchError`/run
  `error_log` is a candidate follow-up, raised through triage, not filed by the lane.
- Design-gate round 1 REFUTE revisions 1-9 are addressed in D2-D7. Round 2: redaction parts (D4a), the
  `fetch-error-envelope` MODIFIED delta, registered reason phrases only (D2), deadline covering the 2xx count and
  compared with the configured request timeout (D3a). No migration.
- The longest message (registered reason, 100-code-point host or a 160-code-point JSON message, hint) stays under the
  500-code-point guard; 5.3 asserts the longest case. Error toasts auto-dismiss: the UI check confirms the message is
  readable in time (DESIGN.md), and the PR notes that the shared fallback text also shows on the SQL form.
