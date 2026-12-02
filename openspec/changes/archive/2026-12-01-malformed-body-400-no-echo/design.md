## Context

Enumeration done at Planning (read-only sweep of `backend/src/main/scala`, pekko-http 1.1.0 / spray-json 1.3.6 sources
jars), corrected by design-gate round 1. `B` = `backend/src/main/scala/com/helio`. Every path by which request-body
decode text reaches a response:

- **(a) Global rejection.** `entity(as[T])` (45 route files) → `MarshallingDirectives:48-58` turns a
  `ParsingException`/`DeserializationException` into `MalformedRequestContentRejection(e.getMessage, e)` and an
  `IllegalArgumentException` into `ValidationRejection(msg, Some(e))`. `TopLevelErrorHandlers.topLevelRejectionHandler`
  (`B/api/http/...:62`) is `RejectionHandler.default` re-wrapped verbatim: `"The request content was malformed:\n" +
  msg`. A `ParsingException` message quotes the whole offending input line; spray's built-in `"Expected String as
  JsString, but got <value>"` quotes the value. An `EntityStreamSizeException` cause is a 413 (unchanged).
- **(b) Route catch sites returning `e.getMessage` as a 400:** `SourcePreviewRoutes` (infer :61/:68, test :86/:93),
  `DataSourceRoutes.createStaticRoute` (:263-295), `SourceRoutes` (:43/:64), `ConnectorEntityRoutes` (PATCH :82,
  PUT credential :102 -- the API-key case). Each does `Try(json.convertTo[X])` after `entity(as[JsValue])`.
- **(c) `Left(d.getMessage)` helpers a service turns into `ServiceError.BadRequest`:** `PanelConfigCodec.safe`
  (:105-117), `PanelAppearance.applyPatchJson` (:93-101), `ProposalPanelSupport` (:94-97, plus the direct value echo
  `Left(s"controls must be an array, got $x")` at :99), `PatchSetApplyResolvers.decodeCreatePatch` (:265-270, any
  Throwable). `PanelService:341` `BadRequest(ex.getMessage)` is the single-panel PATCH path: its
  `IllegalArgumentException` carries `PanelConfigCodec.safe`'s output (`PanelPatchOps.scala:40`), so it is safe once
  `safe` is, and it stays unchanged (flattening it would lose sanitised detail). Batch update is already a fixed
  `"Batch update failed"` (`PanelBatchWrites:69-73`).
- **(d) Curated custom-format messages that interpolate input**, surfacing through (a), (b) or (c): 124
  `deserializationError`/`DeserializationException(` sites in 30 files, 74 interpolated: value echoes (`got $x`,
  `got '$op'`, `Unknown ... type: $other`) and input-key echoes (`Unrecognized ... attribute(s): ${unknown}`). No site
  passes a `fieldNames` argument; spray's `ProductFormats.fromField` fills `fieldNames` only from declared members.
  Eight more request-path sites throw `deserializationError(<variable>)`, each decided in D3a.
- **(f) Hand-rolled body decoders (in scope):** `UserPreferencesRoutes.scala:48` (`Unknown preference field: <keys>`)
  and `ProductEventRegistry.scala:89,96,124` via `ProductEventRoutes:32` (`unknown field(s): <keys>`, `unknown event
  '$name'`, `unknown property '$k'`), both `entity(as[JsValue])` decoded by hand, 400s. `UserPreferencesRoutes.validate`
  (:73) also calls `DashboardTabsPrefs.parse`, which echoes client keys at `B/api/protocols/auth/DashboardTabsPrefs.scala:27`
  (`Unknown dashboardTabs tab field: ...`) and `:43` (`Unknown dashboardTabs field: ...`).
- **(e) `RequestValidation`** (`B/api/http/RequestValidation.scala:79,88,95,104`) echoes body values in 400s:
  `Invalid imageFit value: '$fit'`, and the same for `dividerOrientation`, `chartType`, `density`.
- **Already safe (verified, unchanged):** `DraftPreviewRoutes.readBody` (fixed text), `OutputRoutes` insight refresh
  (fixed text), `PanelRoutes:166-167` multipart `values` parse (uncaught → generic `500`), `topLevelExceptionHandler`
  (fixed 500), `DashboardFolderRoutes`, `DataSourceConfigCodec.decodeRest`, pipeline step-config decode
  (`PipelineStepWriteChecks:56-60/159-162`, curated `Invalid '<kind>' config`), the multipart field-overrides parse
  (`DataSourceRoutes:383` → `DataSourceService.parseFieldOverrides:1480`, swallowed to empty). Non-object bodies hitting
  `json.asJsObject` outside the `Try` (`SourcePreviewRoutes:52/77`, `SourceRoutes:33`, `DataSourceRoutes:255`,
  `ConnectorEntityRoutes:67`) are a static-text 500 today and stay a 500. No response header carries body text.
