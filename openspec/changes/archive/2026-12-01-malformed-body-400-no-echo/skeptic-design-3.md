## Skeptic Report — design gate (round 3, skeptic-design-3.md)

Reviewed at HEAD a9973993783fb5f2ff937fb2cd88baf3ad5834e7 (change dir untracked). Artifacts: ticket.md, proposal.md,
design.md, tasks.md, specs/error-response-safety/spec.md. `B` = `backend/src/main/scala/com/helio`. Library sources
were re-extracted fresh from the coursier jars into
`/home/matt/Development/helio/.concertino/scratch/HEL-1924/skeptic-r3/` (spray-json_2.13 1.3.6, pekko-http_2.13 1.1.0).
I did not reuse the round-2 extraction.

### What I verified (with evidence)

- Spawn-cwd guard: `READY ambient=/home/matt/Development/helio branch=bug/malformed-json-400-no-echo/HEL-1924`.
- **Round-2 CRs.**
  - CR1 is addressed: D3a covers the eight variable-argument sites, and D3b makes the guard reject any argument form
    that is not allowlisted. I checked each of the eight sites against the code. `DividerPanel:65`, `ImagePanel:78`
    and `ChartAppearance:101` pass `err`. `PanelProtocol:229` uses `PanelType.fromString`, which echoes `'$other'` at
    `model.scala:161`. `PanelConfigCodec:100` is `validateList`, and `PanelConfigCodec:84` is a constant. The
    `PipelineProposalProtocol:244` literal is correct. `PatchSetProtocol:174` interpolates `target.kind`.
  - CR2 is addressed: D1 has a missing-member branch, the spec has a scenario for it, and the D6 handler cases
    include it. The spray code (`ProductFormats.scala:58-64`) catches `NoSuchElementException` and calls
    `deserializationError(msg, e, fieldName :: Nil)`. It re-throws nested errors at :62-63 and keeps the cause. So the
    root cause survives every nesting level. The design cites :56-57; the actual lines are :60-61. That is cosmetic.
  - CR3 is addressed in part: (f) and D4b add `UserPreferencesRoutes:48` and `ProductEventRegistry`, and the Boundary
    now treats the semantic echoes as one class. One site is still missing; see CR 1 below.
- **D2 feasibility.**
  - `RejectionHandler.mapRejectionResponse` (`RejectionHandler.scala:32-43`) only works on a `BuiltRejectionHandler`,
    and `default` is one. A wrapper that maps the list and then delegates is a plain `RejectionHandler`, and nothing
    calls `mapRejectionResponse`, `withFallback` or `seal` on it. The only binding is `ApiRoutes.scala:919`, and no
    test references it.
  - `handleRejections` (`ExecutionDirectives.scala:54-72`) applies the transformations and then calls `handler(...)`.
  - Default's Malformed case (:202-208) keeps the 413 for `EntityStreamSizeException`, and Validation is the last
    case (:311). The precedence argument holds.
- **Mechanism.** `MarshallingDirectives.scala:47-58` maps four cases:
  - `IllegalArgumentException` becomes `ValidationRejection(msg, Some(x))`. This includes `NumberFormatException`
    from a reader calling `.toInt`, which D2 now sanitises.
  - `ExceptionWithErrorInfo` becomes Malformed with `info.format`.
  - Anything else becomes Malformed with `getMessage`.
  - D2 sanitises every non-413 Malformed cause, so all of these are covered.

  `ParsingException` (`JsonParser.scala:33-34`) and `DeserializationException(msg, cause, fieldNames)`
  (`package.scala:40`) match the design. No app code constructs a `MalformedRequestContentRejection`,
  `ValidationRejection` or `reject(`; I grepped `B` and found zero hits outside the completion handler.
- **(b) catch sites.** `grep getMessage api/routes` gives exactly the listed lines: SourcePreviewRoutes 61/68/86/93,
  SourceRoutes 43/64, DataSourceRoutes 263-295 and ConnectorEntityRoutes 82/102. It also finds the out-of-scope
  `AuditEventRoutes:37` (a query parameter) and `OAuthRoutes:185`. The `ConnectorEntityRoutes` PATCH
  `presentForbidden` keys are an intersection with a declared set, so they are safe.
- **(c) sites.** I confirmed these sites against the code: `PanelConfigCodec.safe` (105-117),
  `PanelAppearance.applyPatchJson` (93-101), `ProposalPanelSupport` :96 and :99, and
  `PatchSetApplyResolvers:265-270` (`ex.getMessage` inside an `edit N:` prefix).
- **Hand-rolled body decoders.** Every `entity(as[JsValue|String])` route was enumerated. There are 11 hits:
  - SourcePreview, Source, DataSource and ConnectorEntity are (b).
  - DashboardFolder uses fixed text, and OutputRoutes:182 says "Body must be JSON".
  - ProductEvent and UserPreferences are (f).
  - UserPreferences also calls `DashboardTabsPrefs.parse`, which (f) misses (CR 1).
- **PipelineProtocol roots.** `obj.fields("roots")` (`PipelineProtocol.scala:381`) throws a bare
  `NoSuchElementException`, not a `DeserializationException` as the code comment at :366 claims. So without D3 it
  would get D1's shape sentence. The D3 rewrite to curated `roots is required` is right. `pipeline-create-api/spec.md:26-28`
  only requires a `400`.
