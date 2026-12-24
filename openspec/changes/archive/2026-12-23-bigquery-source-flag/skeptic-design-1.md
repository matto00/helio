## Skeptic Report — design gate (round 1, skeptic-design-1.md)

Reviewed at HEAD 33b8fb18a42ce782f08d3cf7f3623eda7dee9ca6 (planning artifacts uncommitted). `prior-reports.sh` answered `READY count=0`.

The design of the feature itself is sound. It is refused on two narrow points in the artifacts: the test plan states a rule it cannot keep, and one
spec that this change makes false has no delta.

### What I verified (with evidence)

1. **One gate covers every read: true.**
   - The only `new BigQueryReader` in `backend/src` is `BigQueryConnectorDriver.scala:161`, inside `withReader`. That reader makes every BigQuery
     request, and `accessToken` is called only there.
   - `loadKey` is called only through the `keySource` closures that `withReader` runs.
   - The callers are `SourceBigQueryOps` (create through `CreateSourceEnvelope.build`, infer, test, refresh, preview) and `EngineSourceLoadOps:142`.
     The engine is given the driver by `PipelineRunService:132` and `SourceSampleService:65`.
   - Production builds one driver (`ApiRoutesPipelineWiring:98`).
   - Query mode, table mode, the dry run and `tableCheck` are all inside the body.
   - The draft-preview engine (`ApiRoutesPipelineWiring:296`) has no BigQuery driver and its loaders are never reached. A draft reads through `/sample`.
   - No dataset or table listing route exists.
2. **Nothing is lost with the flag off: true.**
   - `PipelineRunTerminalWrites.executeRunFailure` writes only the run row, the last-run fields and assertions. It does not touch snapshots.
   - `refreshBigQuery` writes a schema only on `Right`.
   - `EngineSourceLoadOps:143` already turns a limit error into `SourceReadLimitException`.
   - Rename (`DataSourceService:214`) and delete (`DataSourceWriteOps`) do not go near the driver. The key is deleted by kind.
   - Config edit already refuses BigQuery with a 400, so moving that case before `plan` changes nothing when the flag is on.
3. **Differences from gcs: handled.**
   - `BRAND_FORMS.bigquery` with no `Form` works. `useFeatureGatedBrands` reads only `.feature`. `configureFooter` already excludes
     `sourceType === "bigquery"`. The by-kind chain still renders `BigQueryForm`.
   - The fallback list and `brands-off.json` both contain BigQuery today, as D6 says.
4. **Proof plan: every row labelled red can go red on ungated code, and each mutation reaches its test.**
   - Dropping `whenOn` with an unparseable key gives 400 instead of 403.
   - "The same 400 on" and "Kept" are guards.
   - `FeatureGate.decide` returns `None` on a failed lookup, so fail closed is real.
5. **Tests that assume BigQuery is on: the plan is incomplete, and one rule in it is false.** See change request 1.
6. **Specs:** `git grep "Google BigQuery" openspec/specs` hits `connector-registry/spec.md:78-100`, which has no delta. See change request 2.
7. **Files near the size limit:** `SourceReadLimits.scala` 393 lines, `AddSourceModal.tsx` 386, `ApiRoutesPipelineWiring.scala` 344. All fit.
   No migration is needed.

### Stated selection criterion

"`gcsSource` (HEL-564) is the pattern to copy." and "**Goals:** the acceptance criteria in `ticket.md`, with the smallest additive diff (HEL-568 edits the same files)."

### Verdict: REFUTE

### Change Requests

