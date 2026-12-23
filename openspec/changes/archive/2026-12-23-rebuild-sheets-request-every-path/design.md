## Context

`GoogleSheetsSourceConfig.normalize(config, connector)` (HEL-504 D8) derives a Sheets source's request from `parameters`.
Its only caller is `SourceService.normalizeForConnector`: an owner-scoped connector lookup, the googleSheets flag check
(HEL-2216 D4.4) for a Sheets connector, then `normalize`. Path table (orchestrator grep, confirmed by the design-gate
skeptic round 1; the executor re-derives it in task 1.1):

| Path | Today | Evidence |
| --- | --- | --- |
| `POST /api/sources` (web form, helio-mcp `create_google_sheets_source`, `create_source`) | derives | `SourceService.createRest` -> `validateRestCreate` |
| Inline pipeline root create (`POST /api/pipelines` roots, `POST /api/pipelines/:id/roots`) | derives | `PipelineRootWrites.resolveInlineRootSourceId` -> `createRest` |
| Inline root dry run (patch-set preview) | derives | `PipelineRootDryRun` -> `SourceService.dryRunRestSchema` -> `validateRestCreate` |
| Proposal apply (`apply-proposal`, `apply_pipeline_proposal`) | derives | `ProposalResolveOps.resolveRestSource` -> `createRest` |
| `PATCH /api/data-sources/:id` config edit (web Edit settings form `SourceDetailPanel.tsx:251`, helio-mcp `updateDataSource`) | **does not** | `SourceConfigEditService.plan` |
| `POST /api/pipelines/analyze-proposal` inline connectorId root | **does not** | `PipelineProposalAnalyze` -> `toDomain` -> `inferSchema` |
| `POST /api/sources/infer`, `POST /api/sources/test` (connectorId), and the assistant's test tool | **does not** | `SourceInferTestOps.inferRest` / `testRest`; `AssistantToolExecutor.scala:211` -> `testRest` |
| Connector converted to a Sheets connector (`PATCH /api/connectors/:id`) | its sources are never derived | `ConnectorEntityService.update` (:131-132) |
| `RestSourceConnectorMigration` (`updateConfigInternal`) | checked: legacy url -> implicit no-auth connector, never Sheets | `RestSourceConnectorMigration.scala:143` |
| Rename (`DataSourceService.update`) | name only, no config | `DataSourceService.scala:220` |

Reads of a STORED source use the stored config. `GoogleSheetsRequestGuard` pins `GET`, no body, no paging and the base
URL, not the path. The read-time flag check (`GoogleSheetsTokenWiring`) fails a read for an owner with the flag off as a
read error carrying the turned-off message (not a 403).

## Goals / Non-Goals

**Goals:**
- ONE function derives the request; every "does not" row calls it.
- A refused flag check runs before the derivation and writes/reads nothing.
- No request drift for a row whose stored request already matches its parameters; plain REST edits unchanged.

**Non-Goals:**
- Re-deriving at read time for stored sources; a migration or backfill.
- Changing helio-mcp's tools (its `updateDataSource` inherits the server rules).
- `headers`: `normalize` does not derive them; they stay client-editable on create and edit, as today.
- Changing the read-time flag check or connector conversion itself.

## Decisions

### D1. One seam: `SheetsRequestDerivation`

New `services/sources/SheetsRequestDerivation.scala` (a class over `connectorRepo` and `featureGate`) with today's
`normalizeForConnector` semantics moved verbatim:
`derive(config: RestApiConfig, user: AuthenticatedUser): Future[Either[ServiceError, RestApiConfig]]` (owner-scoped
lookup; Sheets connector -> `featureGate.require` FIRST, then `normalize`; other connector -> pass-through; no connector ->
unchanged), plus `isSheets(config, user): Future[Option[Connector]]` style helper if the edit needs the connector first.
`SourceService` builds one instance and passes it to every caller explicitly (constructor argument) — never reached
through a nullable reference. `PipelineProposalAnalyze` gets it as a non-null constructor argument; if the wiring
cannot provide one, an inline connectorId root on analyze fails closed with a curated 500, never reads underived.
`GoogleSheetsSourceConfig.normalize` is then called only from `SheetsRequestDerivation` (task 3.4 greps it).

Null `connectorRepo` (the `SourceService` default): `derive` on a config with a `connectorId` fails CLOSED with
`ServiceError.BadRequest("REST sources require a Connector; the Connector service is unavailable")` — the same curated
message `checkConnectorKind` gives today — never a pass-through and never an NPE. A spec covers it for the edit, infer
and test. Without the repo the server cannot tell a Sheets connector from plain REST, so this fail-closed applies to
EVERY connector-backed REST edit/infer/test in a wiring with no repo. Production always wires the repo (ApiRoutes), so
this changes test wiring only: specs that build `SourceService` / `SourceConfigEditService` without a connector repo and
then edit/infer/test a connectorId REST source must pass one. Known: `SourceConfigEditReinferSpec.scala:53-61` (`:59`);
the executor finds the rest by grep (`new SourceService(` / `new SourceConfigEditService(` in backend/src/test), lists
them in `paths.md`, fixes their wiring with no assertion change, and the PR discloses it as a wiring-only change.

