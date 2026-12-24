## Skeptic Report — design gate (round 2, skeptic-design-2.md)

Reviewed at HEAD 33b8fb18a42ce782f08d3cf7f3623eda7dee9ca6 (planning artifacts uncommitted; `origin/main` has nothing newer).
`prior-reports.sh` answered `READY count=1`; I read `skeptic-design-1.md` in full.

### What I verified (with evidence)

1. **One gate covers every read.** In `BigQueryConnectorDriver.scala`, `testWithKey`, `inferSchemaWithKey`, `inferSchemaFor`, `testConnection`,
   `inferSchema`, `fetch` and `fetchInUnit` all end in the private `withReader`, which holds the only `keySource()`, `accessToken` and
   `new BigQueryReader` calls. Callers in `backend/src/main` are `SourceBigQueryOps`, `EngineSourceLoadOps:142` (runs, sample, secondary sources)
   and nothing else. Production builds one driver, at `ApiRoutesPipelineWiring:98`. The principal is the source owner or the caller, as D3 says.
2. **D3's shape works.** `ownerGate` as the last parameter keeps the 8 positional test constructions compiling. `recover` turns a failed gate
   future into a refusal, and `FeatureGate.decide` answers `None` on a failed lookup.
3. **Statuses in D1, D3 and the proof plan are right.** `SourceReadRefusal` maps a limit text to `422` and anything else to `502`.
   The sample route answers `502` for the engine's plain `IllegalArgumentException` (`SourceSampleService.sample`), so the "Wiring" row is
   red at `502` on ungated code for preview, refresh and sample. With no stored credential, `loadKey` stops before any token call.
4. **D5.** The `GcsSource` case sits before `plan`; the BigQuery case at `SourceConfigEditService:86` becomes unreachable. No existing test
   asserts that 400 text.
5. **D6.** `useFeatureGatedBrands` reads only `.feature`; `configureFooter` already excludes `bigquery`; the by-kind chain still renders
   `BigQueryForm` when the entry has no `Form`. `AddSourceModal.tsx` (386 lines) and `SourceReadLimits.scala` (393) can take the edits.
6. **D7's site list is complete as far as I can find.** I searched every test that reads the fallback list, `brands-off.json`, `features`, the
   BigQuery tile or a tile count. The remaining users of the fallback list (`SourceBrandPicker`, `brandOfConnector`, `ConnectorSelectField`,
   connector modals) do not touch BigQuery through it. `hel2181` already uses an owner. `FeatureFlagSeamSpec` follows the resolvers and fixtures.
7. **Specs.** The new `connector-registry` delta keeps the baseline requirement name and every scenario, and agrees with the
   `connector-brands` delta. No other spec is made false (`git grep` over `openspec/specs`). `openspec validate bigquery-source-flag --strict`
   reports the change valid.
8. **Ticket criteria.** 1: D1. 2: D3 to D6. 3: D3 plus the "Run" and "Kept" rows. 4: D2. 5: D8. 6: tasks 1.x. 7: no migration.

### Stated selection criterion

"`gcsSource` (HEL-564) is the pattern to copy." and "**Goals:** the acceptance criteria in `ticket.md`, with the smallest additive diff (HEL-568 edits the same files)."

### Prior change requests

- skeptic-design-1.md #1 (the rule): "**D7 says "no assertion changes" (and task 2.5 "no assertion changed"). That cannot hold, so an executor must break the rule or guess.** [...] State the rule precisely: set-up only where the flag can be turned on, and an exact, equally strict update where the assertion pins the flag set or the off list. List the sites"
  — RESOLVED. D7 now names three allowed kinds of change; tasks 2.5, 3.4 and C1 point at it.
- skeptic-design-1.md #1(a): "**Exact-value updates:** `FeatureFlagSheetsRoutesSpec.scala:57-66` [...] `:74` [...] Replace it with something as strict [...] Do not just delete the item. `FeatureFlagPayloadConsistencySpec.scala:45` [...] `connectorBrands.test.ts:17` [...] `AddSourceModal.brands.test.tsx:206` and `:212` [...] `e2e/hel2216-feature-flag-sheets-tile.spec.ts:49` and `:58`"
  — RESOLVED. D7 item 2 lists all of them with their values. Line 74 becomes `rest_api`, `csv`, `image` present and `bigquery` absent, which is stricter.
- skeptic-design-1.md #1(b): "**Set-up only (turn the flag on):** `AddSourceModal.brands.test.tsx:215` [...] `AddSourceModal.rowCapNotice.test.tsx`: `createBigQuery` renders with no user at all."
  — RESOLVED. D7 item 1 lists both.
- skeptic-design-1.md #1(c): "**"List loaded" waits that use the BigQuery tile:** `GcsSourceForm.test.tsx:170` and `sheetsClientGate.test.tsx:71` [...] The "no features object" row in `sheetsClientGate` cannot turn any flag on. Decide its replacement wait here. It must still prove that the server's list was applied before the absence check, or the test passes vacuously."
  — RESOLVED. D7 item 3 adds an unflagged `loaded_marker` brand to the mocked list. It has no `BRAND_FORMS` entry, so it needs no user flag,
  and it is not in the fallback list, so its tile shows only once the server's list is applied.
- skeptic-design-1.md #2: "**Add a `connector-registry` spec delta.** [...] Add a MODIFIED requirement: tiles follow the caller's brand list, 7 ungated kinds in that order, BigQuery next when its flag is on, fallback = the all-off list. Make the BigQuery-tile scenario conditional on the flag. List the capability in the proposal's "Modified Capabilities"."
  — RESOLVED. `specs/connector-registry/spec.md` does each of these; `proposal.md` lists the capability.

### Criterion drift

Unchanged: both sentences recorded in round 1 are still in `design.md`, word for word.

### Verdict: CONFIRM

### Non-blocking notes

- D7 item 3 should add the marker to the list only in the "absent" rows' mock, not to the shared `brands.json`, which the backend pins byte for byte.
- `useFeatureGatedBrands`'s own test for BigQuery must feed it a list that carries `bigquery`. The mock factory's default list does; `brands-off.json` will not.
- The comment above the fallback list in `connectorBrands.ts` and the two "8 fallback tiles" test titles should change with the values.
- `EngineSourceLoadOps` and the driver's class comment should say the gate exists, as the `gcs` ones do.
