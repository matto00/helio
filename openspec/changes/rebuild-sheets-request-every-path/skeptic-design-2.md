## Skeptic Report — design gate (round 2, skeptic-design-2.md)

Reviewed tree: `bug/rebuild-sheets-request-everywhere/hel-2227` at HEAD 8969f98fea5a28c3f74cb8ef3b98adf093f9a74e (change dir
untracked; read ticket.md, proposal.md, design.md, tasks.md, both spec deltas, skeptic-design-1.md). Read-only; no servers.
Spawn-cwd guard: `READY ambient=/home/matt/Development/helio branch=bug/rebuild-sheets-request-everywhere/hel-2227`.

### What I verified (with evidence)

**Round-1 change requests**
- CR1 (edit UI): a decision was made, option (a): server 400 on a derived key, no frontend change. Proposal Impact, design
  D2/Risks and the spec delta now agree with each other. **But the decision rests on a false premise.** See new CR1 below.
- CR2 (D3 vs source-config-edit): the comparison is now pinned: `changed`/`shaping` computed as today
  (`SourceConfigEditService.scala:83`), and the derivation adds no keys. The plain-REST guard is added (D7, tasks 2.5).
  **The "no delta needed" claim is still wrong**, and the repair argument contradicts the code. See new CR2 and CR3.
- CR3 (red plan): resolved. I checked each RED against today's code:
  - edit range change / derived-key 400 / repair / invalid merged param / flag-off 403 / flag-off+invalid params 403:
    `plan` (:56-63) runs only `SourceConfigValidation.rest`, has no connector lookup and no flag check, so every one of
    these is a 200 today. Red.
  - infer flag off: today the gated token source returns `Left(OffMessage)` (`GoogleSheetsTokenWiring.scala`, the
    `GatedGoogleSheetsTokenSource.accessTokenFor` method) and goes to `SourceReadRefusal.connectorFailure`, which gives
    `BadGateway` or a read-limit refusal, never a 403 with `FEATURE_OFF`. test flag off: `ConnectionTest.run` gives a 200
    with `ok=false` (`SourceInferTestOps.scala:74`). With the assertion "403 FEATURE_OFF and zero stub requests", both are
    red. Good.
  - infer/test/analyze, disagreeing endpoint or invalid parameter: they read the client endpoint today
    (`SourceInferTestOps.scala:36-39, 71-74`; `PipelineProposalAnalyze.scala:321-324`). Red.
  - The mechanism for "derivation not reached" (flag off with invalid parameters gives 403, not 400) is sound.
    `normalize` is the only parameter validator, so running derive before the flag check would turn it into a 400.
  - The guards are labelled and need a mutation.
- CR4 (converted connector, path table): resolved. D5 states the consequence (a parameters or derived-key edit gets a
  400 naming the missing parameter, and tuning-only still works). The table lists `AssistantToolExecutor.scala:211`,
  `RestSourceConnectorMigration.scala:143` and rename.

**Path coverage, re-derived**
`git grep -n -E "\.inferRest\(|\.testRest\(|analyzeProposal\(|GoogleSheetsSourceConfig\.normalize|RestApiConfigPayload\.toDomain\("`
and `git grep -n -E "\.inferSchema\(|ConnectionTest\.run\(|inferSchemaForResolvedConnector\("` over backend/src/main/scala.
Client-config REST reads are only `SourceInferTestOps` (routes `SourcePreviewRoutes.scala:78,109`, assistant `:211`),
`PipelineProposalAnalyze:324`, and the create/dry-run envelopes (already derived). `SourceRefreshPreviewOps:56` reads the
STORED config. Nothing is missing from the table.

