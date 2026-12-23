## Skeptic Report — design gate (round 3, skeptic-design-3.md)

Reviewed tree: `bug/rebuild-sheets-request-everywhere/hel-2227` at HEAD 8969f98fea5a28c3f74cb8ef3b98adf093f9a74e. The change
dir is untracked. I read ticket.md, proposal.md, design.md, tasks.md, all three spec deltas, and skeptic-design-1/2.md.
I compared them with the live `openspec/specs/{source-config-edit,google-sheets-source,google-sheets-feature-flag}/spec.md`
and the live code. Read-only, no servers. Spawn-cwd guard:
`READY ambient=/home/matt/Development/helio branch=bug/rebuild-sheets-request-everywhere/hel-2227`.

### What I verified (with evidence)

**Round-2 CRs**
- CR1 (web form cannot edit parameters): **resolved in intent.** Option (a) was chosen and the form is in scope (D8,
  proposal Impact, tasks 2.5/2.6/3.5). The detection mechanism D8 names is wrong, though. See CR1 below.
- CR2 (source-config-edit delta): **mostly resolved.** I diffed the delta against the live spec. The three MODIFIED
  requirements are verbatim copies of the live text and all of the live scenarios (5 + 7 + 5). They add only the Sheets
  sentence and one new scenario ("Repairing a Sheets source whose request disagrees"). The fourth requirement D8 changes
  is missing. See CR2 below.
- CR3 (repair/shaping): **resolved.** D3 picks option (a): `changed` = the patch's changed keys UNION the derived keys
  whose value differs from the stored one. There is a matching spec scenario and a RED test in D7/2.1. This is red today:
  `edit` computes `changed` only over the patch keys (`SourceConfigEditService.scala:83`), so a same-value `parameters`
  patch gives an empty `changed` and no re-infer.
- CR4 (null connectorRepo): **half resolved.** Fail-closed is specified with the curated `checkConnectorKind` message
  (`SourceService.scala:291-293`) and has a RED test (2.4). The other half of the request was to list the test wirings
  that build `SourceService` without a repo and still exercise these paths. That list was not added, and one of those
  wirings is in D6's must-stay-green set. See CR3 below.

**D8 frontend scope vs the live components**
- The patch builder already sends `parameters` as the whole stored map. `initEditState` copies `c.parameters` whole
  (`editSourceSettings.ts:145`), and `buildConfigPatch` sends `state.parameters` (`:239-241`). D8's "whole map" claim holds.
- `parameters` is in `SHAPING_KEYS` (`editSourceSettings.ts:75`), so `isShapingPatch` triggers the existing re-detect
  `ConfirmInline` (`EditSourceSettings.tsx:262, 285-292`). D8's confirmation claim holds.
- The error slot claim holds: `messageOf` shows the server `message` (`EditSourceSettings.tsx:199-206, 280`), so the 400
  and 403 bodies would show there.
- **False premise:** D8 says the Sheets branch is chosen by "`brandOfConnector`, already loaded there". `git grep` shows
  `brandOfConnector` is imported only by `ConnectorSelectField.tsx`, and nothing under `EditSourceSettings*` imports it.
  It also needs a brand list. `useConnectorBrands` starts from `FALLBACK_CONNECTOR_BRANDS`, which deliberately leaves out
  the Sheets brand (`connectorBrands.ts:48`: it "appears only when `GET /api/connector-brands` returns it").
  `brandOfConnector` then falls back to the generic REST brand (`brandOfConnector.ts:33-43`). The backend's test is
  different: `isSheetsConnector` is `authType == oauth2 && oauthProvider == google_sheets` (`GoogleSheetsSourceConfig.scala:16-19`).
  The connectors list is also fetched lazily in that component (`EditSourceSettingsRest.tsx:40-46`). Until it loads, the
  connector is `undefined`, and D8 does not say what the form shows meanwhile.
- File sizes: `EditSourceSettingsRest.tsx` 172, `editSourceSettings.ts` 285, `EditSourceSettings.tsx` 143. There is room.

