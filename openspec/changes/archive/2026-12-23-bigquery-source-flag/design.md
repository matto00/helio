## Context

`gcsSource` (HEL-564) is the pattern to copy. Its gates are: the brand entry's `feature`, `SourceGcsOps.whenOn` on create,
infer and test, a check in `SourceConfigEditService`, and an `ownerGate` inside `GcsConnectorDriver` that every read
passes. BigQuery has the same shape with none of the gates.

Every BigQuery read converges in one private method, `BigQueryConnectorDriver.withReader`:

| Path | Entry |
| --- | --- |
| create (first read), refresh | `inferSchema` / `inferSchemaFor` |
| infer, test | `inferSchemaWithKey`, `testWithKey` |
| preview | `fetchInUnit` |
| pipeline run (manual, scheduled, auto-run), `sample` route (which drafts and live previews read through), join/union/lookup secondary source | `EngineSourceLoadOps` -> `fetchInUnit` |
| the `ConnectorDriver` interface | `testConnection`, `inferSchema`, `fetch` |

MCP reaches all of these over HTTP. Query mode, table mode and the dry run are branches of the body `withReader` runs, so
a gate before that body covers them. There is no dataset or table listing route. `PipelineCostEstimator` makes no request
for a BigQuery source.

## Goals / Non-Goals

**Goals:** the acceptance criteria in `ticket.md`, with the smallest additive diff (HEL-568 edits the same files).

**Non-Goals:** a second flag mechanism; a change to BigQuery reads while the flag is on.

## Decisions

**D1 The flag.** `FeatureFlags.BigQuerySource` (wire name `bigquerySource`, `onFor = Set()`), added to `all` after
`GcsSource`. `BigQuerySourceOffMessage` = "Google BigQuery is turned off for this account. The source and its data are
kept." It joins `SourceReadLimits.isLimitError`, so a refused run is a `SourceReadLimitException` (reported as is, logged
at WARN), and preview, refresh and sample answer `422`, not `502`. Edit that line in place: `SourceReadLimits.scala` is at
393 lines and must not pass 400.

**D2 Readiness: needed.** The key is stored through the same encrypted credential store as a `gcs` key, so
`FeatureFlagWiring` maps `bigquerySource` to the same two settings. Use one shared vector for both flags (rename
`GcsSetting` to `KeyedSourceSetting`). With either setting missing the flag is off for every tier, with one WARN naming
the setting.

**D3 Reads: an owner gate in the driver.** `BigQueryConnectorDriver` gets
`ownerGate: UserId => Future[Option[Boolean]]`, default "no answer" (fail closed), as the LAST constructor parameter so
positional call sites keep their meaning. `withReader` asks it after `validateConfig` and BEFORE `keySource()`, inside the
read's deadline and its existing `recover`. `Some(false)` is the off message; `None` is
`UnavailableMessage` ("Google BigQuery is not available for this source right now"). `ApiRoutesPipelineWiring` passes
`id => core.featureGate.decide(FeatureFlags.BigQuerySource, id)`. The principal is the source owner on a stored read and
the caller on infer and test, which is what both already pass. One difference from `gcs`: BigQuery's preview and refresh
map a text that is not a limit error to `502`, so the `None` text answers `502` there (`gcs` answers `422`). That is kept:
the read is refused either way, and a failed tier lookup is a server fault. The off text is a limit error, so it is `422`.
Preview, sample and run texts carry the usual `Source "<name>": ` prefix; refresh returns the bare text.

**D4 Writes: `whenOn` in `SourceBigQueryOps`.** Create, infer and test call
`featureGate.require(FeatureFlags.BigQuerySource, user.id, AuthRefusal.BigQuerySourceOff)` before they validate or parse
anything. `AuthRefusal.BigQuerySourceOff`: code `FEATURE_OFF`, "Google BigQuery is not available for your account".

**D5 Config edit.** `SourceConfigEditService` matches `BigQuerySource` next to the `GcsSource` case: flag check, then the
existing `400` ("create a new source"). The now unreachable `BigQuerySource` case in `plan` is removed. A rename is not
this route and stays allowed; delete has no gate.

**D6 Brand and picker.** The `bigquery` brand gets `feature = Some(FeatureFlags.BigQuerySource)` and keeps its position.
Two places differ from `gcs`:
- The client fallback list and `brands-off.json` contain BigQuery today. Both drop it, so the tile never flashes for a
  user the flag is off for.
