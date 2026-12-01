## Skeptic Report — design gate (round 3, skeptic-design-3.md)

Reviewed at HEAD `6fa319d1a156c54f13d9d91ba75dea43d2b28eba` (planning artifacts untracked in the change dir).

### What I verified (with evidence)

- **Spawn-cwd guard**: `assert-cwd.sh` -> `READY ambient=/home/matt/Development/helio branch=bug/completion-token-off-query-string/HEL-1010`.
- **Archived HEL-955 D5 / THREAT** (`openspec/changes/archive/2026-09-06-pending-connector-handoff/design.md:104-111, 206-224`):
  D5 chose body "not the query string -- a query-string credential lands in access logs and `Referer` headers";
  THREAT lists "no application-level logging or echoing of the token" as a mitigation and its parenthetical
  concedes the CR4 GET makes "no logging" application-layer only. Read in full.
- **Premise (live tree)**: `ConnectorCompletionRoutes.scala` serves `post { entity(as[CompletionRequest]) }` and
  `get { parameter("token") }` under `path("connectors" / "completion")`; mounted in `optionalAuthenticate` inside
  `requireCsrfHeader` (`ApiRoutes.scala:929-963`); a GET not matched there falls through to
  `authDirectives.authenticate` (line ~966), so D4's "removed GET -> 401 anonymous" is grounded.
- **Round-2 CR1 (query probes vs. M3)**: RESOLVED. D4 now splits a body group (log assertion over body tokens only)
  from query probes with their own tokens judged only by "not honoured"; M3 is a body-rendering `logRequestResult`
  at default Debug, red through the log assertion and only because of the `pekko.loglevel = "DEBUG"` override
  (M3-without-override recorded as expected-green); M3c plain `logRequestResult` is a green control that also proves
  Pekko-routed Debug events reach the appender. Task 4.5 records M3-without-override and M3c. Unambiguous now.
- **Round-2 CR2 (sentinel logger)**: RESOLVED. D4 names the classic event-bus adapter
  (`Logging(classicSystem, ...)` / testkit classic `system.log`) and says why the typed `.log` is not a drain proof.
- **Round-2 non-blocking notes**: `request.allHeaders()` adopted in D5; empty Standing Constraints heading removed.
- **Round-1 CRs** (app.html placement, response-schema description, spec title + page-URI residual) remain resolved
  in proposal/design/tasks/spec delta.
- **Living spec** (`openspec/specs/connectors/connector-completion-token/spec.md`): has no requirement naming the
  GET, so ADDED is correct. It DOES carry `Requirement: A completion token's secret is disclosed only at mint time`
  -> `Scenario: Rejections do not echo the presented token` (lines 144-157): "WHEN a completion request is refused
  for any reason THEN the response body and the emitted logs do not contain the presented token value". This binds
  the new lookup route. See CR1.
- **Malformed JSON bodies echo their input text in the 400 response (source trace)**:
  - `ConnectorEntityProtocol` extends Pekko's `SprayJsonSupport` (`ConnectorEntityProtocol.scala:3,139`), whose
    `sprayJsValueByteStringUnmarshaller` calls `JsonParser(parserInput)` (pekko-http-spray-json 1.1.0
    `SprayJsonSupport.scala:47-55`).
  - spray-json 1.3.6 `JsonParser.fail` (`JsonParser.scala:222-237`) builds `ParsingException(summary, detail)` with
    `detail = s"\n$sanitizedText\n${" " * (col-1)}^\n"` -- the WHOLE input line (only ISO control chars replaced),
    and the exception message is `summary + ":" + detail` (lines 33-34).
  - `entity(as[...])` maps that failure to `MalformedRequestContentRejection(x.getMessage, x)`
    (pekko-http 1.1.0 `MarshallingDirectives.scala:56`); `RejectionHandler.default` completes
    `"The request content was malformed:\n" + msg` (`RejectionHandler.scala:202-203`); the project's
    `topLevelRejectionHandler` only re-wraps that text into `ErrorResponse` JSON (`TopLevelErrorHandlers.scala:62-66`).
  - So a syntactically broken lookup body such as `{"token":"<tok>"` (truncated) is answered `400` with a body
    containing `<tok>`. The old GET never had this channel (a `parameter("token")` miss echoes nothing). The design
    itself puts "malformed lookup/submit bodies containing the token" in D4's body group but asserts only on log
    events, so nothing planned would catch it. (Source-trace, not a run: I may not modify code. CR1 requires the
    executor's red-first test to confirm it; if that test is green on the pre-fix route, record so and drop the fix.)
- **No existing test** covers malformed-body response text on the completion routes
  (`grep -rn "content was malformed\|Unexpected end-of-input" backend/src/test/scala` -> no completion hits).
- **Tasks vs ACs**: AC1 -> 2.2/3.1/3.2/4.1/4.4; AC2 -> 4.2; AC3 -> 4.1/4.4/4.5; AC4 -> spec delta/D6. Covered.
- **No external contract change**: re-confirmed by the prior rounds' grep evidence and design Context; nothing in
  this round contradicts it. No escalation warranted.

### Verdict: REFUTE

### Change Requests

1. **D4 / task 4.2 (or 4.1) / spec delta: refusals of the new lookup route must not echo the token in the response
   body, including syntactically malformed JSON -- and the plan must test it.** Moving the token into a body opens
   a response-echo channel the GET did not have: Pekko's default `MalformedRequestContentRejection` text includes
   spray-json's full offending input line (trace above), so `POST /api/connectors/completion/lookup` with a
   truncated `{"token":"<tok>"` answers 400 with `<tok>` in the body, violating the living spec's existing
   "Rejections do not echo the presented token" scenario for the very route this change adds (the submit route has
   the same pre-existing exposure in the same route file). Required revision:
   (a) D4's body group asserts on RESPONSE bodies too: no response for any body-group request (malformed included,
       with at least one syntactically truncated JSON body and one non-JSON body containing the token) contains the
       token. Write it red-first against the new route.
   (b) Specify the fix shape: a completion-path-scoped `handleRejections` (or equivalent) in
       `ConnectorCompletionRoutes` that maps `MalformedRequestContentRejection` (and any other entity rejection) to a
       fixed `400` `ErrorResponse` that never interpolates the request content, applied to both the lookup and the
       submit path. State that it does not change `TopLevelErrorHandlers` globally (HEL-1861 territory).
   (c) Add the response-echo check to mutation coverage: e.g. M6 remove the scoped handler -> red on the response
       assertion. Update tasks 4.1/4.5 accordingly.
   (d) Add a scenario to the spec delta (or cite the existing "Rejections do not echo" scenario as re-verified for
       the lookup operation, malformed bodies included).

### Non-blocking notes

- Malformed-body responses on the completion routes are not token-state refusals, so their message need not match
  the byte-identical token-refusal body; a distinct fixed "malformed request" message is fine.
- Round-2 note still stands: under every-logger-at-ALL, Slick DEBUG logs bound parameters; lookups are by hash so
  this should stay green, but a red there is a real finding, not a reason to narrow capture.
