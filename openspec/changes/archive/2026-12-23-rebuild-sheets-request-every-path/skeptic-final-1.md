## Skeptic Report — final gate (round 1, skeptic-final-1.md)

Reviewed cold at HEAD `975f27284261e5c58da4735694a22031f6b4a42c` (the merge of origin/main into the HEL-2227 work). The diff base, resolved
live by `resolve-review-base.sh`, is `c7a0af5c916a3242480075663b67e55d9300f3de` (origin/main, HEL-518). Scratch output from my runs is in
`/home/matt/Development/helio/.concertino/scratch/HEL-2227/skeptic-final/`.

### What I verified (with evidence)

**The merge.** Between the old base `8969f98fe` and the new base `c7a0af5c9`, main and this branch touch only one file in common:
`backend/src/main/scala/com/helio/domain/connectors/README.md`, and it is docs only. Main changed `openspec/specs/google-sheets-source/spec.md`
(HEL-518 blank cells, the refresh requirement). This change's delta MODIFIES only "Sheets source creation from a range". I compared that
requirement on HEAD with the delta: its scenarios are kept, and the text changes only by the HEL-2227 additions, so it does not clobber
HEL-518. No package lock changed since the lane's `npm ci`.

**AC1: one function, every path.** `SheetsRequestDerivation.scala` is the only caller of `GoogleSheetsSourceConfig.normalize`, which I
checked with `git grep -n "normalize("` over `backend/src/main/scala`. I re-derived the write and client-read paths myself from three greps:
`dataSourceRepo.update|updateConfigInternal`, `dataSourceRepo.insert`, and `.inferSchema(|ConnectionTest.run(`. Each path:
- **Create, inline-root create, dry run, proposal apply:** `SourceService.scala:151` -> `sheetsDerivation.derive`. These reach it through
  `createRest`/`dryRunRestSchema` from `PipelineRootWrites:71`, `PipelineRootDryRun:50` and `ProposalResolveOps:85`.
- **Config edit:** `SourceConfigEditService.planRest`/`planSheets` use `derivation.lookup`, `requireFlag` and `deriveFor`, all on the same
  instance.
- **Infer, test, and the assistant's test tool:** `SourceInferTestOps.scala:40,79`.
- **analyze-proposal inline connectorId root:** `PipelineProposalAnalyze.scala:326`.
- **Left alone, correctly:** refresh and preview of a STORED source use the stored config (`SourceRefreshPreviewOps`). That is the design's
  non-goal.
- **Not REST config writes:** the rename (`DataSourceService:220`, name only) and `RestSourceConnectorMigration:143`. Every other insert is
  CSV, binary or dataset.
- `connectorId` is `CreateOnly` on edit, so an edit cannot move a source off its Sheets connector.

**AC2 and AC3: flag gate intact, and a refusal never reaches the derivation.**
- `derive` and `planRest` both run the owner-scoped lookup, then `requireFlag`, and derive only on `Right(())`.
- The edit refuses with 403 before any parameter validation. `SheetsConfigEditDerivationSpec` covers this in two tests:
  - "403 not 400 for invalid parameters while the flag is off";
  - flag-off with config, schema and `updated_at` unchanged, and `seenPaths` empty.
- Infer, test and analyze have "403 FEATURE_OFF ... the stub receives zero requests" in `SheetsClientConfigDerivationSpec`.
- The old create semantics are preserved. The removed `normalizeForConnector` passed a non-Sheets connector through `normalize`, which
  returns its input unchanged; `derive` passes it through directly.

**Red first, and guards failable.**
- `78112640c` (red) precedes `1ee4826fb` (impl). Its `evidence/red-backend.txt` shows 17 failed and 3 green, and the 3 green are the
  labelled guards.
- I diffed the red test files from `78112640c` to HEAD. Only imports changed, plus a `runService` fixture field and the e2e screenshot
  block. No assertion was weakened.
- `evidence/mutations.md` names the file, line and red result for each of mutations 1-7. The evaluator ran an independent mutation too
  (`eval2-mutation-endpoint`).

**Re-run on the merged head** (`nice -n 19 sbt -J-Xmx3g`, `HELIO_TEST_JVM_XMX=2g`, lane `DATABASE_URL`; the specs use embedded Postgres):
- `com.helio.services.sources.*`: 70 suites, 688 passed, 0 failed (`sbt-sources.txt`). This includes `SheetsConfigEditDerivationSpec` 7/7,
  `SheetsClientConfigDerivationSpec` 13/13, `PlainRestEditGuardSpec` 2/2, `FeatureFlagSheetsReadSpec`/`RunSpec`,
  `ConnectorAuthChangeCredentialSpec` (HEL-2228), `GoogleSheetsSourceFlowSpec`, `GoogleSheetsRefreshSpec` and `SourceConfigEdit*`.
- `com.helio.services.pipelines.*`: 137 suites, 990 passed, 0 failed (`sbt-pipelines.txt`). This includes `SheetsRootWritePathsGuardSpec`
  and `ProposalReadLimitStatusSpec`.