- **Boundary.** In scope: failures raised by JSON parsing, by a `JsonReader`/`DeserializationException`, or by the
  unmarshaller, wherever caught; hand-rolled body decoders (f); and `RequestValidation` (e). Out of scope (semantic
  validation after a successful decode) and recorded as ONE follow-up class, not a list of instances: about 135
  `BadRequest(s"`/`Left(s"` lines in `B/services`/`B/api` quote input, e.g. `OutputConfigValidation:66` (unknown
  config key, REQUIRED by `collection-panel-type/spec.md:22`), `PipelineStepWriteChecks:48`, `PatchSetRefs:34-38`,
  `RefinementGrounding:53`, `DraftPreviewStepDecoder:29`, `ChartReferenceMarks:69`, `FormPanel:333`,
  `DataSource.scala:297`, cron text in `PipelineScheduleService:140`, pattern 422s.
  Also out of scope: query-param echoes (`AuditEventRoutes:33-37`, `OutputRowsQueryParsing:34+`) and
  `corsRejectionHandler`'s `Origin` (a 403).

Clients: the web client reads `ErrorResponse.message` verbatim through the shared
`frontend/src/services/extractErrorMessage.ts:17-24` (20 importers, e.g. `dashboardsSlice.ts:17`) and ~20 local copies
(e.g. `features/auth/state/authSlice.ts:84`); it shows a 400 message directly in `features/onboarding/state/firstRunErrors.ts:38-39` and
`features/sources/utils/parseSchemaUpdateError.ts:42-49`. helio-mcp `describeError` (`helio-mcp/src/httpClient.ts:370`)
forwards `"<status> <statusText>: <message>"` to the calling model. Neither parses the parser text, so a fixed
sentence plus a declared field path displays sensibly in both; no client change. No backend, frontend or e2e test
asserts spray/Pekko malformed text; some backend specs assert curated decode text (D4).

## Goals / Non-Goals

**Goals:** no in-scope decode response carries request-body text in body or headers; useful detail survives where it
is input-free; a new decode message is safe by default (fail-closed), not safe by audit.

**Non-Goals:** semantic-validation echoes (Boundary), log content (HEL-1861), any status change (the 500s, 413, 415
stay), the `ErrorResponse` shape, client changes.

## Decisions

**D1 -- One sanitiser, `BodyDecodeErrors.clientMessage(t: Throwable): String`** (new, `B/api/http/`):
- `JsonParser.ParsingException` → `"The request body is not valid JSON."`.
- spray's missing-member failure (a `DeserializationException` whose root cause is `NoSuchElementException`, raised
  by `ProductFormats.fromField`, `ProductFormats.scala:60-61`) → `"A required field is missing."` plus the suffix.
- curated decode error (D3: a `DeserializationException` whose cause chain contains `CuratedDecodeMarker`) → its own
  message, plus `" (field: a.b)"` from `fieldNames` when non-empty.
- other `DeserializationException` → `"The request body does not match the expected shape."` plus the same suffix.
- anything else (`NoSuchElementException`, `NumberFormatException`, ...) → the shape sentence without a field.
Curatedness rides on `cause`, not a subclass: spray's `ProductFormats.scala:62-63` re-throws a nested member's error as
a NEW plain `DeserializationException` keeping `msg` and `cause` and prepending the field name, so a subclass is lost
at every nesting level while the cause survives. Rejected: regex-stripping spray text (its formats are no contract).

**D2 -- Global handler: sanitise in place, never reorder.** A built handler tries its cases in order and the first
case matching any rejection in the list wins (pekko `RejectionHandler.scala:142-156`); default places Malformed (:202)
after Scheme/Method/AuthorizationFailed/MalformedFormField/Header/QueryParam and Validation last (:311). So no case is
put in front of `default`. `topLevelRejectionHandler` maps the rejection LIST, then hands it to the unchanged
`RejectionHandler.default.mapRejectionResponse(...)`: `MalformedRequestContentRejection(_, cause)` with a cause that is
not an `EntityStreamSizeException` → same rejection with message `clientMessage(cause)`; `ValidationRejection(_,
Some(c))` (only `MarshallingDirectives` mints one with a cause; no app code constructs `ValidationRejection`, grep)
→ same rejection with message `clientMessage(c)`. Everything else passes through. Precedence, `discardEntityBytes`,
the 413 path and every non-400 response are unchanged by construction. The client sees default's own prefix:
`"The request content was malformed:\nThe request body is not valid JSON."`.