Rejected: calling `normalize` at each site (each would re-implement lookup and flag order).

### D2. Config edit of a Sheets source

For a `RestSource` whose connector (owner-scoped lookup) is a Sheets connector, in this order:
1. request-only checks, owned source lookup, key allowlist / overlay / decode / `SourceConfigValidation.rest` (as today);
2. **flag check** -> `403 FEATURE_OFF`, nothing written, no derivation — on every config edit of a Sheets source that
   passed step 1 (the same order create uses: validation, then the flag; a flag-off `rowCap: 25001` is the 400 of step 1,
   while flag-off with invalid `parameters` is the 403, because parameter validation is part of step 3);
3. **derived keys**: `endpoint`, `method`, `queryParams`, `body`, `bodyContentType`, `rootSelector`, `rowShape`,
   `pagination`, `rateLimit`. If the patch names `parameters` or any derived key, run the derivation on the merged config:
   a missing or invalid merged parameter -> `400` naming it; a derived key named in the patch whose value (as the
   `RestApiConfigPayload` JSON the edit already decodes) differs from the derived one -> `400`
   "`<key>` is derived from parameters on a Google Sheets source; change spreadsheetId, tab or range instead" (the
   comparison is D3's merged-payload rule), nothing written. Otherwise store the derived config;
4. a patch naming neither (a tuning-only edit: `rowCap`, `maxResponseBytes`, `headers`) runs no derivation and validates
   no parameter; the stored request is kept byte-for-byte.

A non-Sheets REST source and every SQL source: unchanged (no lookup result changes behaviour; `derive` is a pass-through
and step 3/4 do not apply).

The web form sends only touched keys (`editSourceSettings.ts`), so an owner editing a Sheets source's endpoint sees the
400 message in the form's existing error slot (`messageOf`), and a flag-off owner sees the 403 refusal message there;
the form stays open. For a Sheets source the form itself changes (D8) so the owner edits the parameters, not the
derived request.

### D3. Changed keys and shaping

Plain REST and SQL: exactly as today — `changed` = patch keys whose merged JSON differs from the stored JSON
(`SourceConfigEditService.scala:83-84`), `shaping` = `changed` meets `RestShaping`. A labelled guard (D7) pins that.

Sheets source, when the derivation ran (D2.3): compare `RestApiConfigPayload.fromDomain(derived)` with
`RestApiConfigPayload.fromDomain(stored)` key by key over `RestEditable`; `changed` = the patch's own changed keys UNION
the keys whose derived value differs from the stored value; `shaping` = `changed` meets `RestShaping`. So a repair (a
disagreeing row, `parameters` sent with its stored value) re-infers and the audit names `endpoint` (red test in D7).
When the derivation did not run (tuning-only), the stored request is untouched and the rule is today's.

D2.3's derived-key comparison: the MERGED payload's field (after `overlay`, so a `null` the form sends becomes an absent
key) against `fromDomain(derived)`'s field — never the raw patch value — so `null`/absent never gives a false 400.

This changes `source-config-edit` for Sheets sources only; the delta in `specs/source-config-edit/spec.md` scopes the
exception (derived fields, parameter validation and the flag on edit, shaping on a derived difference).

### D8. The web Edit settings form for a Sheets source

Today the form (`EditSourceSettingsRest.tsx`) edits a Sheets source's range only through its raw `endpoint`; its
parameter inputs appear only for `{{placeholder}}` names, which a derived endpoint has none of. After D2 that would
be a 400, so the form comes into scope: when the source's connector (from the connectors list the REST branch already
loads, `EditSourceSettingsRest.tsx:41-46`) is a Sheets connector by its config — `authType === "oauth2"` and
`oauthProvider === "google_sheets"`, the server's own `isSheetsConnector` test (NOT `brandOfConnector`, whose fallback
list omits the Sheets brand, `connectorBrands.ts:48`) — the REST branch renders a Sheets branch instead (new `EditSourceSettingsSheets.tsx`) with Spreadsheet
(ID or URL, parsed by the existing `parseSpreadsheetId`), Tab and Range inputs, plus the tuning controls (`rowCap`,
`maxResponseBytes`); the derived controls (endpoint, method, query, headers, body, root selector, pagination, rate
limit) are not shown (headers too: the server still accepts a `headers` patch as tuning-only, as on create, but the
form does not offer it). While the connectors list is loading (status not `succeeded`), the form shows a loading state
with no request controls and Save disabled, so a Sheets source never briefly renders the REST controls (this applies
to every REST source's form; existing form tests that render before connectors load are updated to load them, listed
in the PR). If the list fails to load, the form falls back to today's REST controls; a derived-field edit on a Sheets
source then gets the server's actionable 400 in the error slot. A Spreadsheet value
`parseSpreadsheetId` rejects is a field error ("Enter a spreadsheet ID or a Google Sheets URL") and nothing is sent.
The patch builder sends `parameters` as the WHOLE stored map with the three keys replaced (never
a partial map), and only when one of the three was touched; that counts as shaping, so the existing re-detect
confirmation shows. A 400/403 shows in the existing error slot. Jest tests cover the branch, the full-map patch and
the error display; an e2e spec (flag on via `registerSheetsOwner`) edits the range and reads the stored endpoint back
through the API. `EditSourceSettingsRest.tsx` (172) and `editSourceSettings.ts` (285) stay under ~400.

