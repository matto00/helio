## Skeptic Report — design gate (round 1, skeptic-design-1.md)

Reviewed at HEAD a9973993783fb5f2ff937fb2cd88baf3ad5834e7 (change dir untracked). Artifacts: ticket.md, proposal.md,
design.md, tasks.md, specs/error-response-safety/spec.md. Paths below: `B` = `backend/src/main/scala/com/helio`.

### What I verified (with evidence)

- Spawn-cwd guard: `READY ambient=/home/matt/Development/helio branch=bug/malformed-json-400-no-echo/HEL-1924`.
- **(a) global handler**: `B/api/http/TopLevelErrorHandlers.scala:62-66` is `RejectionHandler.default.mapRejectionResponse`
  re-wrapping the plain-text body verbatim. Confirmed.
- **pekko-http 1.1.0 sources** (coursier sources jar, extracted to scratch): `MarshallingDirectives.scala:48-58`:
  `IllegalArgumentException` -> `ValidationRejection(msg, Some(x))`, `ExceptionWithErrorInfo` / other -> 
  `MalformedRequestContentRejection`. `RejectionHandler.scala:142-156`: a built handler tries its cases IN ORDER and the
  first case matching ANY rejection in the list wins. `RejectionHandler.scala:49-53`: `withFallback` concatenates
  `a.cases ++ b.cases`. Default order (`:175-311`): Scheme, Method, AuthorizationFailed, MalformedFormField,
  MalformedHeader, MalformedQueryParam, **MalformedRequestContent (:202)**, MissingCookie ... AuthenticationFailed,
  UnsupportedRequestContentType ..., **ValidationRejection last (:311)**.
- **spray-json 1.3.6 sources**: `package.scala:40` `DeserializationException` is a case class;
  `ProductFormats.scala:62-63` catches `DeserializationException(msg, cause, fieldNames)` from a member's reader and
  re-throws a NEW plain `DeserializationException(msg, cause, fieldName :: fieldNames)`.
- **(b) catch sites**: all line numbers confirmed by grep: `SourceRoutes:43/64`, `DataSourceRoutes:263/271/279/287/295`,
  `ConnectorEntityRoutes:82/102`, `SourcePreviewRoutes:61/68/86/93`. No other `ErrorResponse(e.getMessage)` in `B/api`.
  `ConnectorEntityRoutes:67-72` echoes only `presentForbidden` (intersection with a declared set) — safe.
- **(c) sites**: `PanelConfigCodec.safe:105-117`, `PanelAppearance.applyPatchJson:93-101`, `ProposalPanelSupport:96`,
  `PatchSetApplyResolvers:265-270` confirmed. `PanelService:341` is mis-attributed (see CR 4).
- **(d)**: 124 `deserializationError`/`DeserializationException(` sites in 30 files — count confirmed; 74 are
  interpolated (`got $x`, `Unrecognized ... ${unknown}`, `Unknown ... type: $other`).
- **Already-safe list**: `DraftPreviewRoutes:120` (fixed text), `OutputRoutes:296` ("Body must be JSON") and the
  multipart `values` parse `PanelRoutes:166-167` (uncaught -> 500 via `topLevelExceptionHandler`) confirmed.
  `DataSourceConfigCodec.decodeRest` returns fixed text — safe. Pipeline step config decode failures
  (`PipelineStepWriteChecks:56-60/159-162`, `PatchSetPreviewStepProjection:31-33`) return curated
  `Invalid '<kind>' config`, detail logged — safe. **`RequestValidation` is NOT static** (CR 2).
- **D5**: `ConnectorCompletionRoutes:41-46` maps Malformed | UnsupportedRequestContentType | RequestEntityExpected to
  400 with `MalformedBodyMessage` (`:81`). Folding would change 415s on other routes or the completion routes' 400 —
  the keep-not-fold reasoning is correct.
- **Clients**: `frontend/src/services/extractErrorMessage.ts:17-24` reads `error`/`message` verbatim;
  `firstRunErrors.ts:38-39` and `parseSchemaUpdateError.ts:42-49` display a 400 message; helio-mcp
  `httpClient.ts:370 describeError`. Recording is accurate; a fixed sentence displays sensibly.
- **Spec conflicts searched**: `openspec/specs/collection-panel-type/spec.md:13,22` requires a 400 "naming the
  unknown key" (implemented in `B/services/pipelines/OutputConfigValidation.scala:66`).

### Verdict: REFUTE

