## Standing Constraints

## 1. Re-derive the path list

- [x] 1.1 Grep for every Sheets derivation and every REST source config write or client-config read (`git grep -n -E "normalize|validateRestCreate|RestApiConfigPayload.toDomain\(|SourceConfigValidation.rest\(|testRest|inferRest|dataSourceRepo\.(insert|update)|updateConfigInternal" -- backend/src/main/scala`); record the list with file:line in `paths.md` in this change dir, including analyze-proposal's error channel (D4); add any path design.md's table misses and tell the orchestrator

## 2. Red first (commit before any implementation)

- [x] 2.1 Config edit (new backend spec file(s), each under ~400 lines), RED: range change stores and requests the derived endpoint and re-infers; endpoint / method / queryParams / rootSelector differing from the derived value -> 400 naming the key with the actionable text, row unchanged; disagreeing stored row + `parameters` patched with its stored value -> repaired, re-inferred, audit names `endpoint`; invalid merged parameter -> 400 naming it, nothing written; flag off -> 403 FEATURE_OFF with config, schema and updated_at unchanged; flag off WITH invalid parameters -> 403 not 400 (proves no derivation); flag off with `rowCap: 25001` -> 400 (step-1 validation runs first, D2 order — label this one a guard if it is green today)
- [x] 2.2 Infer and test (connectorId Sheets config), RED: disagreeing endpoint -> the stub Sheets server received the derived path; invalid parameter -> 400 naming it; flag off -> 403 FEATURE_OFF with the refusal message asserted and the stub received zero requests
- [x] 2.3 analyze-proposal inline Sheets root, RED: the same three as 2.2
- [x] 2.4 Null `connectorRepo`, RED: edit / infer / test with a `connectorId` config -> the curated 400, nothing written or read (D1); then fix every test wiring that relied on the null repo (known: `SourceConfigEditReinferSpec.scala:59`; find the rest by grep), wiring only, no assertion change, listed in `paths.md` and the PR
- [x] 2.5 Frontend jest, RED: a Sheets source's Edit settings shows Spreadsheet/Tab/Range and no derived controls; editing Range sends `parameters` as the whole stored map with `range` replaced and shows the re-detect confirmation; a 400/403 server message shows in the error slot; Sheets detection is by connector config (`authType` oauth2 + `oauthProvider` google_sheets), not `brandOfConnector`; while connectors are loading the form shows a loading state with no request controls and Save disabled; an unparseable Spreadsheet value is a field error and nothing is sent
- [x] 2.6 e2e (flag on via `registerSheetsOwner`, lane DB exported, the hel514 specs' Google stub): edit the range in the form, then GET the source and assert the stored endpoint is the derived one for the new range. RED today
- [x] 2.7 Run the red files in full, save the runner output verbatim as `.txt` under this change dir's `evidence/`, and commit it before any implementation
- [x] 2.8 GUARDS (green today, labelled as guards in the spec and in evidence, each shown failable by a recorded temporary mutation, then reverted): Sheets tuning-only (rowCap) edit byte-identical with no fetch; plain REST rowCap-only and endpoint-only edits keep today's changedKeys and fetch behaviour; create, inline-root create, proposal apply, inline-root dry run store/read the derived request

## 3. Implementation

- [x] 3.1 Add `SheetsRequestDerivation` (D1), moving `normalizeForConnector` into it verbatim, failing closed on a null repo; `validateRestCreate` calls it; pass it explicitly (non-null) to every caller
- [x] 3.2 Config edit: flag check on every Sheets config edit, derived-key 400 (merged-payload comparison), derivation when parameters or a derived key is named, tuning-only untouched (D2); changed/shaping per D3
- [x] 3.3 `inferRest`, `testRest`, `PipelineProposalAnalyze` call it (D4); analyze fails closed if no derivation is wired
- [x] 3.4 Grep proves `GoogleSheetsSourceConfig.normalize` has exactly one caller (`SheetsRequestDerivation`)
- [x] 3.5 Frontend Sheets branch of the Edit settings form (D8), following DESIGN.md (tokens, shared form components)
- [x] 3.6 Update the Sheets section of `backend/src/main/scala/com/helio/domain/connectors/README.md` and `.claude/skills/helio-api-contract/SKILL.md` for the new 400/403 on the config edit and infer/test/analyze

## 4. Verification

- [x] 4.1 Red tests green; guards green
- [x] 4.2 Regression set green (design.md D6), including frontend `editSourceSettings.test.ts` and `EditSourceSettings.test.tsx`
- [x] 4.3 Full backend `sbt testFull` in shards that each finish under the tool timeout; frontend jest (3 workers), lint, typecheck, format
- [x] 4.4 UI check on dev port 7659 in both themes against the running app (Sheets Edit settings form)
- [x] 4.5 No file this change creates or grows is past ~400 lines
- [x] 4.6 `files-modified.md` lists every changed file