**D3 -- Curated messages are opt-in.** New `curatedDecodeError(msg): Nothing` throwing
`DeserializationException(msg, CuratedDecodeMarker)` (a stackless marker Throwable) plus an `isCurated(t)` predicate D1
calls, in a domain-neutral package (e.g. `com.helio.domain.json`; `domain/panels` throws them). The kind
helper is the existing private `StepCodecUtil.scala:244` `jsonKindName`, promoted (no second copy); every reference
below to `jsonKindName(...)` is that helper. Every request-path `deserializationError`/`DeserializationException(` site is audited: static or declared-name
text → `curatedDecodeError` (detail kept); value echo → names only the JSON kind (`"must be a string, got a
number"`); input-key echo → the count only (`"Unrecognized form field attribute(s) (2)"`); `Unknown ... type: $other`
→ drop `$other`. A site left as plain `deserializationError` is safe anyway (D1 → shape sentence): a missed site loses
detail, never leaks. `PipelineProtocol`'s `obj.fields("roots")` becomes curated `"roots is required"`
and `obj.fields("name")` (`:380`) curated `"name is required"`
(pipeline-create-api only requires a 400; the comment there wrongly says `DeserializationException`).

**D3a -- The eight variable-argument sites.** `DividerPanel:65`, `ImagePanel:78`, `ChartAppearance:101` pass
RequestValidation's `err`: curated, safe after D4a, guard-allowlisted with that reason. `PanelProtocol:229`: rewrite
`PanelType.fromString`'s message (`model.scala:161`) to drop `'$other'` (keep the valid list), then curated and
allowlisted. `PanelConfigCodec:100`: rewrite `OutputControlSpec.validateList`/`duplicateIdCheck`
(`OutputPanel.scala:95-108`) to drop the control kind/id at all four echoes (`:99`, `:101`, `:103`, `:108`; e.g. `"unknown control
kind"`, `"duplicate control id"`), then
curated and allowlisted; this also fixes `ProposalPanelSupport:90/:95`, which return `duplicateIdCheck`'s `Left`
directly. `PanelConfigCodec:84`, `PipelineProposalProtocol:244`: constants → curated. `PatchSetProtocol:174`: the
branch runs only when `!recognizedKinds.contains(target.kind)` (:173), so `target.kind` is always client input: drop
`'${target.kind}'`, keep `must be one of ${PatchSetTargetKinds.AllList}` (allowlisted constant). `:167` (`got '$op'`)
→ `got ${jsonKindName(...)}` or no value. `:179` (`'$op'`) runs after the op is validated, so it holds a declared op:
allowlisted with that reason.

**D3b -- Guard (fail-closed).** A source-scan spec over `backend/src/main/scala`: every `curatedDecodeError(` argument
must be a plain string literal or an `s"..."` whose only interpolations are `${jsonKindName(...)}` or an
allowlisted declared-name constant; any other form (identifier, call, concatenation, other interpolation) fails unless
the call site is on an explicit allowlist in the spec with a one-line reason (initially the D3a pass-throughs). The
scan parses a call's argument across lines (`PipelineProposalProtocol:244`, `PatchSetProtocol:174` are multi-line).
It also fails on any reference to `CuratedDecodeMarker` outside the file that defines `curatedDecodeError`, so a
curated exception cannot be built around the guard.

**D4 -- Catch sites (b) and (c)** replace `e.getMessage`/`d.getMessage` with `BodyDecodeErrors.clientMessage(e)`,
keeping each site's status and prefix (`"edit N: patch does not match the expected shape (...)"` keeps its prefix).
`ProposalPanelSupport:99` becomes `"controls must be an array, got ${jsonKindName(x)}"`. Existing specs asserting curated
text (`FormPanelRoundTripSpec` ~161-272, `PanelControlsValidationSpec:52`, `FormSubmitEditorRoutesSpec:157`,
`PatchSetPreviewServiceSpec:589`, `FormPanelSpec`) keep passing where the text was input-free; an assertion that
required echoed input is updated and named in the PR.