The core design (one sanitiser, global stage, keep HEL-1010's handler) is right, but five defects would ship an
unprovable or partly false claim: D2 as specified changes non-400 responses, the "already safe" list is wrong about
`RequestValidation`, the spec delta's scope contradicts both the design and an existing spec, D3's "detail kept"
mechanism is defeated by spray's own re-wrap, and one direct value echo is missed.

### Change Requests

1. **D2 placement changes non-400 responses (byte-identical claim is false as specified).** A `newBuilder()` stage placed
   "before" `default` puts its Malformed and Validation cases ahead of every default case (pekko `RejectionHandler.scala:49-53,
   142-156`). Today Malformed loses to Scheme/Method/AuthorizationFailed/MalformedFormField/Header/QueryParam, and
   ValidationRejection loses to everything (`:311`, last). After D2 a mixed rejection list (e.g. `[MethodRejection,
   MalformedRequestContentRejection]`, or `[AuthenticationFailedRejection, ValidationRejection]` from route alternatives)
   flips a 405/401/403 to a 400. Revise D2 so precedence is preserved: e.g. rewrite the message in place with a
   `mapRejections` wrapper (Malformed/Validation with a cause -> same rejection, sanitised `message`) feeding the unchanged
   default handler, or rebuild the handler with the sanitised cases at the default's own positions. Add to D6/task 1.2
   handler-unit cases for multi-rejection lists (Method+Malformed -> 405 unchanged; AuthorizationFailed+Malformed -> 403
   unchanged; AuthenticationFailed+Validation -> 401 unchanged) and a mutation that moves the stage first and turns them red.
   Also keep `default`'s `request.discardEntityBytes()` behaviour on the new path.

2. **`RequestValidation` is listed as "static messages" — false.** `B/api/http/RequestValidation.scala:79,88,95,104`
   echo request-body values: `Invalid imageFit value: '$fit'`, `dividerOrientation '$o'`, `chartType '$t'`,
   `density '$d'`. The ticket explicitly required RequestValidation to be enumerated. Correct the Context and either put
   these in scope (they are 400s that quote input — a chartType string carrying a secret is echoed) or name them as an
   explicit out-of-scope class under CR 3's boundary with a follow-up note.

3. **The spec delta's scope contradicts the design and an existing spec.** (a) The requirement says the system "SHALL
   answer `400`" for a body that cannot be parsed or decoded "regardless of how the route reads the body (... a JSON string
   carried inside a multipart form field, or a body the route parses itself)". The design keeps the multipart `values`
   parse as a 500 (`PanelRoutes:166-167`), and non-object bodies on `SourcePreviewRoutes:52/77`, `SourceRoutes:33`,
   `DataSourceRoutes:255`, `ConnectorEntityRoutes:67` (`json.asJsObject` outside the `Try`) are 500s today; the ticket
   forbids changing them. Reword the requirement as "SHALL NOT contain request-body text; a response that is a `400`
   today stays a `400`" (or equivalent), not "SHALL answer 400". (b) "parses but cannot be decoded ... (... an
   unrecognised value) ... no key the client supplied" has no boundary against semantic validation, which the design does
   not touch: `OutputConfigValidation` names the unknown key (and `collection-panel-type/spec.md:22` REQUIRES it),
   `RequestValidation` (CR 2), cron `PipelineScheduleService:140`, regex patterns in 422s. Define the boundary precisely
   (e.g. failures raised by JSON parsing or by a `JsonReader` / `DeserializationException` / unmarshaller), state that
   validation-layer messages are out of scope, and list the known validation echoes as follow-ups — or bring them in scope
   and amend `collection-panel-type`.

4. **D3 "curated detail kept" is defeated by spray's re-wrap; and the `PanelService:341` site is mis-described.**
   (a) `ProductFormats.scala:62-63` re-throws a plain `DeserializationException` whenever a member reader of any
   `jsonFormatN` case class throws, so a `CuratedDecodeError` nested in a derived request type arrives at D1 as a plain
   exception and becomes the shape sentence (e.g. `PanelProtocol:223` PanelId inside a derived request). Fail-closed
   still holds, but AC 3 ("useful detail kept") silently fails for every nested curated site and a top-level unit test
   would not notice. Revise D1/D3 so curatedness survives the re-wrap — the re-wrap preserves `cause`, so mark curated
   errors via a marker `cause` and have D1 test the cause chain (it can then also append the declared `fieldNames`) — and
   add an integration case where a curated error is nested under a derived product field. (b) `PanelService:341`
   handles the single-panel PATCH via `PanelPatchOps.scala:40` (`IllegalArgumentException(err)` with `err` from
   `PanelConfigCodec.applyConfigPatch` -> `safe`), not the batch update (`PanelBatchWrites:69-73` is already a fixed
   "Batch update failed"; `PanelMutationRepository:122/134` is its throw site). Applying `clientMessage` to that
   `IllegalArgumentException` would flatten every already-sanitised codec message to the generic sentence (D1's "anything
   else" branch). Specify that `:341` stays as is (its input is the sanitised `safe` output) or how it keeps the detail.

5. **Missed direct value echo.** `B/services/proposals/ProposalPanelSupport.scala:99`
   `Left(s"controls must be an array, got $x")` echoes the whole JsValue and is not a `deserializationError` site, so
   neither D3's audit nor the task 2.8 guard (`curatedDecodeError(s"...got $`) covers it. Add it to (c) and to D6
   coverage. Strengthen the 2.8 guard so it is actually fail-closed for the opt-in: reject any interpolation inside
   `curatedDecodeError(s"...")` other than an allowlisted helper (`jsonKind(...)`) or declared-name constant, rather than
   only the `got $` shape (`'$op'`, `$other`, `${unknown...}` would pass the current guard).

### Non-blocking notes

- Mutation set M1-M5 has no mutation for `PanelAppearance`, `ProposalPanelSupport` or `PatchSetApplyResolvers`; the
  marker spec covers them by route, which is acceptable, but one mutation per (c) file is cheap.
- A future route that writes `ErrorResponse(e.getMessage)` bypasses D1 entirely; a source-scan guard against
  `ErrorResponse(<ident>.getMessage)` / `BadRequest(<ident>.getMessage)` in `B/api` and `B/services` would make the
  catch-site class fail-closed too.
- `BigDecimal`/`BigInt` formats accept `JsString` (`BasicFormats.scala:82,94`) -> `NumberFormatException` ->
  `ValidationRejection`; that is the natural reachable ValidationRejection probe for D6 if any request type has such a
  field, else the unit test is right.
- The scoped completion handler also maps a 413-cause Malformed to 400 today; D5 keeps that byte-identical, fine.