- Routes, flag and connector specs: 45 suites, 480 passed, 0 failed (`sbt-routes.txt`). That covers `api.routes.googlesheets.*`,
  `api.routes.sources.*`, `SourceConfigEditRoutesSpec`, `FeatureFlagSeamSpec`, `FeatureFlagSheetsRoutesSpec`, `FeatureFlagWiringSpec`,
  `FeatureFlagPayloadConsistencySpec`, `ConnectorCredentialUseSpec` (HEL-2228), and `GoogleSheetsDriverReadSpec`/`ShapeAndGuardSpec`
  (which include HEL-518).
- Frontend jest (sources, connectors, googleSheets, editSettings): 101 suites, 920 tests, 0 failed. `EditSourceSettingsSheets.test.tsx`
  passed 10/10, and the `EditSourceSettings` + `rowCapNotice` suites (HEL-2225) passed 66/66.
- `npm run typecheck` 0. `eslint --max-warnings=0` on every changed frontend `.ts`/`.tsx` file: 0.
- e2e against the live lane backend (`e2e-backend.sh lane-start`, the C1 exception: flag on for the owner tier, lane DB), 1 worker: 10/10
  passed. That covers `hel2227-sheets-edit-range` (the form edits Range, and the lane DB's stored endpoint becomes `...!B2:E20`),
  `hel1907-edit-source-settings` (plain REST edit), `hel2216-feature-flag-sheets-tile`, and `hel2225-add-source-row-cap-notice` (7 tests).
  Output: `/home/matt/Development/helio/.concertino/runs/HEL-2227/evidence/.concertino/scratch/HEL-2227/skeptic-final/e2e.txt`.

**AC5: no drift, and repair as stated.**
- In `planSheets`, a patch that names neither `parameters` nor a derived key keeps the stored request. The tuning-only guard pins this:
  byte-identical, no fetch.
- A `parameters` patch derives the request and adds each derived key that differs from the stored row to `changed`. So a disagreeing row is
  repaired, re-inferred, and audited with `endpoint`; the "repair a disagreeing stored row" test covers it.
- A row whose stored request already matches gives no derived diff.
- Plain REST behaviour is unchanged, pinned by the `PlainRestEditGuardSpec` mutations.
- There is no migration.

**UI and design judgment (D8).** The screenshots are my own capture on the merged head (`HEL2227_SHOT=1`, 1280 px, both themes). I persisted
them, which overwrote the evaluator's same-named files; the sha256 values below are mine:
- light: `/home/matt/Development/helio/.concertino/runs/HEL-2227/evidence/e2e-evidence/HEL-2227/sheets-edit-light.png` (sha256 556f90d2…6470)
- dark: `/home/matt/Development/helio/.concertino/runs/HEL-2227/evidence/e2e-evidence/HEL-2227/sheets-edit-dark.png` (sha256 60e62ce0…af73)

What they show:
- The form uses the shared `FormField`/`TextField` and the existing `RestReadLimitsField` (rate limit hidden). It has no hardcoded styles
  and adds no new CSS.
- The connector row reads "Google Sheets (rest_api)", followed by Spreadsheet, Tab and Range, then the READ LIMITS section with Row cap and
  Max response bytes.
- No endpoint, method, query, headers, body or rate-limit controls appear.
- Spacing and type hierarchy match the REST form's rhythm, and both themes are at parity, with no broken contrast or layout.
- The loading state is a `role="status"` hint with Save disabled. It applies to REST only; SQL is never gated, and mutation-3 pins that.

### Verdict: CONFIRM

Every AC traces to code and to a test I re-ran green on the merged head. The flag gate runs before any derivation, write or read. HEL-2228,
HEL-2225 and HEL-2216 specs are green. The red tests were red first and were not weakened, and each guard is shown failable by a recorded
mutation.

### Non-blocking notes
- **Copy drift from the create form.** The edit form's hints differ from `GoogleSheetsSourceForm.tsx` (:264, :301) for the same fields:
  - Spreadsheet: "Paste the ID or the address of the spreadsheet." against "Paste the sheet's link or its ID.";
  - Range: "In A1 notation, for example A1:D10." against "The first row names the columns. ...";
  - Tab: no hint against the create form's "e.g. Sheet1" placeholder style.

  Aligning the copy with the create form would be a small polish.
- **Delta wording.** The delta drops the live sentence "the read-only pin still applies to whatever is stored". This is still true
  (`GoogleSheetsRequestGuard`) and harmless, but worth keeping in the archived spec.
- **Untested branches.** The evaluator's two optional test gaps remain: the non-UUID `lookup` branch, and analyze failing closed with a null
  `sourceService`.
- **Disclosed scope.** helio-mcp `updateDataSource` with a partial `parameters` map now gets a 400 naming the missing key. This is designed
  and disclosed; the PR should state it, as D3 says.
