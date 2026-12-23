## Evaluation Report — Cycle 1 (evaluation-1.md)

Reviewed HEAD: `d637204398f19927e34e95564171de989a519c6e`. Diff base resolved live: `2b4ea63ee07ee109874fe93cad52d00b0d5b25a7` (origin/main).
Commits: `39b4719ea` (red run: tests and evidence only) and `d63720439` (fix).

### Phase 1: Spec Review — PASS

- AC1 (blank interior cell -> null, ragged/trailing, nullable where reported, stored field asserted by type): met.
  `RestRowShape.blankAsNull` (RestRowShape.scala:87-90), applied per cell in `shaped` (line 82). Unit tests in
  `RestRowShapeBlankCellsSpec` cover interior `""`, whitespace kept, ragged/trailing/past-header, all-blank row, blank header
  still refused, nullable integer inference, and no-`rowShape` keeps `""`. End to end in `GoogleSheetsRefreshSpec:118-128`
  (create `inferredSchema` integer + nullable, stored `integer` before and after refresh, preview value `null`).
- AC1 red first: verified. `git diff 39b4719ea d63720439 -- backend/src/test` is empty, so the committed red runs ran the
  exact tests that now pass, against base main code. `red-unit.txt` is raw sbt output (4 failed: lines 326-335, e.g.
  `Map("n" -> (StringType, false), ...)`); `red-service.txt` is raw sbt output (1 failed: lines 257-258, `("n", "string", false)`).
  The red run also serves as the "revert the fix" mutation: the same test bytes fail on the pre-fix code.
- AC2 (mixed type through the shared inference): `RestRowShapeBlankCellsSpec:51-54` compares the header-row inference with the
  REST-objects inference of the same values through `SchemaInferenceEngine.inferSchemaFromRows`. The connector does no coercion of its own.
- AC3 (refresh in place, failed read keeps the schema): `GoogleSheetsRefreshSpec:132-152`. `SourceRefreshPreviewOps.refreshRest`
  returns `Left` before any write, so the guard pins real behaviour.
- AC4 (tab required, empty range): `GoogleSheetsRefreshSpec:154-173`. The owner's ruling (empty range on refresh stores an empty
  schema) is pinned.
- AC5 (backward compatible): no config, migration or request change. Only the read result of `""` cells changes.
- AC6 (feature flag): the tests use the existing `FeatureFlagTestSupport.sheetsOnGate`/`sheetsOn`. No gate code changed.
- AC7 (header-row bounds first): `blankAsNull` runs only inside `shaped`, which `headerRow` calls only after
  `bounded(...)` and `cellLists(...)` succeed (RestRowShape.scala:51-54). It allocates nothing new and returns the shared `JsNull`.
- Tasks 1.1-3.7 are all ticked, and each matches the implementation.
- C1 (read side only): `git diff --stat` under `backend/src/main` is RestRowShape.scala (+11/-3) and README.md (+2/-1) only.
  There is no change to GoogleSheetsSourceConfig, the request builder, PATCH, inline roots, proposals or persistence. The tab stays required.
- Spec delta: MODIFIED "Header-row row shape" keeps every base scenario (checked by diffing against
  `openspec/specs/google-sheets-source/spec.md:88`). ADDED "Sheets source refresh" does not duplicate an existing requirement.
- No scope creep. No regressions found (see Phase 2 runs).

### Phase 2: Code Review — PASS

Gates I ran myself in WORKTREE_PATH. Backend only: the diff has 0 `.ts/.tsx/.js/.cjs` files, so the frontend gates are not
triggered. Every sbt run used `nice -n 19 sbt -J-Xmx3g` with `HELIO_TEST_JVM_XMX=2g` and the lane DB URL exported.

- `testOnly *GoogleSheets* *RestRowShape* *HeaderRowLimitRoutesSpec *FeatureFlagSheets*`: **199/199 passed**, exit 0. This
  matches the executor's claim.
- Wider shard `testOnly com.helio.domain.connectors.* *RowCap* *SourceServiceInferAndRefreshSpec *DataSourceServiceRefreshAndTextSpec *SchemaInference* *NewConnectorInferenceSpec *RestApiConfig*`:
  1680 passed, 1 failed, 3 canceled (the canceled tests are evidence tests gated by an environment variable). The failure was `SqlHostSeamSpec` mysql (a):
  `java.net.BindException: Address already in use` in `AcceptRecordingListener` (a test listener port collision on a shared
  desktop, on the SQL driver path, which this diff does not touch). A rerun of `SqlHostSeamSpec` alone passed 10/10. This is not a finding.
- I did not run full `sbt testFull`. The lane brief requires named-spec shards under the 600 s tool limit, so the two shards
  above (1880 tests) cover every spec that references RestRootSelector/RowShape/header_row plus all of domain.connectors,
  row-cap, refresh and inference.
- Pre-commit hook steps, each run separately (TMPDIR in the session scratchpad): every step exits 0 except `npm run lint`.
  Lint fails with 34 errors, all in gitignored rendered `scripts/concertino/**/*.cjs` (`.gitignore:111`, 0 tracked files there).
  `npm test` (jest) was not run because the diff has no JS/TS. So the executor's `git commit -n` justification is verified, and
  both commit messages disclose it (CON-185). It must still be disclosed in the PR body.
- File sizes: RestRowShape.scala 122, RestRowShapeBlankCellsSpec.scala 62, GoogleSheetsRefreshSpec.scala 174 (all under 400).
  `check:scala-quality` passes.
- DRY/readability/modularity: a single small private function with a clear name and comment. The tests reuse the
  existing stub/testsupport helpers.
- Security: the failed-read path still passes through `SourceReadRefusal.connectorFailure`. No new input surface.
- No dead code, TODOs or over-engineering.

### Phase 3: UI Review — N/A

No `frontend/**`, `ApiRoutes.scala` or `schemas/**` change. The only `openspec/specs/**` change is the spec delta inside the
change directory, and the API shape does not change. No servers were started.

### Overall: PASS

### Change Requests

None.

### Non-blocking Suggestions

- `GoogleSheetsRefreshSpec.scala:143-152` (failed read; the stub body `boom-secret` is set at line 146): add
  `message should not include("boom-secret")` so that the "curated" half of the AC is asserted, not only the status code.
- `GoogleSheetsRefreshSpec.scala:132-141` (the "Refresh replaces the schema" scenario says refresh *answers* the source with the
  new fields): assert on the returned `DataSource`'s schema, not only `isRight`.
- `GoogleSheetsRefreshSpec.scala:62`: the stub-server bind line is about 250 characters. Splitting it would read better.
  This is not a mechanical violation, since scala-quality passes.
- I did not repeat the executor's "write before read check" mutation of `refreshRest`. By reading the code, the failed-read test would catch
  a write of any schema on `Left`.
- The existing PENDING_FOLLOWUP_TRIAGE (REST/Sheets stored schema records no nullability, design D3a) stays for Delivery triage.
