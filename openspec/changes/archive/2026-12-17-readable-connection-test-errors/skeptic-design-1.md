## Skeptic Report — design gate (round 1, skeptic-design-1.md)

Reviewed at HEAD bc6eafd4b13225a70dfd20440a708b441165914f (planning artifacts untracked in the change dir).

### What I verified (with evidence)

- **Spawn guard:** `assert-cwd.sh` returned `READY ambient=/home/matt/Development/helio branch=bug/test-connection-raw-error-bodies/hel-1025`.
- **Premise holds.** `RestRequestIssuer.issueTest` (backend/src/main/scala/com/helio/domain/connectors/RestRequestIssuer.scala:194-213)
  maps non-2xx to `RestResponseReads.errorText` = `RemoteErrorText.cap("HTTP <code>: <body prefix>")` (RestResponseReads.scala:26-29),
  and every other failure to `Left("Request failed")`. Both UI paths forward `result.error`:
  `TestConnectionAffordance.tsx:51` and `ConnectorsPage.tsx:110`.
- **(a) Unresolvable host: the SSRF guard handles it before `issueTest`, and it is already readable.** `issueTest` calls
  `guardedPoolSettings` -> `ContentSourceSupport.validateAndResolve` -> `checkResolvedHost`
  (ContentSourceEgressOps.scala:99-106), which returns `Could not resolve host '<host>'` on a resolver failure. After
  the guard passes, the connection uses `pinnedTransport` (ContentSourceSupport.scala:147-150), whose custom resolver
  returns the already-validated `InetAddress` and never resolves again. So inside `issueTest`, an
  `UnknownHostException` cannot happen, and D3's first branch is dead code. The spec scenario "A DNS failure is named
  ... instead of `Request failed`" already passes on unchanged main, so it cannot be red-first evidence.
- **(b) A log-only detail meets AC3 as worded.** The ticket's Fix section lists "log, expandable detail, or copyable
  diagnostics" as acceptable. The status code is in the user message. But D5's log line as specified has no
  correlation key (no host, no connector id), so an operator cannot match a warn line to the connector a user reports.
  It also has a credential-leak gap (see CR4).
- **(c) D4's fallback can hide a D2 message.** D2 removes only `<...>` (closed) markup from the JSON message. An
  unclosed `<abc`, or text like `a<b`, survives. D4 treats `<` followed by a letter, `/` or `!` as markup, so it would
  replace the whole status message (code and hint included) with `Connection test failed.` D4 is also placed in
  `ConnectionTest.run`, which serves SQL too (SourceInferTestOps.scala:60). That goes against the proposal's non-goal
  "SQL connection-test messages unchanged", and the only planned test checks `SqlTls.RefusedMessage` (about 280
  characters, SqlTls.scala:59-61).
- **(d) Some D3 exception assumptions are unrealistic or untested.** (1) `UnknownHostException` cannot occur (see a).
  (2) The outbound pool sets `connectingTimeout 10s` and `idleTimeout 30s` (PinnedPoolSettingsCache.scala:55-60).
  The server keeps Pekko's default 20 s `request-timeout` for `POST /api/sources/test` (application.conf:13-14; only
  the converse route uses `withRequestTimeout`, AssistantConversationRoutes.scala:299). When the upstream accepts the
  connection and then hangs, Pekko answers the browser with its own 503 at 20 s, 10 s before the client's idle timeout
  could produce D3's "did not respond in time". The timeout scenario therefore cannot pass at route level or in either
  UI path. (3) D3 says each class MUST be confirmed by a probe, but the probe lists in D7 and task 1.1 contain no TLS
  case and no refused case (task 1.1: HTML 301, HTML 500, JSON 401, hung accept, `.invalid`), and no connect-timeout
  case. A Pekko connect timeout usually surfaces as a `StreamTcpException` caused by a `ConnectException("Connect
  timeout ...")`, which D3 as written would report as "refused".
- **(e) Consumers.** `helio-mcp/src` has no reference to `test_connection`, `testConnection` or `sources/test`
  (git grep, zero hits). The assistant's `test_connection` returns `TestConnectionResponse` JSON
  (AssistantToolExecutor.scala:198-210), so it inherits the change. `toolStepSentence.ts:97-112` reads only `ok`.
  The design's consumer list leaves out `RestApiForm.tsx:161`. It renders `TestConnectionAffordance` for the bare-URL
  REST path in the Add Source form, which is the main user of the `SourceInferTestOps` bare-URL branch that D4 changes.
  The two UI paths also have different `catch` fallbacks: `"Connection test failed."` (TestConnectionAffordance.tsx:55)
  and ``Connection to "<name>" failed.`` (ConnectorsPage.tsx:116). Any thrown failure, including the 20 s 503 above,
  therefore shows different text on the two paths, which breaks AC4. D6's "frontend unchanged" premise does not hold
  for that path.
- **Existing contract.** openspec/specs/connection-test-endpoint/spec.md:57-65 requires that the response carry no
  value from the connector config or credentials other than the curated `error`. D2 deliberately copies text from
  the upstream body into `error`. Upstream APIs often echo the key they rejected ("invalid api key sk-..."), and the
  design adds no redaction. D5's log excerpt has the same problem, although the new spec delta says the log line
  "SHALL NOT include ... the connector's credential".
- **Common JSON error shapes are dropped.** D2 accepts only a top-level string `message`, `error` or `detail`. Google
  APIs, OpenAI and Stripe nest it: `{"error":{"message":...}}`. GraphQL and JSON:API use `{"errors":[{"message"...}]}`.
  Today those users can see the message inside the raw 500-character text. After D2 they would lose it, which makes
  the result less actionable for the most common real APIs.
