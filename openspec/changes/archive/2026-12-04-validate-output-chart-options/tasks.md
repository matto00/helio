## Standing Constraints

- [C1] Seam and guard tests must not be tautological: each seam half drives the real controls or the real route (never seeds state from the fixture and checks pass-through), and any test that cannot be red is labelled a guard and proven failable by a recorded mutation.

## 1. Probe and red (before any implementation)

- [x] 1.1 Grep every `chartOptions` writer (frontend, helio-mcp, e2e, shared-test-fixtures, backend prompts/tests) and every Output config write path incl. the three exempt restore paths (design Context); record with file:line in `evidence-writers.txt`; escalate any key outside D1
- [x] 1.2 Live red probe on the lane backend: POST /api/pipelines/:id/outputs and PATCH /api/outputs/:id with `chartOptions.bar.stacked` both answer 2xx today; record request/response (no secrets) as committed `.txt` evidence
- [x] 1.3 Write the new backend route spec(s) and rules spec (task 4.x) first, run them, and commit the red output as `.txt` before implementing

### Backend

- [x] 2.1 Add `ChartOptionsRules` (domain/panels) with the D1 table, D3 path tolerance and D4 messages; verify by the rules spec
- [x] 2.2 Call it from `OutputConfigValidation.validate` in place of `validateBinCount` (binCount takes the D4 message shape); verify the existing binCount tests stay green
- [x] 2.4 Rewrite `OutputRoutesSpec.scala:514-525` to valid keys per design D2a (stated contract change, still proves shallow replace); verify it fails red against the new validator with the old payload first
- [x] 2.3 Generate the `KeysDoc` chartOptions sentence from `ChartOptionsRules`; verify by a KeysDoc test

### Contracts and helio-mcp

- [x] 3.1 Type `chartOptions` in the three Output request schemas (D5); verify by the schema seam spec and the schema-drift check
- [x] 3.2 Document the accepted shape in helio-mcp `outputsDocs.ts`; verify `toolDescriptionCap.test.ts` and HEL-1959's moved-guidance tests pass
- [x] 3.3 Add `shared-test-fixtures/chart-options/editor-full.json` and `enums.json` (D6)

### Tests

- [x] 4.1 Rules spec: every accepted key/value, every rejection path, null handling, no value echoed, unsafe key placeholder, did-you-mean
- [x] 4.2 Route spec (NEW file): create, PATCH, single-call pipeline create, patch-set output create/update, draft save each reject `chartOptions.bar.stacked` with 400 naming the path
- [x] 4.3 Stored-row spec: a row written directly to the DB with unknown keys survives GET, rows, panel read and a non-chartOptions PATCH; the three D3 PATCH cases behave as specified
- [x] 4.4 Seam tests (D6): frontend jest sets every option via real controls with user events and compares the saved chartOptions to `editor-full.json`, and checks select option values against `enums.json`; backend: `editor-full.json` passes a real create route, `enums.json` equals the rules, schema-vs-rules spec
- [x] 4.5 GUARD (cannot be red; label it so): `buildChartOption` output with extra unknown chartOptions keys equals the output without them; prove failable by a mutation (renderer throws on an unknown key)
- [x] 4.6 Mutations, each run and recorded red then restored: drop one key from the allowed set; skip the check on one write path; disable D3 tolerance; echo the value in a message
- [x] 4.7 Gates: full affected backend spec files in shards under the timeout, frontend jest/lint/typecheck, helio-mcp tests; evaluator live check of a dashboard rendering the directly-written row
