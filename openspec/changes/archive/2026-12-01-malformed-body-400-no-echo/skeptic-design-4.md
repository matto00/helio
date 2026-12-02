## Skeptic Report — design gate (round 4, skeptic-design-4.md)

Reviewed at HEAD a9973993783fb5f2ff937fb2cd88baf3ad5834e7 (the change dir is untracked). Artifacts: ticket.md,
proposal.md, design.md, tasks.md, specs/error-response-safety/spec.md. `B` = `backend/src/main/scala/com/helio`.
I re-extracted the library sources fresh from the coursier jars into
`/home/matt/Development/helio/.concertino/scratch/HEL-1924/skeptic-r4/` (spray-json_2.13 1.3.6, pekko-http_2.13
1.1.0). I did not reuse an earlier round's extraction.

### What I verified (with evidence)

- **Spawn-cwd guard:** `READY ambient=/home/matt/Development/helio branch=bug/malformed-json-400-no-echo/HEL-1924`.

**Round-3 change requests**

- **CR1 (DashboardTabsPrefs) is addressed.**
  - (f), D4b and D6 now include the nested `dashboardTabs` key marker, and M15b covers it.
  - I checked the code: `B/api/protocols/auth/DashboardTabsPrefs.scala:27` and `:43` interpolate the unknown keys.
  - `UserPreferencesRoutes.scala:73` calls `parse`.
- **CR2 (guard bypass) is addressed.**
  - D3b now fails on any `CuratedDecodeMarker` reference outside the helper file, and M16 covers it.
  - The guard is also required to parse arguments that span several lines. `PipelineProposalProtocol:244` and
    `PatchSetProtocol:174` are multi-line, which I confirmed.
- **CR3 (PatchSetProtocol) is addressed.**
  - `:174` is now a fixed decision: drop `target.kind` and keep `PatchSetTargetKinds.AllList`. That constant exists at
    `B/domain/patchsets/PatchSetTargetKinds.scala:15`.
  - `:167` uses `jsonKindName` or no value.
  - `:179` is allowlisted because it runs after the op check (`:166`).
- **Round-3 notes are folded in:**
  - D3 and D4 use `jsonKindName`.
  - OutputPanel `validateList`/`duplicateIdCheck` will be rewritten.
  - The spec scenario now reads "the route's existing status (normally `400`)".
  - The ProductFormats citation is now `:60-61`.

**Library mechanism (fresh read)**

- `MarshallingDirectives.scala:47-58` matches the design:
  - `IllegalArgumentException` becomes `ValidationRejection(msg, Some(x))`.
  - `ExceptionWithErrorInfo` and any other failure become `MalformedRequestContentRejection`.
- `RejectionHandler.scala:202-208`: the 413 is decided only by the direct cause type `EntityStreamSizeException`, and D2
  mirrors that. Validation is the last case (`:311`).
- `ProductFormats.scala:58-65`:
  - The missing-member case keeps `NoSuchElementException` as the cause.
  - A nested `DeserializationException` is re-thrown keeping `msg` and `cause`, so the D1 cause-marker design is sound.
  - Only ProductFormats fills `fieldNames`, from declared members. I grepped every spray `deserializationError` call;
    no collection or map format adds client keys to `fieldNames`.
- `DeserializationException` and `ParsingException` both extend `RuntimeException`, not `IllegalArgumentException`.
- No app code constructs `RejectionError`, `ValidationRejection`, `MalformedRequestContentRejection` or `fieldNames`
  (grep of `B`).

**Enumeration completeness (independent sweep)**

- `deserializationError(`/`DeserializationException(`: 124 hits in 30 files, which matches the design. Exactly eight
  variable-argument sites, the same eight D3a names:
  - `PanelConfigCodec:84` and `:100`
  - `DividerPanel:65`, `ImagePanel:78`, `ChartAppearance:101`
  - `PanelProtocol:229`
  - `PatchSetProtocol:174`
  - `PipelineProposalProtocol:244`
- Catch sites that return `getMessage` in a response (grep of all of `B`):
  - The (b) lines match exactly: SourcePreview 61/68/86/93, SourceRoutes 43/64, DataSourceRoutes 263-295, and
    ConnectorEntityRoutes 82/102.
  - The (c) lines match: PanelConfigCodec:111, PanelAppearance:96, ProposalPanelSupport:96, PatchSetApplyResolvers:270.
  - The others are not request-body decode:
    - AuditEventRoutes:37 is a query parameter.
    - AssistantToolExecutor reads model tool input.
    - PipelineStepWrites:134 is a lane cycle.
    - SourceSampleService:150 is a 502.
    - PatchSetUndoService reads journaled data.
- `PanelService:341`: the only `IllegalArgumentException` in that transaction is `PanelPatchOps.scala:40`, which wraps
  `PanelConfigCodec.applyConfigPatch`'s `Left`. The design's claim holds.
