## Evaluation Report — Cycle 1 (evaluation-1.md)

Reviewed HEAD `d934d4f8c25ab15856bd3633a7ee7ab1bae6f3fb` (red commit `fc7f3a7ed`, then implementation `d934d4f8c`)
against the live-resolved base `a9973993783fb5f2ff937fb2cd88baf3ad5834e7`. Backend-only diff plus openspec artifacts.

### Phase 1: Spec Review — PASS

- AC1 (fixed 400 that quotes no input, on any route): met. The global handler sanitises the rejection list (D2). The four
  (b) catch-site files, the (c) helpers, RequestValidation (e) and the hand-rolled decoders (f) all route through
  `BodyDecodeErrors.clientMessage` or now emit input-free text. I re-ran the marker spec: every probe's body and headers
  are free of the marker (recorded responses in the shard-1 log, see Evidence).
- AC2 (marker test over a representative route set): met. `MalformedBodyNoEchoSpec` drives the real `ApiRoutes` tree
  with session, PAT, anonymous, optional-auth completion, the (b)/(c)/(e)/(f) mechanisms, multipart `values`,
  `entity(as[String])` (insight refresh) and NDJSON (draft-preview). It scans the body AND every header plus the
  content type (`run`, :66-73). The red run on main is committed in `fc7f3a7ed`, before the fix: 40 of 52 failed.
- AC3 (input-free detail kept): met and observed end to end. Examples: `(field: name)`, `(field: config.dialect)`,
  `edit 'op' must be one of update, delete, create (field: edits)`, `dataSourceId must be a string, got an array`,
  `Invalid chartType value. Valid values: ...`.
