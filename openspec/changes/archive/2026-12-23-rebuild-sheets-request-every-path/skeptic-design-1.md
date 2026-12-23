## Skeptic Report — design gate (round 1, skeptic-design-1.md)

Reviewed tree: `bug/rebuild-sheets-request-everywhere/hel-2227` at HEAD 8969f98fea5a28c3f74cb8ef3b98adf093f9a74e (the change dir
is untracked; I reviewed ticket.md, proposal.md, design.md, tasks.md, specs/google-sheets-source/spec.md and
specs/google-sheets-feature-flag/spec.md). Read-only; no servers started.

### What I verified (with evidence)

- **Path table, by my own grep** (`git grep -n -E "normalize\(|normalizeForConnector|validateRestCreate|toDomain\(|SourceConfigValidation.rest\(" -- backend/src/main/scala`,
  then the repo-write grep `(dataSourceRepo...)\.(insert|update|...)\(`):
  - Create derives: `SourceService.scala:150` `validateRestCreate` -> `normalizeForConnector` (:273), flag first (:277). Confirmed.
  - Dry run derives: `PipelineRootDryRun.scala:50` -> `SourceService.dryRunRestSchema` (:229) -> `validateRestCreate`. Confirmed.
  - Proposal apply derives: `ProposalResolveOps.scala:86` builds a `CreateSourceRequest` for `createRest`. Confirmed.
  - Config PATCH does not: `SourceConfigEditService.scala:61` runs `SourceConfigValidation.rest` only, writes at :93. Confirmed.
    It has no flag check today (confirmed: the only flag checks are `SourceService.scala:277`, `ConnectorEntityService.scala:63`,
    the OAuth routes and the read-time `GoogleSheetsTokenWiring.scala:26`).
  - analyze-proposal does not: `PipelineProposalAnalyze.scala:321-324` `toDomain` -> `c.inferSchema`. Confirmed.
  - infer / test do not: `SourceInferTestOps.scala:36-39`, `:71-74`. Confirmed.
  - Missed by the table: `AssistantToolExecutor.scala:211` calls `sourceService.testRest` (inherits D4; fine, but should be
    listed and covered). `RestSourceConnectorMigration.scala:143` `updateConfigInternal` rewrites REST configs (legacy url
    migration onto implicit no-auth connectors, never Sheets: not a gap, should be listed as checked).
    `DataSourceService.scala:220` is rename-only. **Connector conversion is a real uncovered path** (CR4).
- **Edit UI claim is false.** design.md Risks says "no edit UI exists for a Sheets source's request", proposal Impact says
  "Frontend: no change". `frontend/src/features/sources/ui/SourceDetailPanel.tsx:251` mounts `EditSourceSettings` for every
  `rest_api` source (no Sheets exclusion); `frontend/src/features/sources/editSettings/editSourceSettings.ts:50-63` edits
  `endpoint`, `method`, `queryParams`, `rootSelector`, `pagination`, `rateLimit`, `parameters` and its own `SHAPING_KEYS`
  drives a re-detect confirmation. The old spec sentence ("no create or edit UI exists yet", openspec/specs/google-sheets-source/spec.md:69-70)
  is stale since HEL-1907. (CR1)
- **D3 vs the live source-config-edit spec.** `openspec/specs/source-config-edit/spec.md:90-120` defines shaping by what the
  *patch* changes and requires "Tuning-only edit does not fetch" (:116). D3 makes a rowCap-only edit of a disagreeing Sheets
  row re-infer (fetch, and re-detect types with no overrides). No delta on `source-config-edit` is planned. (CR2)
- **D3 comparison is ambiguous.** Today `changed` = patch keys whose merged JSON differs from stored JSON
  (`SourceConfigEditService.scala:84`). D3 says "keys compared are the existing RestEditable set" on the derived config,
  which is a domain `RestApiConfig`; whether that is compared via `fromDomain(derived)` against `fromDomain(stored)` across all
  keys, or something else, is not stated. If `fromDomain(toDomain(x))` is not idempotent for some key, every REST edit
  (non-Sheets too) gains spurious changed keys and a re-infer. (CR2)
- **D2 ordering** (validation -> derive(flag, then normalize) -> write) is sound and matches HEL-2216 D4.4's create ordering;
  a refused edit writes nothing and never normalizes. Adding `403 FEATURE_OFF` to the source config PATCH is consistent with
  the connector-update refusal (`ConnectorEntityService.scala:128-141`), and the feature-flag delta keeps all three original
  scenarios. Acceptable. Note the consequence: a flag-off user's patch with an invalid key gets a 400, not a 403 (validation
  runs first); fine, but the "derivation not reached" test must not rely on that ordering the wrong way (CR3).
- **D5** (repair on next edit, no migration) is acceptable in principle; `GoogleSheetsRequestGuard` still pins
  method/body/paging/base URL at read time (`RestConnectorResolver.scala:61`). But see CR2 for the fetch consequence and CR4 for
  rows that have no parameters at all.