**D4b -- Hand-rolled decoders (f)** drop client keys and names: `"Unknown preference field(s) (2)"`, `"unknown
field(s) (1)"`, `"unknown event"`, `"unknown property"`, `"Unknown dashboardTabs tab field(s) (1)"`, `"Unknown
dashboardTabs field(s) (1)"` (counts only). Their existing specs are updated where they
asserted the echoed name.

**D4a -- RequestValidation (e)** drops the quoted value and keeps the valid-value list (`"Invalid imageFit value.
Valid values: contain, cover, fill"`, likewise for the other three).

**D5 -- HEL-1010's scoped handler is kept, not folded.** Its Malformed case is now redundant with D2, but it also maps
`UnsupportedRequestContentTypeRejection` (globally a 415) and `RequestEntityExpected` to its 400 on the completion
paths. Folding would turn every route's 415 into a 400 or the completion routes' 400 into a 415 -- both forbidden.
Left byte-identical, text `"The request body is malformed."` unchanged.

**D6 -- Proof.** `MalformedBodyNoEchoSpec` over the real `ApiRoutes` tree (embedded Postgres, harness shape of
`CompletionTokenNoLogSinkSpec`). A distinct marker per request, sent truncated AND (where a decoder runs) wrongly typed
with the marker as the value; asserts the marker in no body and no header, and records each status. One route per
mechanism: session `entity(as[T])` (`POST /api/dashboards`); anonymous (`POST /api/auth/login`, password marker); PAT
bearer (`POST /api/dashboards`); optional-auth completion; (b) (`POST /api/sources/infer`, `PUT` connector credential,
`POST` static data source); (c) (`POST /api/panels` form config wrong type, `PATCH /api/panels/:id` appearance,
patch-set preview create-panel, proposal validate/apply with a marker `controls`); (e) `chartType` marker on a panel
write; a curated error nested under a derived `jsonFormatN` field (detail + field path kept end to end); multipart
`values` (`POST /api/panels/:id/submit`); `entity(as[String])` (insight refresh); NDJSON (`draft-preview`); a
`ValidationRejection` path if reachable (a `BigDecimal`/`BigInt` field given a string), else a unit test; (f)
`PATCH /api/users/me/preferences` with a top-level marker key AND a nested `{"dashboardTabs":{"<marker>":1}}`
key (plus a nested tab-field marker), and `POST /api/events` with a marker event name. Handler unit
spec: parse → fixed; shape → fixed + declared field; missing member → "A required field is missing." + field; curated
→ kept, also when re-wrapped by `ProductFormats`; 413
cause, 415, 405, 404 unchanged; mixed lists Method+Malformed → 405, AuthorizationFailed+Malformed → 403,
AuthenticationFailed+Validation → 401, unchanged.
Red: both specs run on unmodified main code first; output committed as `.txt` before any implementation. Mutations,
each must turn a spec red: M1 D2 returns the raw message; M2 `ConnectorEntityRoutes` PUT restores `e.getMessage`; M3
`PanelConfigCodec.safe` restores `d.getMessage`; M4 one D3 rewrite restores `got $x`; M5 Validation branch raw; M6 a
stage handling Malformed/Validation AHEAD of `default` (mixed-list cases red); M7/M8/M9 `PanelAppearance`,
`ProposalPanelSupport` (:96, :99), `PatchSetApplyResolvers` raw; M10 one `RequestValidation` echo restored; M11 the
cause-marker check removed (nested-curated case red); M12 a `'$op'` interpolation added to a `curatedDecodeError`
(guard red); M13 a non-literal `curatedDecodeError(someVar)` off the allowlist (guard red); M14 the
`PanelType.fromString` echo restored; M15 one (f) decoder restores its key echo; M15b one `DashboardTabsPrefs` echo restored; M16 a direct
`DeserializationException(s"...$x", CuratedDecodeMarker)` outside the helper file (guard red).

## Risks / Trade-offs

- [D3 audit misses an echo inside a curated message] → one curated path per channel in the marker spec; skeptic review
  of the conversions; the D3b guard rejects every non-allowlisted argument form.
- [Lost detail where a message becomes the shape sentence] → declared field path kept.
- [A future route writes `ErrorResponse(e.getMessage)` and bypasses D1] → not guarded here; follow-up candidate.
- [HEL-547 touches `SourceRoutes`/`SourcePreviewRoutes`/`DataSourceRoutes`] → edit only the `e.getMessage` lines.

## Planner Notes

- Self-approved: no new dependency, no API shape change, no migration; only 400 message text changes.
- Driver constraints C1-C14 are lane rules restated to every sub-agent, not run CONSTRAINTS.
