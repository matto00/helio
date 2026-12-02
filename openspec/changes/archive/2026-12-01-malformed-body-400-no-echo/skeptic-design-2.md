## Skeptic Report — design gate (round 2, skeptic-design-2.md)

Reviewed at HEAD a9973993783fb5f2ff937fb2cd88baf3ad5834e7 (change dir untracked). Artifacts: ticket.md, proposal.md,
design.md, tasks.md, specs/error-response-safety/spec.md. `B` = `backend/src/main/scala/com/helio`. Library sources were
extracted fresh from the coursier jars into `/home/matt/Development/helio/.concertino/scratch/HEL-1924/skeptic-r2/`
(pekko-http 1.1.0, pekko-http-spray-json 1.1.0, spray-json 1.3.6).

### What I verified (with evidence)

- Spawn-cwd guard: `READY ambient=/home/matt/Development/helio branch=bug/malformed-json-400-no-echo/HEL-1924`.
- **Round-1 CRs.** CR1 (D2 precedence): fixed. D2 now maps the rejection list and passes it to the unchanged default.
  This is feasible: `handleRejections` (`ExecutionDirectives.scala:54-69`) only calls `handler(rejections)`; a plain
  `RejectionHandler` wrapping `default.mapRejectionResponse(...)` keeps default's case order (`RejectionHandler.scala:142-156`),
  `rejectRequestEntityAndComplete`'s `discardEntityBytes` (`:164-171`) and the 413 branch (`:202-208`). The mixed-list
  unit cases and M6 are in D6. CR2 (RequestValidation): in scope as (e); `RequestValidation.scala:79,88,95,104` confirmed,
  and no test or client asserts those strings (grep over backend/src, frontend/src, e2e, helio-mcp/src: zero hits). CR3
  (spec scope): reworded to "status unchanged" with an explicit boundary. CR4(a): the cause-marker approach works:
  `ProductFormats.scala:58-62` re-throws `deserializationError(msg, cause, fieldName :: fieldNames)`, so `cause` survives.
  CR4(b): `PanelService.scala:341` is correctly described now (`PanelPatchOps.scala:40` wraps `applyConfigPatch`'s Left).
  CR5: `ProposalPanelSupport.scala:99` is in (c) and D4. The guard was only partly strengthened (see CR 1 below).
- **(a)** `TopLevelErrorHandlers.scala:62-67` re-wraps default's text verbatim. `MarshallingDirectives.scala:48-58`
  mapping is as described. Only `ApiRoutes.routes` is bound (`HttpServer.scala:12`, `Main.scala:333`), and the handler
  wraps the whole tree (`ApiRoutes.scala:916-919`).
- **ParsingException** is spray's `JsonParser.ParsingException(summary, detail)` (`JsonParser.scala:33-34`). The
  spray-support unmarshaller parses with `JsonParser(parserInput)` (`SprayJsonSupport.scala:54`).
- **(b)** `getMessage` into a response in `B/api/routes`: exactly SourcePreviewRoutes 61/68/86/93, SourceRoutes 43/64,
  DataSourceRoutes 263/271/279/287/295 and ConnectorEntityRoutes 82/102, plus `AuditEventRoutes:37` (query parameter,
  out of scope) and `OAuthRoutes:185` (not a body). Complete.
- **(c)** `PanelConfigCodec.safe` (105-117), `PanelAppearance.applyPatchJson` (it is in `B/domain/model/`, lines 93-100),
  `ProposalPanelSupport` 96/99 and `PatchSetApplyResolvers:265-270` all confirmed. The only other
  `DeserializationException` catch sites are `AssistantToolExecutor:347` (its message goes to the model, not an HTTP
  response) and `DataSourceConfigCodec:67/87` (fixed text).
- **Already-safe list.** `DraftPreviewRoutes:120-131` uses fixed text, and `DraftPreviewRequestDecoder` messages name
  declared keys only. `OutputRoutes:296` returns "Body must be JSON". `PanelRoutes:166-167` is uncaught, so it becomes a
  500 from `topLevelExceptionHandler:43-47`. Pipeline step decode uses `Invalid '<kind>' config`, and `<kind>` is
  checked against `PipelineStepKind.All` first (`PipelineStepWriteChecks:46-49`).
- **ValidationRejection minting.** No app code constructs one. Pekko also mints `ValidationRejection(_, Some(e))` in
  `Directive.as` (`Directive.scala:80`), but the app never uses `.as(` on a directive. The claim is slightly
  overstated and the effect is nil.
- **Clients.** `extractErrorMessage.ts:17-24`, `firstRunErrors.ts:38-39`, `parseSchemaUpdateError.ts:42-49` and
  helio-mcp `httpClient.ts:370 describeError` were checked. The record is accurate.
- **Existing assertions on spray/pekko text:** the only hit is `InProcessPipelineEngineSpec`, which tests "key not
  found" in an engine message, not an HTTP response. The design's "no test asserts the malformed text" holds.
- **D5** (`ConnectorCompletionRoutes.scala:41-48, 81`): the keep-not-fold reasoning is correct.

### Verdict: REFUTE

The core design is now sound: one sanitiser, D2 keeps default precedence, curatedness rides on `cause`, and HEL-1010's
handler is kept. Three narrow defects remain. The guard that makes the opt-in fail-closed has a hole that the design's
own conversions will use. The D3 enumeration misses the variable-argument sites whose upstream text echoes input. And
one spec scenario contradicts D1.

### Change Requests

1. **The curated guard and the D3 audit do not cover non-literal `curatedDecodeError` arguments.** The guard (Risks,
   M12) only inspects `curatedDecodeError(s"...")` interpolations. A call with an identifier, a method result or a `+`
   concatenation passes unseen. The design will make exactly such calls: today eight request-path sites throw
   `deserializationError(<variable>)`, and the "74 interpolated" count leaves all eight out:
   - `DividerPanel.scala:65`, `ImagePanel.scala:78`, `ChartAppearance.scala:101`: `err` from RequestValidation. These
     are safe only after D4a.
   - `PanelProtocol.scala:229`: `PanelType.fromString`'s `Left(s"Unknown panel type: '$other'...")` (`model.scala:161`),
     a value echo.
   - `PanelConfigCodec.scala:100`: `OutputControlSpec.validateList`, which yields `unknown control kind: '${c.kind}'`,
     `(control '${c.id}')` and `duplicate control id: '$id'` (`OutputPanel.scala:95-108`), all value echoes.
   - `PanelConfigCodec.scala:84`, `PipelineProposalProtocol.scala:244`, `PatchSetProtocol.scala:174`: a constant or a
     multi-line literal. Check `:174`, whose literal interpolates `'${target.kind}'`.

   Converting `PanelConfigCodec:100` or `PanelProtocol:229` to `curatedDecodeError(...)` to "keep detail" would leak a
   marker, and neither the guard nor the planned D6 routes would catch it. Required changes:
   - (a) Specify the guard so that a `curatedDecodeError` argument must be a plain string literal, or an `s"..."`
     whose only interpolations are allowlisted (`jsonKind(...)` or a declared-name constant). Any other argument form
     (identifier, call, concatenation) fails, unless the call site is on an explicit, reasoned allowlist (for example
     the three RequestValidation pass-throughs after D4a). Extend M12 to include a non-literal-argument mutation.
   - (b) List the eight variable-argument sites in D3/(d) with a decision for each. For the `PanelType.fromString` and
     `validateList`/`duplicateIdCheck` sources, either rewrite the upstream message to be input-free or leave the site
     a plain `deserializationError` (shape sentence).

2. **The spec scenario "Curated decode detail is kept" contradicts D1.** Its example is "a required member that is
   missing". That failure is spray's own `"Object is missing required member 'x'"`, raised by `ProductFormats.fromField`
   with cause `NoSuchElementException` (`ProductFormats.scala:56-57`). It carries no `CuratedDecodeMarker`, so D1 turns
   it into `"The request body does not match the expected shape. (field: x)"`, and the scenario's "keeps that curated
   detail" fails as written. Fix one side:
   - change the scenario's example to a hand-curated message (for example `roots is required`), or
   - add a D1 branch: a cause chain whose root is `NoSuchElementException` becomes "A required field is missing
     (field: a.b)". This is input-free: the text is fixed and the path comes from declared `fieldNames`.

   Add the chosen behaviour to the D6 handler unit cases.

3. **Hand-rolled JSON body decoders are neither enumerated nor recorded.** The ticket requires planning to enumerate
   every path where a body-parse failure surfaces. Two `entity(as[JsValue])` routes decode the body by hand and echo
   input in 400s, but the design does not mention them:
   - `UserPreferencesRoutes.scala:48`: `Unknown preference field: <client keys>`.
   - `ProductEventRegistry.scala:89,96,124` via `ProductEventRoutes:32`: `unknown field(s): <keys>`,
     `unknown event '$name'`, `unknown property '$k'`.

   D3 treats this same class as in scope when spray-json raises it (`Unrecognized ... attribute(s): ${unknown}`
   becomes a count). Either bring these two decoders in scope, or classify hand-rolled decoders explicitly under the
   Boundary as out of scope and add both to the follow-up list. A truncated body on these routes is already covered by
   (a). The same Boundary note should also say that the follow-up list is a sample of a larger class. A grep for
   `BadRequest(s"`/`Left(s"` with a quoted or `got` interpolation in `B/services` and `B/api` finds about 135 lines, for
   example `PipelineStepWriteChecks:48` (`Invalid step type '${req.type}'`), `PatchSetRefs:34-38` and
   `RefinementGrounding:53`. Triage should receive the class, not five instances.

### Non-blocking notes

- `StepCodecUtil.scala:244` already has a private `jsonKindName(v: JsValue)`. Promote or reuse it rather than adding a
  second `jsonKind`.
- D3 describes `CuratedDecodeMarker` as "private" in `com.helio.domain.json`, but D1 in `api/http` must match on it.
  Make it package-private to `com.helio` or expose an `isCurated(t)` predicate next to it.
- `DataSourceRoutes:383` -> `DataSourceService.parseFieldOverrides:1480` is another multipart JSON parse. It is
  swallowed (`Try(...).toOption.getOrElse(Vector.empty)`), so it is safe, but it belongs in the "already safe" list for
  completeness.
- `extractErrorMessage.ts` says it is "not yet adopted by any call site". The real readers are the local copies, so
  cite one of those as the representative.
- `DraftPreviewStepDecoder:29` echoes a client-supplied step id (64 characters at most) in a 400. It is semantic
  validation; add it to the follow-up class.