**What the clients actually send (the brief's D2 question)**
- helio-mcp `updateDataSource` (`helio-mcp/src/helioApi/sources.ts:347-361`; schema `helio-mcp/src/tools/updateDataSource.ts:28-35`)
  is a pure merge-patch pass-through, never a full config. A tuning-only MCP edit names no derived key. Compatible with D2.
  Note: `overlay` is a shallow key replace (`SourceConfigEditService.scala:150-154`), so `parameters: {range: "A1:D20"}` alone
  drops `spreadsheetId`/`tab` and gives a 400.
- The web form sends only touched keys (`editSourceSettings.ts:212-279`). Untouched, nothing derived is sent, so it is
  compatible with D2 for tuning. **But the form has no way to send a Sheets source's `parameters`.**
  `EditSourceSettingsRest.tsx:55-60` builds the parameter inputs from `detectTemplateParameterNames` over endpoint,
  query values, header values and body, which means `{{name}}` placeholders only. `:165-169` renders inputs only for
  those names. A derived Sheets endpoint (`/spreadsheets/<id>/values/'<tab>'!<range>`, `GoogleSheetsSourceConfig.scala:29-30`)
  has no placeholders, so `spreadsheetId`, `tab` and `range` are never shown or sendable. No Sheets-specific edit form
  exists (`git grep -ln spreadsheetId -- frontend/src` finds only `GoogleSheetsSourceForm.tsx`, which creates sources).
  `SourceDetailPanel.tsx:251` mounts the generic form for every rest_api source.
- Today an endpoint edit on a Sheets source does change what is read: `GoogleSheetsRequestGuard` pins
  method/body/paging/base URL, not the path (design Context). So the web UI has a working, if parameter-stale, way to change
  the range today, and none after D2.

**D3 vs the live `openspec/specs/source-config-edit/spec.md`**
- :14-15 "A key absent from `config` SHALL keep its stored value". Under D2, a parameters edit rewrites `endpoint` and
  `queryParams`, which are absent from the patch. Contradicted.
- :19-22 "Adding pagination to an existing REST source" gives a 200 with the pagination stored, and :96 lists `pagination`
  and `rateLimit` as tuning keys. Under D2 they are derived keys, so a Sheets source gets a 400. Contradicted.
- :47 "validated by the same rules source create applies". Create silently *replaces* derived values (google-sheets-source
  delta: "Client values for those derived fields are replaced on create"). The edit *refuses* them with a 400. That is a
  stated asymmetry, so not "exactly like create".
- :92-96 (shaping/fetch) holds only for the case D3 argues, and see CR3.

**D3 repair argument vs the code**
`changed = patch.fields.keys...filter(k => merged.fields.get(k) != storedJson.fields.get(k))` (`SourceConfigEditService.scala:83`).
Take a disagreeing row and a patch that names `parameters` with its stored value, which is the natural way to say "repair"
from MCP. Then `changed` is empty and `shaping` is false (:62), but the derived request differs from the stored one. The
stored request changes with no re-infer and the audit `changedKeys` is `[]`. D3's "(also shaping)" is false in that case.
The spec delta ("repaired by its next edit that names `parameters`") makes this case mandatory.

**D1 null wiring**
`SourceService` takes `connectorRepo: ConnectorRepository = null` (SourceService.scala, constructor) and
`featureGate = FeatureGate.Closed`. Today `normalizeForConnector` (:273-283) dereferences `connectorRepo` unguarded. It is
safe only because every caller runs after `checkConnectorKind`, which fails closed on null (HEL-845 D4, the method below it).
D1 moves it "verbatim" to `inferRest`, `testRest`, the config edit and analyze, which have no such pre-check. A null repo
then throws (a 500 through the Future) or, if someone "fixes" it as a pass-through, skips the derivation (fail-open). D1
covers only a null *`sourceService`* in analyze. Many test wirings construct `SourceService` without `connectorRepo`
(e.g. `PipelineRootRoutesSupport.scala:116`, `SchemaSaveChargeSpec.scala:93`, `SourceServiceSpec.scala:275`).

**Other checks**
- analyze-proposal's error channel: a root's `Left` short-circuits the whole request (`PipelineProposalAnalyze.scala:58-59,
  204-210`), so it becomes the HTTP status. The spec's 403 for analyze is reachable. D4's "per-root error channel" wording
  is loose but harmless (task 1.1 records it).
- D2 ordering (validation, then the flag, then derive, then write) matches HEL-2216 D4.4. The feature-flag delta keeps all
  three original scenarios and the rest of the requirement text.
- The google-sheets-source delta keeps the three original scenarios. The "no create or edit UI exists yet" sentence is
  correctly removed.
- No migration. No overlap with the HEL-2221 or HEL-2218 files in the plan. `PipelineProposalAnalyze.scala` is 361 lines
  and the ~400 split rule is noted.

### Verdict: REFUTE

### Change Requests

1. **The web Edit settings form cannot edit a Sheets source's parameters, so after D2 a web owner can no longer change the
   range in place at all.** Evidence: `frontend/src/features/sources/ui/EditSourceSettingsRest.tsx:55-60,165-169` shows
   parameter inputs only for `{{placeholder}}` names, and a derived Sheets endpoint has none. Today the endpoint edit works.
   After D2 it is a 400 whose message ("derived from parameters") points at a control the form never shows. Design Risks
   ("it was never a supported way to change the range; `parameters` is") and proposal Impact ("refused there with a clear
   message") are false for the web UI. Record an explicit decision in proposal/design/spec delta:
   (a) bring the form into scope: show `spreadsheetId`/`tab`/`range` inputs for a source on a Sheets connector (and
   say whether the other derived controls stay visible), with frontend tests and an `editSourceSettings` regression; or
   (b) accept the loss and say so: proposal Impact and design Risks name the regression ("the web UI cannot change a
   Sheets range after this; MCP `updateDataSource` with the full `parameters` map, or recreating the source, can"). Make the
   400 text actionable for a web user, and raise the UX follow-up through escalation (not by filing a ticket).
   Either way, add a frontend or e2e assertion of what the form shows on the derived-key 400.
2. **D3's "no delta to `source-config-edit`" is wrong. Add a MODIFIED delta.** The live spec says an absent key keeps
   its stored value (:14-15), a REST pagination patch is a 200 (:19-22), `pagination` and `rateLimit` are tuning keys
   (:96), and edits are validated exactly like create (:47). D2 breaks each of these for a Sheets source: a parameters edit
   rewrites absent keys, a pagination or rateLimit patch is a 400, and create replaces where the edit refuses. Add a
   `source-config-edit` MODIFIED requirement (full text plus all existing scenarios kept) that carves out "a source on a
   Google Sheets connector: see google-sheets-source". Alternatively, state the precedence in both requirements so the
   two capabilities do not contradict each other.
3. **Resolve the repair/shaping contradiction.** Take a disagreeing stored row and a patch that names `parameters` with
   its stored value. The patch rewrites the request, yet `changed` is empty (`SourceConfigEditService.scala:83`). So no
   re-infer happens, `changedKeys` is `[]`, and D3's "(also shaping)" is false. Pick one and write it into D3, the
   google-sheets-source delta and the tests:
   (a) a Sheets edit is shaping when the derived request differs from the stored one, and say whether `changedKeys` then
   names the rewritten derived keys. That is a Sheets-scoped change to `changed`/`shaping`, so it goes into CR2's delta.
   (b) repair happens only when the `parameters` value changes. An edit naming unchanged parameters stores the request
   unchanged, and the spec wording changes to match.
   Add a RED (or guard, as applicable) test for "disagreeing row + `parameters` named with its stored value".
4. **State what `derive` does with a null `connectorRepo`.** Today `normalizeForConnector`'s unguarded
   `connectorRepo.findByIdOwned` is only reached after `checkConnectorKind` has failed closed on null. The new callers
   (`inferRest`/`testRest`, the config edit, analyze) have no such pre-check. Specify fail-closed for a connectorId config
   when no repo is wired: a curated error, never an NPE and never a pass-through that skips the derivation. Add a test,
   and have task 1.1/4.3 list the test wirings that build `SourceService` without `connectorRepo` and still exercise
   these paths.

### Non-blocking notes
- D2.3 comparison: compare the *merged* payload's field with `fromDomain(derived)`'s field, not the raw patch value.
  Otherwise the form's `body: null` / `pagination: null` / `rateLimit: null` (which `overlay` turns into an absent key)
  would compare `JsNull` with absent and give a false 400.
- `parameters` is a whole-map replace (`overlay`, :150-154). The spec scenario "patches `parameters` with
  `range: "A1:D20"`" should say the full map is sent, or the executor may write a test that expects a merge.
- D4 "per-root error channel": it is a whole-request `Left`, which becomes the HTTP status (`PipelineProposalAnalyze.scala:58-59`).
- `SourceConfigEditService` is built inside `SourceService` (`SourceService.scala:76`), so D1's "SourceService passes it"
  reaches it. `PipelineProposalAnalyze` is built in `PipelineService.scala:79` from a nullable `sourceService`, and D1's
  fail-closed rule covers it.