- **Pipeline step decode.** It is already safe: `PipelineStepWriteChecks:56-60` and `:159-162` give
  `Invalid '<kind>' config`, and the kind has already been checked against `PipelineStepKind.All`.
- **Test and spec fallout for D4a/D4b.**
  - No backend test, frontend test, e2e test or openspec spec asserts the four RequestValidation strings or
    `Unknown preference field`.
  - The product-event strings appear in `ProductEventRegistrySpec` and `ProductEventRoutesSpec`. D4b already says to
    update those.
  - `frontend/src/features/telemetry/track.test.ts:201-212` mocks its own server message, so it is unaffected.
  - `product-telemetry/spec.md:9-21` and `user-ui-preferences/spec.md:20` require only a `400`, not the echoed name.
- **SchemaField `require` echo** (`SchemaField.scala:28-32`). No request JSON format decodes `SchemaField` (grep over
  `api/protocols`), so it is not reachable through `entity`. Even if it were, D2's Validation branch would sanitise it.

### Verdict: REFUTE

The design is close. D1, D2, D3/D3a/D3b, D4, D5 and D6 hold up against the library and the code. One in-scope echo on
a route the design explicitly fixes is missing. That would make the new requirement false as shipped. Two small
points in the guard and the D3a wording would also let a leak through. All three are cheap to fix in the artifacts.

### Change Requests

1. **(f)/D4b miss `DashboardTabsPrefs`, which is part of the same hand-rolled decoder.**
   `UserPreferencesRoutes.validate` (`B/api/routes/auth/UserPreferencesRoutes.scala:73`) calls
   `DashboardTabsPrefs.parse`. That parser echoes the client's keys at:
   - `B/api/protocols/auth/DashboardTabsPrefs.scala:27`: `Unknown dashboardTabs tab field: ${unknown...}`
   - `B/api/protocols/auth/DashboardTabsPrefs.scala:43`: `Unknown dashboardTabs field: ${unknown...}`

   After the planned change, `PATCH /api/users/me/preferences` with `{"dashboardTabs":{"<marker>":1}}` still returns
   the marker in a `400`. That violates the new requirement ("no key the client supplied ... a body the route parses
   itself"), and D6 would not catch it because its marker key is top-level only.
   - Add both lines to (f) and D4b, as counts only, consistent with `Unknown preference field(s) (N)`.
   - Add a nested-key marker case for the same route to D6.
   - Extend M15, or add a mutation, so that restoring one `DashboardTabsPrefs` echo turns the spec red.

2. **The D3b guard can be bypassed by constructing the curated exception directly.** The guard inspects only
   `curatedDecodeError(` arguments. Curatedness is decided by `CuratedDecodeMarker` in the cause chain (D1/D3). So
   `throw DeserializationException(s"...$x", CuratedDecodeMarker)`, or any other use of the marker as a cause, would
   be treated as curated, and nothing would scan it. Specify that the guard also fails on any reference to
   `CuratedDecodeMarker` (or to the constructor that takes it) outside the file that defines `curatedDecodeError`.
   Add a mutation for this, for example M16: a direct `DeserializationException(..., CuratedDecodeMarker)` with an
   interpolation turns the guard red. Also say that the scan must handle a call whose argument spans several lines,
   because `PipelineProposalProtocol:244` and `PatchSetProtocol:174` are already multi-line.

3. **The `PatchSetProtocol:174` decision in D3a can be made now, and the deferred version invites a leak.** That
   branch runs only when `!recognizedKinds.contains(target.kind)` (`B/api/protocols/patchsets/PatchSetProtocol.scala:173`).
   So `target.kind` there is never server-declared: it is always client input. Replace "curated only if `target.kind`
   is server-declared, else drop it; the executor records which" with a fixed decision: drop `'${target.kind}'` and
   keep the `must be one of ${PatchSetTargetKinds.AllList}` list. The adjacent `:167` (`got '$op'`) is already covered
   by D3's value-echo rule. `:179` (`'$op'`) is post-check, so it holds a declared op. Under D3b it needs an allowlist
   entry or must stay plain. Say which.

### Non-blocking notes

- Naming: D3 says to promote `StepCodecUtil.jsonKindName`, but D3b and D4 use `jsonKind(...)`. Use one name in both,
  so the guard's allowlisted interpolation matches the real helper.
- D3a sends `PanelConfigCodec:100` to the shape sentence. That loses the useful "duplicate control id" detail on panel
  PATCH. Rewriting `OutputControlSpec.validateList`/`duplicateIdCheck` (`OutputPanel.scala:95-108`) to be input-free
  would keep the detail. It would also fix `ProposalPanelSupport:90/:95`, which return `duplicateIdCheck`'s `Left`
  directly and today echo a client control id as a semantic `400`. If that is not done, add those two lines to the
  follow-up class.
- Spec "Truncated JSON carrying a secret" says the response "is a `400`" on any route. Where the route is also the
  target of a co-occurring Method/Authorization rejection, default precedence can yield 405 or 403. The last scenario
  already says those are unchanged. Consider "is the route's existing status (normally `400`)" to avoid an apparent
  contradiction.
- Line cite: the missing-member catch is `ProductFormats.scala:60-61`, not :56-57.
- More echoes in the same out-of-scope semantic class, for the triage list: `ChartReferenceMarks:69` (unknown keys),
  `FormPanel:333` (duplicate `sourceField` values) and `DataSource.scala:297` (`Unknown source type: '$s'`).