helio-mcp `updateDataSource` replaces `parameters` as a whole map too; a caller that sends only `range` gets the 400
naming `spreadsheetId`. No MCP change in this ticket; the PR states it.

### D4. Client-config reads

`inferRest` / `testRest` (connectorId branch; the assistant's test tool inherits it) and `PipelineProposalAnalyze`
(inline connectorId root) call `derive` after `toDomain`, before the read. A `Left` is the create path's own error:
`403 FEATURE_OFF` (before any read, the stub receives nothing), `400` naming the parameter. analyze-proposal returns it
through its existing per-root error channel; the executor states which one in `paths.md`.

### D5. Stored rows that disagree, and converted connectors

A stored Sheets row whose request disagrees with its parameters is repaired by its next config edit that names
`parameters`; tuning-only edits and unedited rows keep the stored request. A source whose connector was converted to a
Sheets connector (no `spreadsheetId`/`tab`/`range`) keeps its stored request; a tuning-only edit still works; an edit
naming `parameters` or a derived key must supply valid parameters or gets the `400` naming the missing one. Accepted and
stated in the PR. No migration.

### D6. Not regressing HEL-2228 / HEL-2225 / HEL-2216

HEL-2228 touches connector updates, not source edits; HEL-2225's notice comes from the create envelope, unchanged. Specs
that must stay green: `FeatureFlagSheetsReadSpec`, `FeatureFlagSheetsRunSpec`, `FeatureFlagSheetsRoutesSpec`,
`FeatureFlagSeamSpec`, `GoogleSheetsSourceFlowSpec`, `SourceConfigEditSpec`, `SourceConfigEditReinferSpec`,
`SourceConfigEditRoutesSpec`, `GoogleSheetsConnectorRoutesSpec`, the HEL-2228 and HEL-2225 specs, the proposal
analyze/apply specs, frontend `editSourceSettings.test.ts`.

### D7. Tests

Flag on unless stated (in-process: an open `FeatureGate`). Every test writes via the path and reads the stored row or the
request the stub Sheets server received back. RED today (must fail before implementation):
- edit: `parameters.range` change stores and requests the derived endpoint and re-infers;
- edit: `endpoint` (and separately `method`, `queryParams`, `rootSelector`) differing from the derived value -> 400 naming
  the key, row unchanged;
- edit: a disagreeing stored row + a `parameters` patch with its STORED value -> endpoint repaired, schema re-inferred,
  audit `changedKeys` names `endpoint` (D3);
- edit, infer, test with a null `connectorRepo` and a `connectorId` config -> the curated 400, nothing written or read (D1);
- frontend (jest): a Sheets source's Edit settings shows Spreadsheet/Tab/Range and no derived controls; editing Range
  sends `parameters` as the whole stored map with `range` replaced and asks the re-detect confirmation; a 400/403 server
  message shows in the error slot (red today: the form renders the REST controls);
- e2e (flag on, `registerSheetsOwner`, lane DB, stub/fake Google per the hel514 specs): edit the range in the form, then
  `GET` the source and assert the stored endpoint is the derived one for the new range;
- edit: invalid merged parameter -> 400 naming it, nothing written;
- edit: flag off -> 403 FEATURE_OFF, config/schema/`updated_at` unchanged; and flag off WITH invalid parameters -> 403 not
  400 (proves the derivation is not reached);
- infer and test: disagreeing endpoint -> the stub received the derived path; invalid parameter -> 400 naming it; flag
  off -> 403 FEATURE_OFF and the stub received zero requests (today: a read error, so red);
- analyze-proposal: the same three.
GUARDS (green today, labelled, each shown failable by a temporary mutation recorded as evidence): Sheets tuning-only
edit byte-identical with no fetch; plain REST rowCap-only and endpoint-only edits keep today's `changedKeys` and fetch
behaviour; create, inline-root create, proposal apply, inline-root dry run store/read the derived request.
New files stay under ~400 lines; any file this change grows past ~400 (e.g. `PipelineProposalAnalyze.scala`, 361) is split.

## Risks / Trade-offs

- One extra owner-scoped connector lookup per REST config edit (PK lookup).
- A client that edited a Sheets source's endpoint directly now gets a 400 (it was never a supported way to change the
  range; `parameters` is).
- The 400 for a derived field names `parameters` as the way to change the range ("`endpoint` is derived from
  parameters on a Google Sheets source; change spreadsheetId, tab or range instead"), actionable for an API or MCP
  caller; the web form no longer offers those controls (D8).

## Gate-Chain Implications Checklist

Not applicable: no `.husky/**` file and no script the pre-commit hook invokes is touched.