1. **D7 says "no assertion changes" (and task 2.5 "no assertion changed"). That cannot hold, so an executor must break the rule or guess.** D6 and D7
   themselves (dropping the tile from the off list, and making the `sheetsOff` resolver set `bigquerySource=none`) make existing assertions false.
   None of these files is named in the plan. State the rule precisely: set-up only where the flag can be turned on, and an exact,
   equally strict update where the assertion pins the flag set or the off list. List the sites:
   - (a) **Exact-value updates:**
     - `FeatureFlagSheetsRoutesSpec.scala:57-66`: the six `/me` maps gain `bigquerySource`.
     - `FeatureFlagSheetsRoutesSpec.scala:74`: `off should contain allOf ("rest_api", "csv", "bigquery")` is now wrong. Replace it with something as
       strict, for example another ungated brand plus `should not contain "bigquery"`. Do not just delete the item.
     - `FeatureFlagPayloadConsistencySpec.scala:45`: the expected map.
     - `connectorBrands.test.ts:17`: `["gcs", "google_sheets"]` gains `"bigquery"` first.
     - `AddSourceModal.brands.test.tsx:206` and `:212`: 8 fallback tiles become 7.
     - `e2e/hel2216-feature-flag-sheets-tile.spec.ts:49` and `:58`: `toEqual` on `features`.
   - (b) **Set-up only (turn the flag on):**
     - `AddSourceModal.brands.test.tsx:215`: `renderWithSheetsOn` gives only `googleSheets`.
     - `AddSourceModal.rowCapNotice.test.tsx`: `createBigQuery` renders with no user at all.
   - (c) **"List loaded" waits that use the BigQuery tile:** `GcsSourceForm.test.tsx:170` and `sheetsClientGate.test.tsx:71` do
     `await findByRole("radio", { name: "Google BigQuery" })`, then assert that the gated tile is absent.
     - The `false` rows can add `bigquerySource: true`. That also makes the wait stronger: the tile is in the fallback list today, so it proves nothing.
     - The "missing" rows (`{}`) stay faithful with only `bigquerySource: true`, because the flag under test is still missing.
     - The "no features object" row in `sheetsClientGate` cannot turn any flag on. Decide its replacement wait here. It must still prove that the
       server's list was applied before the absence check, or the test passes vacuously.
2. **Add a `connector-registry` spec delta.** Requirement "SourceTypeToggle renders from the registry" (`openspec/specs/connector-registry/spec.md:78-100`)
   says the picker SHALL render 8 tiles, the last being "Google BigQuery", and its scenario says "exactly 8 tiles ... Google BigQuery" once the list has
   loaded. It also says the fallback list SHALL be identical to the brand registry's current entries. After this change the default user sees 7
   tiles, and the new `connector-brands` delta says the fallback equals the all-off list, so the two specs would contradict each other. Add a MODIFIED
   requirement: tiles follow the caller's brand list, 7 ungated kinds in that order, BigQuery next when its flag is on, fallback = the all-off list. Make the
   BigQuery-tile scenario conditional on the flag. List the capability in the proposal's "Modified Capabilities".

### Non-blocking notes

- **No Google call from the "Wiring" test.** Through the real routes the driver uses google-auth's own transport. On ungated code (the red run) and
  under the always-on mutation, a stored source with a decryptable, well-formed key would call `oauth2.googleapis.com`. Seed the source with a missing
  credential: ungated it answers `502` "key is missing" against the expected `422`, so it is still red and never leaves the machine.
- **`None` from the gate.** `UnavailableMessage` is not a limit error, so BigQuery preview and refresh answer `502` (`connectorFailure`), where gcs answers
  `422`, and a run logs the generic "Pipeline execution failed". That is acceptable, but say it in D3, because it differs from the gcs pattern. Note
  also that a gate future that fails, rather than answering `None`, gives "BigQuery read failed" through the `recover`.
- **Preview, sample and run text is prefixed** with `Source "<name>": ` (`namedConnectorFailure`, `forSource`). Only refresh returns the bare message.
  Assertions should expect that, and the delta's "`422` with ..." scenario should be read as "contains".
- **Task 1.1 is not fully inert.** Adding the flag to `FeatureFlags.all` changes `/me` at once, so the seam and `/me` specs fail for that reason too.
  Keep that apart from the per-gate red evidence.
- **The draft wording in the Context table** is loose: a draft reads through `/sample`, not through the draft-preview engine.
- `hel2181-add-source-brand-tiles.spec.ts` already registers an owner and keeps its 10 tiles. Its header comment should also name `bigquerySource`.
