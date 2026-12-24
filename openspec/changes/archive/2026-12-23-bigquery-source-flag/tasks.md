## 1. Red first

- [x] 1.1 Add only the inert declarations the tests need to compile (flag, messages, refusal, ignored `ownerGate`)
- [x] 1.2 Backend: write the failing specs for every row of the proof plan (driver, service, config edit, routes, runs, brand, readiness, limit class)
- [x] 1.3 Frontend: write the failing jest tests (picker off/missing/on, fallback list against `brands-off.json`)
- [x] 1.4 helio-mcp: tests that create and config update relay `403 FEATURE_OFF` with no retry (guards: label them so)
- [x] 1.5 Save the runner's own red output as `.txt` under `red-run/` and commit it before any gate is written

## 2. Backend

- [x] 2.1 Declare `bigquerySource` and its readiness (D1, D2)
- [x] 2.2 Gate every read in `BigQueryConnectorDriver.withReader` and pass the process gate in the wiring (D3)
- [x] 2.3 Gate create, infer, test and config edit (D4, D5)
- [x] 2.4 Tie the `bigquery` brand to the flag (D6)
- [x] 2.5 Update the existing backend tests exactly as D7 lists them (set-up, or an exact and equally strict value)

## 3. Frontend, e2e and fixtures

- [x] 3.1 `brandForms.ts`, `AddSourceModal.tsx` and the fallback list (D6)
- [x] 3.2 Update `shared-test-fixtures/feature-flags/` (`me-*.json`, `brands-off.json`)
- [x] 3.3 `scripts/e2e-backend.sh` turns the flag on for the owner tier; the BigQuery e2e specs use an owner-tier user
- [x] 3.4 Update the existing frontend and e2e tests exactly as D7 lists them; name `bigquerySource` in the `hel2181` spec header
- [x] 3.5 e2e: a free user sees no BigQuery tile, an owner-tier user does, and a free user's create is `403 FEATURE_OFF`

## 4. Docs

- [x] 4.1 `docs/feature-flags.md`, the connectors README, and the API-contract and env-vars skills
- [x] 4.2 The MCP tool description (D8)

## 5. Verification

- [x] 5.1 Run each mutation in the proof plan, record the failing test, restore the code
- [x] 5.2 Run the changed specs whole, then lint, typecheck, format, jest, helio-mcp tests, sbt shards and the changed e2e specs
- [x] 5.3 No file created or grown past about 400 lines; no migration added

## Standing Constraints

- [C1] Existing tests change only in the three ways design.md D7 lists; no assertion is loosened, removed or skipped