**e2e 2.6 feasibility with the hel514 stub**
- `e2e/support/hel514Sheets.ts` stubs only the browser OAuth legs (`stubGoogle`). `createSheetsConnector` creates a real
  Sheets connector, and `registerSheetsOwner` sets the owner tier. CI cannot reach Google, so a create or edit read fails
  with a `fetchError`. Per the live spec, a failed fetch keeps the edit saved ("Failed fetch keeps the edit and the old
  schema"), and the form keeps working (`EditSourceSettings.tsx:241-245`, `form.rebase`).
- So "edit Range, confirm, then GET the source and assert the stored endpoint" is feasible without real Google. It is
  red today because the edit form has no Range control. Feasible.

**Are the REDs red today?**
- Edit derivation, the derived-key 400, repair, the invalid merged parameter, and both flag-off cases: red. `plan`
  (`SourceConfigEditService.scala:56-63`) has no connector lookup, no flag check and no derivation.
- Infer/test/analyze: red. They read the client endpoint (`SourceInferTestOps.scala:36-42, 71-74`), and flag-off is a
  read error or `ok=false`, never a 403.
- Null-repo edit/infer/test giving the curated 400: red. Nothing checks the repo there today.
- Jest and e2e: red. The form renders the REST controls only.

**Other checks**
- The feature-flag delta is a faithful copy of the live requirement and its three scenarios. It adds the edit and
  client-config reads, two scenarios, and "renaming a Sheets source" to the kept-working list.
- The google-sheets-source delta keeps the three live scenarios.
- No migration. No overlap with the HEL-2221/HEL-2218 files. Production wiring passes `connectorRepo`
  (`ApiRoutesPipelineWiring.scala:119`).

### Verdict: REFUTE

This round's issues are **narrow**. Every one is an artifact-text fix: no redesign, no new decision of product scope.
The plan is otherwise sound, and the round-2 CRs are substantively addressed. One more revision of design.md, tasks.md
and the source-config-edit delta should clear it.

### Change Requests

1. **D8 detection: replace "`brandOfConnector`, already loaded there".** It is not loaded there, and with the brand list
   it would have (the fallback until `/api/connector-brands` answers) it returns the generic REST brand for a Sheets
   connector.
   - Specify that the Sheets branch is chosen from the loaded connector's config:
     `authType === "oauth2" && oauthProvider === "google_sheets"`. That mirrors `GoogleSheetsSourceConfig.isSheetsConnector`,
     which is what the server's D2 uses, so the client and server cannot disagree.
   - Alternatively, if `brandOfConnector` is kept, require `useConnectorBrands` and say what renders before `settled`.
   - Either way, state what the form shows while `connectors.status` is loading, when no REST request controls should be
     editable for a source that may be Sheets. Add that case to the 2.5 jest RED.
2. **Add the fourth requirement D8 changes to the `source-config-edit` delta.** The live requirement "The source detail
   panel edits REST and SQL settings" (`openspec/specs/source-config-edit/spec.md:165-175`) says "The REST form SHALL
   edit every REST editable field". D8 hides endpoint, method, query, headers, body, root selector, pagination and rate
   limit for a Sheets source.
   - Add it as a MODIFIED requirement: the full live text and all 7 live scenarios kept, plus the Sheets carve-out
     (Spreadsheet/Tab/Range plus tuning, no derived controls).
   - Add a scenario "editing a Sheets source's Range sends `parameters` as the whole stored map with `range` replaced and
     asks the re-read confirmation".
3. **Make the null-repo fail-closed scope explicit and plan its test-wiring fallout** (the unfinished half of round-2 CR4).
   - The derivation cannot know a source is Sheets without the repo. D1's fail-closed therefore applies to EVERY REST
     config edit, infer and test that has a `connectorId`, not only Sheets ones. That contradicts D2's "A non-Sheets REST
     source ... unchanged" unless it is scoped as "with a wired repo (production always wires one,
     `ApiRoutesPipelineWiring.scala:119`)".
   - It also turns `SourceConfigEditReinferSpec.scala:53-61` red. That test ("report an exception thrown by inference as
     fetchError, with the edit saved") patches `endpoint` on a plain REST source through
     `new SourceService(dataSourceRepo, throwing, connectorRepo = null)`, and the spec is in D6's must-stay-green list.
   - Fix D2's wording. In task 1.1 or 4.2, name the wirings that need a `connectorRepo` passed. At minimum that is
     `SourceConfigEditReinferSpec.scala:59`. Re-check the other `connectorRepo = null` or omitted constructions:
     `git grep -n "new SourceService(" -- backend/src/test/scala`.
   - Label the change as a wiring change with no behaviour change, disclosed in the PR, so it is not mistaken for a
     fixture edited to make a test pass.
4. **Settle the flag-vs-validation order in one place.** D2 runs `SourceConfigValidation.rest` (step 1) BEFORE the flag
   check (step 2). The source-config-edit delta ("A config edit is validated exactly like create") says "the googleSheets
   flag SHALL be checked first: while it is off ... every config edit of such a source is a `403 FEATURE_OFF`". With the
   flag off and `rowCap: 25001`, D2 gives 400 and the delta gives 403.
   - Pick one. D2's order matches the create path's HEL-2216 D4.4 order, where validation runs before `normalizeForConnector`.
   - Then reword the delta to "checked before the parameters are validated or derived", or reorder D2.
   - Make the 2.1 flag-off test state which answer an invalid tuning value gets.

### Non-blocking notes
- D8 hides `headers`, but D2.4, Non-goals and the proposal call `headers` a client-editable tuning key. That is
  acceptable, since the API still takes them and a Sheets header has no use, but say it in D8 so the executor does not
  "fix" it either way.
- D8: say what happens when the Spreadsheet input does not parse (`parseSpreadsheetId` returns `null`). A client-side
  field error, the same as the create form, would avoid sending a URL that the server answers with its `/` 400.
- The live "Sheets reads refused by the owner's tier" lists "preview" as a read that fails with the turned-off message.
  After this change, infer/test answer `403 FEATURE_OFF` with the same message string (`FeatureFlags.GoogleSheetsOffMessage`).
  That is consistent enough. The executor should assert the message in the 2.2 test.
- D4 "per-root error channel": it is a whole-request `Left` that becomes the HTTP status (`PipelineProposalAnalyze.scala:58-59`).
  Task 1.1 records this.
