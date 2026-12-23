## Skeptic Report — final gate (round 1, skeptic-final-1.md)

Reviewed HEAD: `d637204398f19927e34e95564171de989a519c6e`. Diff base resolved live with `resolve-review-base.sh`:
`2b4ea63ee07ee109874fe93cad52d00b0d5b25a7` (exit 0). Commits: `39b4719ea` (red: tests + evidence), `d63720439` (fix).

### What I verified (with evidence)

- **Scope / C1 (read side only).** `git diff --stat 2b4ea63ee...HEAD` touches under `backend/src/main` only
  `domain/connectors/RestRowShape.scala` (+11/-3) and `domain/connectors/README.md` (+2/-1). No change to
  `GoogleSheetsSourceConfig`, the request builder, config PATCH, inline roots, proposals, persistence
  (`SchemaInferenceFacade`, `DataSourceResponses`), migrations or any feature-flag code. Tab stays required.
- **The rule is correct and confined to header_row rows.** `RestRowShape.blankAsNull` (lines 87-90) maps exactly
  `JsString("")` to `JsNull`, and it is called only in `shaped` (line 82), which runs only from `headerRow` (line 54)
  after `bounded(...)` (column count, names, same-hash, cells, text) and `cellLists(...)` succeed. Header names go
  through `names`/`name` (lines 92-120), untouched, so a blank header is still refused. A source without `rowShape`
  never enters `RestRowShape` (`RestRootSelector.scala:58`). No new allocation (returns the shared `JsNull`).
- **The fix reaches inference, preview and run reads.** `git grep` shows the only row seams are
  `RestRootSelector.read` (inference via `RestSchemaInference.scala:22`, preview via `RestApiConnectorDriver.scala:171`)
  and `RestRootSelector.bounded` (run reads, `RestApiConnectorDriver.scala:275`), both ending in `RestRowShape.rows`.
- **Red evidence is real.** `red-unit.txt:326-344`: 4 failures on base code, e.g.
  `Map("n" -> (StringType, false), ...) was not equal to Map("n" -> (IntegerType, true), ...)`.
  `red-service.txt:257-276`: 1 failure, `("n", "string", false)` vs `("n", "integer", true)`. The red commit
  `39b4719ea` contains only tests and openspec files (no `src/main`), so these runs are the same test bytes against
  pre-fix code, i.e. the "revert the fix" mutation.
- **Guards would catch plausible regressions.** Failed-read guard: `SourceRefreshPreviewOps.refreshRest` (lines 55-70)
  returns `Left` before `upsertInferredSchema`; the test asserts the stored schema stays `a -> integer` after a 500, so
  any write on the failure path (empty or new schema) would fail it. Refresh-in-place asserts stored fields change and
  `COUNT(*) FROM data_sources` is unchanged. Empty range asserts stored schema `Vector.empty`. Tab test asserts 400
  `BadRequest` naming `tab` and no row saved. No-rowShape test pins that plain REST keeps `""`.
- **Feature-flag gate intact.** Tests use `FeatureFlagTestSupport.sheetsOn` / `sheetsOnGate`; no gate code in the diff.
- **Gates re-run myself.** `nice -n 19 sbt -J-Xmx3g "testOnly RestRowShapeBlankCellsSpec GoogleSheetsRefreshSpec
  *GoogleSheets* *RestRowShape* *HeaderRowLimitRoutesSpec *FeatureFlagSheets*"` with `HELIO_TEST_JVM_XMX=2g` and the
  lane DATABASE_URL: exit 0, `Tests: succeeded 199, failed 0`; all 13 new tests listed as passing (run output lines
  12912-12918 and 14488-14496). Persisted: ref=/home/matt/Development/helio/.concertino/runs/HEL-518/evidence/.concertino/scratch/HEL-518/skeptic-final-run.txt
- **No fixture depends on the old behaviour.** `git grep` over `e2e` and `backend/src/test` finds no header-row
  fixture with an interior `""` other than the new specs.
- **File sizes** under 400 (RestRowShape 122, new specs 62 and 174). Spec delta states the rule on the shape and
  adds the refresh requirement with scenarios matching the tests.
- **AC trace:** AC1 -> blankAsNull + unit/service tests; AC2 -> mixed-type parity test (same `inferSchemaFromRows`);
  AC3 -> refresh/failed-read tests; AC4 -> tab + empty-range tests; AC5 -> no config/request/migration change;
  AC6 -> flag via test support only; AC7 -> mapping only after the bounds, no allocation.
- UI review: N/A (no frontend, route or schema change). No servers started.

### Verdict: CONFIRM

### Non-blocking notes

- The mixed-type parity test is a weak guard by construction (both sides go through the same engine on equal row
  objects); it catches only a future bespoke coercion in `RestRowShape`, which is what the AC asks for.
- Agree with the evaluator: the failed-read test could also assert the message does not echo the stub body, and the
  refresh test could assert on the returned `DataSource`, not only `isRight`. The echoed-body point is the known
  pre-existing follow-up, not caused by this diff.
- Commits used `-n` for the CON-313 rendered-script eslint failure; it must be disclosed in the PR body.