- **Existing specs that change.** `RestApiConnectorDriverErrorCapSpec.scala:53-75,164` and
  `RestApiConnectorDriverSpec.scala:113-121` assert the old test-path text. Risks R1 covers them. File sizes are fine:
  RestRequestIssuer.scala is 214 lines.
- **No placeholders or scope drift.** Each AC maps to a task: AC1 to 2.1/2.2/5.2, AC2 to 2.1/5.1, AC3 to 2.2/5.4, AC4
  to 3.1/5.5. AC2 and AC4 are not met in practice, for the reasons above.

### Verdict: REFUTE

### Change Requests

1. **Timeout path (D3, D7, spec "A timeout is named").** Give `issueTest` its own overall deadline, shorter than the
   server's 20 s request-timeout (for example 15 s, covering the response headers and the body prefix or count). When
   it expires, produce the "did not respond in time" message, so the answer reaches `POST /api/sources/test` as
   `200 {ok:false}` and not as Pekko's 503. Name the deadline in the spec scenario, which now says only "the test's
   time limit". The D7 hung-accept case must assert at route level that the response is a 200 with the timeout text
   within that deadline, plus a bounded wait. Record the reason in design.md: the 20 s server timeout against the
   30 s client idle timeout.
2. **Remove or relabel D3's DNS branch.** Inside `issueTest`, `UnknownHostException` cannot happen: the guard resolves
   first and the transport is pinned. State in design.md that the guard's existing curated message
   (`Could not resolve host '<host>'`) owns the DNS case, and either drop the `UnknownHostException` branch or keep it
   only with a recorded reason. Label the `.invalid` route scenario a regression guard (green on main), not red
   evidence, so the red-evidence commit does not present it as a reproduction.
3. **Probes must cover each D3 branch the code keeps.** Add to D7 and task 1.1: a refused port (a bound and closed
   port), a TLS failure (an `https://` URL pointing at a plain-HTTP fixture is enough to raise an `SSLException`
   chain), and a connect timeout if the guard allows one locally. If it does not, record why and classify a connect
   timeout by what the probe shows. Do not assume `ConnectException` means "refused": tell "Connection refused" apart
   from "Connect timeout" by the probed shape.
4. **Redact credentials from the D2 message and the D5 excerpt.** Before text from the upstream body reaches `error` or
   the log, replace every occurrence of the request's credential values (the auth header value, or the injected auth
   query parameter value) with a fixed token such as `[redacted]`. That keeps the existing requirement at
   connection-test-endpoint/spec.md:57-65 and the new log SHALL true. Add a test where the upstream echoes the
   credential in a 401 JSON `error` and in an HTML body. Neither the response nor the captured warn line may contain
   it.
5. **D2 must leave no character that D4 treats as markup.** Specify D2's sanitiser so that no `<` followed by a letter,
   `/` or `!` can remain, for example by dropping or replacing every `<`, not only closed `<...>` tags. Add a property
   test (task 5.1/5.3): for every status class and for hostile JSON messages (`"a<b"`, `"<unclosed"`,
   `"</x"`), `ConnectionTest.userFacing(ConnectionTestFailure.forStatus(...))` returns its input unchanged.
6. **Limit D4 to the REST path, or prove that SQL is unaffected.** Either apply `userFacing` only to the REST branches
   (`testRest`, both the connectorId and the bare-URL branch), which keeps SQL out of scope as the non-goals say, or
   keep it in `ConnectionTest.run` and add a test that passes every curated SQL test message through unchanged
   (`SqlFailureMessage`/`SqlConnectionProbe` outputs, `ReadOnlySqlGuard` message constants, the egress and config
   refusals), not only `SqlTls.RefusedMessage`.
7. **Accept the common nested JSON error shapes in D2.** In addition to a top-level string `message`, `error` or
   `detail`, accept `error.message` (an object `error` holding a string `message`) and `errors[0].message`. Keep the
   same sanitising, the 160 code-point bound, redaction (CR4) and a fixed order of precedence. Unit-test each shape.
8. **AC4 on the thrown path (D6, task 3.1/5.5).** The two UI paths show different fallback text when `testConnection`
   throws (TestConnectionAffordance.tsx:55 and ConnectorsPage.tsx:116). Make them show the same message, or show that
   neither can be reached after CR1 and pin that with a test. Name `RestApiForm.tsx` (Add Source, bare URL) in
   design.md's consumer list and in the 5.6 UI check, next to `ConnectorRow` and the folded toast.
9. **Make the D5 log line traceable.** Add the request host (no user-info, no path or query, because templated paths
   and query strings can carry secrets) and the connector id when it is known (the persisted path; `issueTest` can take
   an optional label). Without one of these, an operator cannot match a warn line to the failing connector, and AC3
   ("available for debugging") is not met in practice. Update the log requirement in the spec delta and test 5.4.

### Non-blocking notes

- For a 3xx response, the `Location` header's scheme and host (never its path or query) would make the main example
  in the ticket (a 301 from a wrong base URL, usually http to https) say how to fix it: "It redirects to
  https://api.example.com: check the base URL."
- D2 requires a JSON content type before reading a message. Some APIs send JSON as `text/plain`. Consider trying a
  bounded parse when the body prefix starts with `{`, under the same sanitising rules.
- A truncated 2xx entity on the test path (RestApiConnectorDriverErrorCapSpec.scala:146-164) will now get D3's generic
  "could not be completed". That is fine, but list it in the PR's set of changed assertions (R1).