- Driver brief: the planning enumeration and the D5 decision (keep HEL-1010's scoped handler) are recorded in design.md.
  `ConnectorCompletionRoutes` is untouched in the diff. The client survey is recorded. No non-400 status changed
  (handler unit spec covers 413/415/405/404 and the mixed lists, and every route probe asserts its status).
- D2 byte-identity and precedence: verified by reading the code. `topLevelRejectionHandler` maps only
  `MalformedRequestContentRejection` (when the cause is not `EntityStreamSizeException`) and `ValidationRejection(_,
  Some(cause))`. It then hands the list to the same `RejectionHandler.default.mapRejectionResponse` as before. No app
  code mints either rejection (grep). Mixed-list precedence is tested (405, 403, 401), and M6 turns it red.
- Tasks: all checked, and they match the diff. No scope creep: the only extra is promoting `jsonKindName`, which D3 asks for.
- Updated existing assertions: each one only stopped requiring echoed input. ApiRoutesSpec:1496 (`unknown_type` is
  the client's value), FormPanelSpec / FormPanelRoundTripSpec (client keys `bogusTopLevel`, `submitt`),
  PanelContentOwnershipSpec:95 (`content` is the client key), PanelControlsValidationSpec:105 (the client id `dup`),
  PanelTypeSpec (`'bogus'`), ProductEventRegistrySpec x3 (client event name, property key, field key). Two of them
  also gained a `should not include` of the echoed input.
- CONSTRAINTS in workflow-state.md: `[]`. The lane rules are honoured, and the edits to the HEL-547 sibling files
  touch only the `e.getMessage` lines and their imports.

Issues: none blocking (see Non-blocking Suggestions).

### Phase 2: Code Review — PASS

Gates, run fresh by me in `WORKTREE_PATH` (backend-only diff; lane DB `helio_hel1924`, `ANTHROPIC_API_KEY` empty,
`nice -n 19 sbt -J-Xmx3g testOnly`). I ran six shards in place of `testFull` (C5), and none reported a failure:

| Shard | Packages | Result |
| --- | --- | --- |
| 1 | api.http.*, domain.panels.*, domain.model.*, api.protocols.*, services.telemetry.*, api.routes.telemetry.*, api.routes.auth.*, ApiRoutesSpec | 1082 passed, 0 failed |
| 2 | api.routes.panels.*, api.routes.sources.*, api.routes.proposals.*, services.proposals.*, services.panels.* | 895 passed, 0 failed |
| 3 | api.routes.patchsets.*, services.patchsets.*, api.routes.auth.*, api.routes.dashboards.*, api.routes.assistant.* | 965 passed, 0 failed |
| 4 | api.routes.pipelines.*, domain.steps.* | 1838 passed, 0 failed |
| 5 | services.sources.*, services.assistant.*, the remaining api.routes packages | 715 passed, 0 failed, 3 canceled |
| 6 | services.pipelines.*, domain.connectors/sources.*, infrastructure.persistence.{patchsets,assistant}.* | 1216 passed, 0 failed, 2 canceled |

The five canceled tests are opt-in `HELIO_MEASURE=1` measurements, not failures.

Every shard's `hel1468-guard` printed `failed=0 aborted=0`. `npm run check:scala-quality` is clean (no inline FQNs;
only pre-existing soft size warnings) and `npm run check:openspec` is clean.

Mutation evidence (D6), judged:
- M1, M2, M4-M6 and M8-M16 are recorded red in `evidence/mutation-*.txt`, each with a plausible failure count.
- **M3 / M7 survive, and I accept the equivalent-mutant argument.** I checked it independently:
  - `domain/panels/*`, `PanelAppearance.scala` and `ChartAppearance.scala` contain zero plain
    `deserializationError` / `DeserializationException(` sites (grep).
  - Their only `convertTo` calls go to the curated custom formats (`FormFieldSpec`, `FormSubmitSpec`,
    `OutputControlSpec`, `FormPanelConfig`).
  - No `asJsObject` / `fields("...")` failure point is reachable on the `safe` / `applyPatchJson` paths. The only hit,
    `ChartReferenceMarks:51/94`, runs after `validateItem` has checked shape and keys.
  - So every `DeserializationException` reaching those two helpers is curated, and
    `d.getMessage == clientMessage(d)` there.

  D6's literal "each must turn a spec red" is not met for M3/M7. No input can distinguish the mutants, so this is a
  correctly disclosed deviation, not a gap. The PR should name it.
- The D3b guard (`CuratedDecodeGuardSpec`) is fail-closed as designed:
  - It parses each call's argument with balanced parentheses across lines and string-aware scanning.
  - It permits only literals, `${jsonKindName(...)}`, `${x.size}` counts and `PatchSetTargetKinds.AllList`.
  - It fails on `CuratedDecodeMarker` used outside `CuratedDecode.scala`. The marker is `private`, so it cannot even be
    referenced.

  Each allowlist entry's reason holds against the code:
  - `err` in DividerPanel / ImagePanel / ChartAppearance comes from RequestValidation, whose four messages are now
    input-free.
  - `axisLabels.$axis`: the only callers pass the literals `"x"` / `"y"` (`ChartAppearance.scala:150,154`).
  - PanelProtocol `_` is `PanelType.fromString`, now value-free.
  - PanelConfigCodec `_` is `validateList`, whose four messages are now value-free (`OutputPanel.scala:94-109`), plus
    the `OnlyOnOutputPanel` constant.
  - `control '$key'`: the reader only calls `str("id"|"kind"|"column"|"label")`.
  - `recognizedOps` is `Set("update","delete","create")` (`PatchSetProtocol.scala:136`).
  - `when op is '$op'`: only reachable when `op` is `update` or `delete`.
  - Plain-interpolation allowlist: the two repository decoders read stored rows, and the `WorkspaceResourceDetail`
    reader has no request-side `convertTo` / `entity(as)` (grep).
- Cause-chain curatedness: I checked spray 1.3.6 `ProductFormats.fromField` (sources jar). A nested error is re-thrown
  with `msg` and `cause` kept and `fieldName :: fieldNames`, so `isCurated` on the cause chain is correct. No app code
  re-wraps a `DeserializationException` with a cause (grep), so an input-bearing outer message cannot ride on a
  curated cause.
- Remaining `getMessage`-to-client sites (grep):
  - `PanelService:341` is left per D3a (its argument is `safe`'s output).
  - `PipelineStep.scala:259` and `UpsertSourceConfig.scala:202/226` carry `StepConfigTypeMismatch`, whose curated text
    is kind-only.
  - `PipelineStepWrites:134` (lane-cycle) and the AuditEventRoutes query param are out of scope per design's Boundary.
  - `AssistantToolExecutor:347` goes to the model, not an HTTP response.

Code-quality checklist:
- Imports & qualifiers: no inline FQNs. DRY: one sanitiser, and `jsonKindName` promoted rather than copied.
- Readable, typed, no dead code, no over-engineering.
- Tests are meaningful: the red run shows 40 failures on main, and the mutations are red.

Issues: none blocking.

### Phase 3: UI Review — N/A

No `frontend/**`, `schemas/**`, `openspec/specs/**` or `ApiRoutes.scala` file changed. The only openspec paths are
under `openspec/changes/`, which is not a Phase 3 trigger. Clients read `ErrorResponse.message` verbatim and parse
none of the changed text (grep over `frontend/src`, `helio-mcp/src`, `e2e`), so the envelope is unchanged.

### Overall: PASS

### Change Requests

None.

### Non-blocking Suggestions

- `MalformedBodyNoEchoSpec.scala:248-257`: the test name says "and its field path through a nested jsonFormat", but
  it never asserts the path. The live response is
  `edit 'op' must be one of update, delete, create (field: edits)`. Add `b2 should include("(field: edits)")`.
  Today a mutation that drops the suffix on the curated branch of `BodyDecodeErrors.clientMessage` (:23) would survive,
  even though the spec delta's "Curated decode detail is kept" scenario promises the field path.
- `MalformedBodyNoEchoSpec.scala:187-188, 191-192`: the two "unknown step type" probes never reach step-type decoding.
  Both answer `roots[0]: sourceId or inline type is required` / `roots: sourceId or inline type is required`, because
  the root fixture `{"clientId":"r"}` fails first. So they do not exercise the `Unknown PipelineStep type` rewrite
  their label claims. Give the root a valid `sourceId`/inline type, or relabel them.
- `MalformedBodyNoEchoSpec.scala:132-133`: the anonymous login probe answers 401 both on main and now: the login
  branch's rejection falls through `concat` to the authenticated branch's direct 401. It proves no echo, but it does not
  exercise the global handler for an unauthenticated caller. The handler is auth-agnostic, so this is coverage
  honesty, not a defect.
- `PanelControlsValidationSpec.scala:103`: the test title "be a 400 naming the id on $path" is now stale. The message
  deliberately no longer names the id.
- Style nits:
  - Single-selector braces, e.g. `import com.helio.domain.json.CuratedDecode.{curatedDecodeError}` in
    `model.scala`, `PanelConfigCodec.scala`, `PatchSetProtocol.scala`, `Pipeline*Protocol.scala`,
    `DataSourceProtocol.scala` and `AssistantConversationProtocol.scala`.
  - The new `com.helio.domain.json` import is placed above the existing `com.helio.api` imports.
  - `CuratedDecode.isCurated` uses a magic number (`hops > 16`).
- `POST /api/pipelines` with a wrongly typed `name` now answers the bare shape sentence with no field path, because
  `PipelineProtocol` reads `name` by hand, not through `fromField`. It is input-free, but less specific than other
  routes. Optional: use `curatedDecodeError("name must be a string, got " + kind)`-style handling there.

### Follow-up candidates (for orchestrator triage; not filed)

- The semantic-validation echo class recorded in design.md's Boundary: about 135 `BadRequest(s"`/`Left(s"` sites quote
  input after a successful decode.
- A guard against a future route writing `ErrorResponse(e.getMessage)` and bypassing `BodyDecodeErrors` (design.md
  Risks).
- A malformed `POST /api/auth/login` body answers `401 Unauthorized` rather than a `400`, because the rejection falls
  through to the authenticated branch. This is pre-existing and a possible client-UX issue.

### Evidence

My gate logs are under `/home/matt/Development/helio/.concertino/scratch/HEL-1924/eval1/` (`shard1.txt` to
`shard6.txt`). Each probe's recorded response is in `shard1.txt` (lines `[info]   + [<label>] ...`). These are
self-authenticating test output; no mtime ordering is relied on.