- The BigQuery form is picked by source kind, not by `BRAND_FORMS`. `BrandFormEntry.Form` and `ownsFooter` become
  optional and `BRAND_FORMS.bigquery = { feature: "bigquerySource" }`. The modal uses a brand form only when the entry has
  a `Form`. The form's own code does not change. Rejected: a second map of flags by brand (two places to look), and moving
  the BigQuery form behind `BrandFormProps` (a rewrite of a working form).

**D7 Existing tests.** `FeatureFlagTestSupport`'s Sheets on/off/owner-only resolvers also set `bigquerySource`, as they
set `gcsSource`, because the seam fixtures compare the whole brand list. The e2e backend adds `bigquerySource=owner`. An
existing test changes in one of three ways and no other. No assertion is loosened, removed or skipped.

1. *Set-up only* (the flag is turned on, assertions untouched): the backend BigQuery driver and service specs;
   `AddSourceModal.brands.test.tsx` (the BigQuery form test); `AddSourceModal.rowCapNotice.test.tsx`; the e2e specs that
   click the tile (`hel527`, `hel2225`, the `hel2034` add-source suite), which register an owner-tier user.
2. *Exact new value, equally strict* (the assertion pins the flag set or the all-off list): `FeatureFlagSheetsRoutesSpec`
   (six `/me` maps; the off-list check at line 74 becomes `rest_api`, `csv`, `image` present AND `bigquery` absent);
   `FeatureFlagPayloadConsistencySpec` (expected map); `connectorBrands.test.ts` (`["bigquery", "gcs", "google_sheets"]`);
   `AddSourceModal.brands.test.tsx` (8 fallback tiles become 7, twice); `hel2216-feature-flag-sheets-tile.spec.ts`
   (`features`, twice).
3. *A different "the server's list is applied" wait*: `sheetsClientGate.test.tsx` and `GcsSourceForm.test.tsx` wait for the
   BigQuery tile before they assert that a gated tile is absent. In every row the mocked list gets one extra unflagged
   brand (id `loaded_marker`, kind `csv`), and the test waits for that tile. It is not in the fallback list and needs no
   user flag, so it also works in the "no features object" row, and it proves more than today's wait: BigQuery is in the
   fallback list now, so its tile shows before the server's list arrives.

A site found during the work that fits none of these is reported, not improvised.

**D8 MCP.** No tool code changes: `create_bigquery_data_source` and `update_data_source` relay the backend's `403`. Two
tests pin it. The tool's description says the feature may be off for the account, as the Sheets tool's does. The server is
not deployed.

## Proof plan

Red first: write the tests, run them on the ungated code, save the runner's own output as `.txt` under `red-run/`, commit,
then implement. Compile failures do not count as a red run for a path: introduce only the inert declarations first (the
flag, the messages, the ignored `ownerGate` parameter), so each test fails on its own assertion. Listing the flag in `all`
changes `/me` at once, so keep the red run of the flag-set and seam specs in its own file, apart from the per-gate runs.

| Gate | Test | Mutation that must fail it |
| --- | --- | --- |
| Driver read gate | each public driver method, query and table mode, off -> off message, 0 requests, 0 key loads, 0 token calls | drop the gate in `withReader` |
| Fail closed | a driver built with no gate, and a failing lookup, refuse | default the gate to on |
| create / infer / test | `403 FEATURE_OFF` with an unparseable key, nothing stored | drop `whenOn`, once per method |
| Config edit | `403` off, the same `400` on | drop the check |
| Wiring | through real routes: preview, refresh and sample of a stored source with the flag off -> `422` and the message. The source has NO stored credential, so ungated code answers `502` "key is missing" and never calls Google | pass an always-on gate in the wiring |
| Run | a manual and a scheduled run with the flag off end `failed` with the message; the earlier stored rows are unchanged | drop the driver gate |
| Kept | with the flag off, rename and delete work and the source is still listed | a guard, not a red test; label it so |
| Tile | server list, `useFeatureGatedBrands` and the fallback list, off and missing | drop `feature` on either side; restore the fallback entry |
| Readiness | either setting missing -> off, one WARN, no value printed | drop the readiness entry |
| Limit class | the off message is a limit error | drop it from `isLimitError` |

## Risks / Trade-offs

- [A person already has a working BigQuery source] -> it stops refreshing. This is the owner's ruling; the source, its
  rows and its Outputs stay, and turning the flag on restores reads.
- [The rows-pool claim is taken before the gate] -> with a full pool an off source answers "busy" instead of "turned off".
  `gcs` behaves the same, and no request is made either way.
- [HEL-568 edits the same files] -> additive edits; the second to merge updates its branch and re-runs CI.

## Migration Plan

None. Rollback is `HELIO_FEATURE_FLAGS=bigquerySource=<tiers>` or a revert.
