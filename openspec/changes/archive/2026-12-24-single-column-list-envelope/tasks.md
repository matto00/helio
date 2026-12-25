## Standing Constraints

- [C1] Never read, search or print a secrets file (`.env*`, `.concertino.env`, `.claude/settings.local.json`) or dump an environment.
- [C2] Red first: run the new or changed assertions against unchanged production code and commit the raw runner output as `.txt` under `red-evidence/` before implementing; a check that passes from the start is labelled a guard and shown failable by a mutation.
- [C3] Runner output kept as evidence is written by the runner or a plain redirect, never retyped.

## 1. Red

- [x] 1.1 `SchemaJsonStreamSpec`: the create/config-edit cases expect `compactPrint` of the value with the source list emptied when `inferredSchema` is present; add the case "envelope absent, source list present" (a tuning-only edit), which keeps the list; keep the existing case with a full source list and an empty envelope list, now with both lists `[]`; the marker-shaped-name case gets the same new expectation; add a size assertion that the envelope holds each column name once
- [x] 1.2 Route-level, on the raw JSON body and validated against the JSON schema: a successful `POST /api/sources` for EACH of REST, SQL, BigQuery, GCS and S3 (red for each), a fetch failure, and the config edit, assert `source.inferredSchema` and `inferredSchema.fields` on the raw JSON body; an apply-proposal answer still carries `sources[].inferredSchema` (guard)
- [x] 1.3 Frontend: service tests for the REST, SQL, BigQuery, GCS and S3 creates and `patchSourceConfig` expect the returned `source` to carry the envelope's columns; one case without `inferredSchema` and one with a non-empty source list are left unchanged (guards)
- [x] 1.4 helio-mcp: `updateDataSource.test.ts` and one create tool assert the tool result lists the columns from the new fixture (guard)
- [x] 1.5 Save the raw red runs under `red-evidence/`

## 2. Backend

- [x] 2.1 `SchemaShells.created`: write the source with an empty list, and mark it for splicing only when `inferredSchema` is absent; update the doc comment and every stale comment that says the envelope carries the list twice (`SourceRoutes.scala` x2, `SourceConfigEditRoutes.scala:44`, `SchemaShells.scala:43`); adjust the pinned `SchemaShells.scala` line count in `StoredSchemaReadSiteSpec` deliberately if it moves
- [x] 2.2 `SourceRoutes.scala`: the BigQuery, GCS and S3 creates answer through `schemaHold` and `SchemaResponse(Created, SchemaShells.created(resp))`, by one private helper shared with SQL and REST
- [x] 2.3 Regenerate `shared-test-fixtures/source-config-edit/` through `SourceConfigEditRoutesSpec`; only `response-change-endpoint.json` may change

## 3. Frontend

- [x] 3.1 New `features/sources/services/createEnvelope.ts` helper; use it in the five create services and `patchSourceConfig`; type the optional `inferredSchema` on the create responses

## 4. Contract

- [x] 4.1 `create-source-response.schema.json`: description and `if`/`then`; show that a body with both copies is refused
- [x] 4.2 `.claude/skills/helio-api-contract/SKILL.md`: the config-PATCH entry and the HEL-2215 entry
- [x] 4.3 helio-mcp `CreateSourceResult` doc comment (comment only)

## 5. Proof

- [x] 5.1 Probe four helio-mcp versions against the new and the old answer (design D6); record in `measurements.md`
- [x] 5.2 Measure the envelope's bytes before and after on the Sleeper shape; record in `measurements.md`
- [x] 5.3 Mutations: restore the source marker, return one of the BigQuery/GCS/S3 creates to the plain format, drop the client helper, empty the list when `inferredSchema` is absent; each fails a named test
- [x] 5.4 Gates: lint, typecheck, format, schema drift, openspec hygiene, Scala quality, the full frontend and helio-mcp suites, the backend suite in shards, and the e2e specs hel1907, hel2225, hel2235, hel527 and hel568