- **Red-first plan, path by path, against today's code:**
  - Config edit range change / smuggle / disagreeing-row repair / invalid merged param 400 / flag-off 403: each genuinely red
    today (PATCH stores as sent, never validates parameters, has no flag check).
  - Config edit rowCap-only byte-identical: **green today** (a guard), listed in 2.1 among red tests, unlabelled. (CR3)
  - infer/test "flag off is refused": **already refused today** by the read-time token gate
    (`GoogleSheetsTokenWiring.scala:26-35`, message `FeatureFlags.GoogleSheetsOffMessage`) via `connectorFailure`. As written
    this passes before any implementation. (CR3)
  - infer/test/analyze disagreeing endpoint -> derived path at the stub: red today (the guard does not pin the path). Good.
  - analyze flag-off and infer/test/analyze invalid-parameter 400 are claimed by D4 but have no test. (CR3)
  - "the derivation provably not reached" has no stated mechanism. (CR3)

### Verdict: REFUTE

### Change Requests

1. **Address the existing Edit settings UI for Sheets sources.** design.md Risks and proposal Impact state that no edit UI
   exists and the frontend is unchanged. That is false (`SourceDetailPanel.tsx:251`, `editSourceSettings.ts:50-75`). With D2/D3 as
   written, an owner who edits a Sheets source's endpoint, method, query, root selector, pagination or rate limit in that form
   gets a 200 and the form closes, while the server silently throws the edit away. The form also asks for the "re-detect"
   confirmation for an edit that changes nothing. Make an explicit, recorded decision, for example: (a) the server refuses a
   patch that sets a derived key on a Sheets source to a value other than the derived one (400 naming the key), or (b) the
   form hides or disables the derived controls for a Sheets source, which is a frontend change in scope, or (c) silent
   replacement is accepted and stated as such, with the UX consequence named. Update proposal Impact, design Risks and the
   spec delta to match. Also state what the form shows on the new 403 for a flag-off owner (today `messageOf` will show the
   refusal message; say so).
2. **Reconcile D3 with `openspec/specs/source-config-edit/spec.md`.** That spec defines re-inference by what the patch
   changes and requires a tuning-only edit not to fetch (:90-120, scenario at :116). D3 changes both for Sheets sources (a
   rowCap-only edit of a disagreeing row re-infers, and re-detects types without overrides, with no UI confirmation). Either
   add a `source-config-edit` MODIFIED delta that scopes the Sheets exception, or change D3 so a repair does not fetch. Also
   pin the D3 comparison exactly: which representation is compared (e.g. `fromDomain(derived)` vs `fromDomain(stored)` JSON),
   over which keys, and that for a non-Sheets REST source `changedKeys` and `shaping` stay exactly what they are today. Add a
   labelled guard test for that non-Sheets case (e.g. a rowCap-only and an endpoint-only edit on a plain REST source keep
   today's `changedKeys` and fetch behaviour), shown failable by mutation.
3. **Make the red plan actually red, and complete it.** In tasks.md 2.1-2.3 and design D7:
   (a) label "rowCap-only edit is byte-identical" as a guard (green today), with its mutation;
   (b) infer/test "flag off is refused" is already refused today by `GoogleSheetsTokenWiring` (read-time message via
   `connectorFailure`). Assert specifically `403` with code `FEATURE_OFF` and that the stub Sheets server received no request,
   or label it a guard;
   (c) name the mechanism that proves "no derivation" on a refused edit. For example: flag off with *invalid* merged
   `parameters` must answer 403, not the 400 `normalize` would give; or a counting derivation test double;
   (d) add the D4 claims that have no test: analyze-proposal flag-off refusal, and infer/test/analyze with a missing or
   invalid parameter answering 400 naming it (red today: they read the client endpoint).
4. **Name the connector-conversion path and decide it.** `ConnectorEntityService.update` (comment at :131-132, "or makes a
   connector one"; `leavesOAuth` at :170 blocks only leaving oauth2) lets an existing connector become a Sheets connector. Its
   dependent REST sources then become Sheets sources whose requests were never derived, and they usually have no
   `spreadsheetId`/`tab`/`range` parameters. Under D2 every later config edit on them (even rowCap) is then a 400 until the
   owner supplies parameters. State the decision in design.md (e.g. covered by D5 "left alone", with that 400 consequence
   named and accepted, or refuse conversion while the connector has dependents) and add the row to the path table. Also add
   `AssistantToolExecutor.scala:211` (a `testRest` caller that inherits D4) and `RestSourceConnectorMigration.scala:143`
   (checked, never Sheets) to the table.

### Non-blocking notes

- `PipelineProposalAnalyze` takes a nullable `sourceService` (`:283`). If the derivation is reached through it, say what happens
  when it is null. Failing open there would be a silent hole; prefer failing closed or passing the derivation explicitly. The
  file is 361 lines, so watch the ~400 limit.
- `GoogleSheetsSourceConfig.normalize` does not clear `headers`. A Sheets source's `headers` stay client-editable on create and
  edit. That is pre-existing and out of scope, but the "cannot aim elsewhere" scenario should not imply headers are pinned.
- helio-mcp's `updateDataSource` (`helio-mcp/src/helioApi/sources.ts:347-361`) PATCHes config, so MCP edits inherit the new
  403 and the derivation with no MCP change. Worth one line in proposal Impact.
- D6 regression list: include the frontend `EditSourceSettings` tests if CR1 lands as a frontend change.