- Request-path JSON parses in `api/`:
  - `PanelRoutes:167` (multipart `values`) throws inside `onSuccess`, so `topLevelExceptionHandler` returns a fixed 500.
  - `DraftPreviewRoutes:120` and `OutputRoutes:296` use fixed text.
  - `DataSourceConfigCodec` only decodes DB-stored config. Its callers are the repository, the migration and teardown.
  - The `OAuthRoutes` parses read Google's response body, not the request body.
- There are no `formField(s)` uses (a `MalformedFormFieldRejection` channel would bypass D2). No app route uses
  `Directive.as(constructor)`.
- There are no other rejection handlers or `Route.seal` calls. The only bindings are `ApiRoutes.scala:916-919` and the
  completion handler.
- `RequestValidation`: the interpolated `Left(s"` lines that echo input are exactly 79/88/95/104. The rest interpolate
  constants only.
- `ProductEventRegistry`:
  - `:89`, `:96` and `:124` are the client-key/name echoes D4b names.
  - `:93` interpolates a server-only event name, so it is declared.
  - `:126` interpolates a property key already checked against `allowed` and a known event name, so it is safe.
- `PipelineProtocol:381` `obj.fields("roots")` raises a bare `NoSuchElementException`, so a curated `roots is required`
  is correct.
- `PipelineStepWriteChecks:56-60/159-162` use fixed `Invalid '<kind>' config` text. `rawConfigProblem` is a 422 whose
  message is built with `jsonKindName`, so it carries no value.
- `ConnectorCompletionRoutes:41-48` maps Malformed, UnsupportedRequestContentType and RequestEntityExpected to a fixed
  400. Keeping it (D5) is the correct call.

**Fallout of message rewrites**

- `PanelTypeSpec:44` and `PanelServiceBuildAllForCreateSpec:83/98` assert `Unknown panel type`; `:44` asserts the
  echoed `'bogus'`.
- `PanelControlsValidationSpec:105` asserts `duplicate control id: 'dup'`.
- These are the "update and name in the PR" cases D4 provides for.
- No backend, frontend, e2e or helio-mcp test, and no openspec spec, asserts pekko/spray raw text (zero-hit grep for
  `request content was malformed|missing required member|Expected String as JsString|Object is missing`).

**Clients**

- `helio-mcp/src/httpClient.ts:370` `describeError` is present.
- `firstRunErrors.ts:38-39` shows the 400/422 server message.
- `authSlice.ts:80-87` reads `data.message` verbatim.
- The conclusion holds: no client parses parser text, and no client change is needed.

**Acceptance criteria coverage**

- AC1 (fixed message on any route): D2 covers the global path, D4 the catch sites, D4a/D4b the hand-rolled decoders,
  and D1 is fail-closed.
- AC2 (marker test over a representative route set): D6.
- AC3 (input-free detail kept): declared field path and curated messages (D1/D3).
- Driver additions:
  - Every mechanism is enumerated (Context a-f).
  - The body and header scan, red-first run and mutations M1-M16 are in D6 and tasks 1.3 and 3.2.
  - The fold-or-keep decision is D5.
  - Client reads are recorded.
  - No non-400 change is made (D2 is identity by construction for other rejections; D5).

### Verdict: CONFIRM

The design is internally consistent and traceable to every AC and driver addition. Its load-bearing library claims hold
against fresh sources. My independent sweep found no body-decode echo path that the plan misses. The remaining items
are accuracy and clarity nits that do not block implementation.

### Non-blocking notes

1. tasks.md 2.1 still says `jsonKind`, but design D3/D3b/D4 use `jsonKindName`. Use one name so the guard's allowed
   interpolation matches the real helper.
2. design.md Context says the shared `extractErrorMessage.ts` "is not yet adopted by a call site". That is false: 20
   non-test files import it, for example `dashboardsSlice.ts:17`, `FormPanelView.tsx:15` and `homeSummarySlice.ts:4`.
   The stale claim comes from the helper's own doc comment. The conclusion is unchanged, because it returns
   `data.error`/`data.message` verbatim. Correct the client record in the PR, since the driver asked for it to be
   recorded.
3. D3a's OutputPanel rewrite gives two example messages, but `validateList` echoes the client control id in four places:
   `OutputPanel.scala:99` (kind), `:101` and `:103` (`(control '${c.id}')`), and `:108` (duplicate id). "Drop the
   control kind/id" covers all four; the executor should drop the id from `:101` and `:103` too.
4. D2 says "only `MarshallingDirectives` mints [a `ValidationRejection`] with a cause". pekko's
   `Directive.scala:80` (`Directive.as(constructor)`) also mints one. No app route uses it (grep), so there is no
   behaviour change today; any future use would be a 400 that gets sanitised.
5. `PipelineProtocol:380` `obj.fields("name")` also raises a bare `NoSuchElementException`. After D1 a missing `name`
   gets the shape sentence with no field, losing today's `key not found: name`. Consider making it curated
   (`name is required`), the same treatment as `roots`.
