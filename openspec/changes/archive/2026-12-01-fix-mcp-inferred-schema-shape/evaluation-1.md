## Evaluation Report — Cycle 1 (evaluation-1.md)

Reviewed commit: ea58c85804a87ecb9eed98b32ffbbd4c8b77b87d. Diff base resolved live: 42b7a143d56f0028db888c067187bfab73022c78.

### Phase 1: Spec Review — PASS
Issues: none

- AC1 (probe each type): `evidence/probe-inferred-schema.md` records 9 create attempts against the lane backend. All 8 named types are covered, plus an extra rest_api with an empty schema. 7 types were created and every one lists `inferredSchema` as a JSON array; none is an object and none is absent. `sql` is recorded as "not created" with its exact error (`400 Egress refused: Host 'localhost' resolves to a disallowed address`) and its protocol variant. `static` was tried on its own and is recorded as an alias that lists as `dataset`. The raw list body is included. The gate in design Decision 1 therefore leads to a helio-mcp-only fix with no escalation, which is the path taken.
- AC2 (fix the wrong side, keep goldens consistent): the fix is in helio-mcp `types.ts`/`context.ts` only. `git diff --exit-code 42b7a143d HEAD -- helio-mcp/src/__golden__ helio-mcp/src/helioApi.ts` is empty, so the goldens are byte-identical and `helioApi.ts` (the HEL-547 region) is untouched.
- AC3 (seam test over a backend-generated fixture): `InferredSchemaSeamSpec` writes the fixture and `inferredSchemaSeam.test.ts` reads it. The helio-mcp test only substitutes placeholders and does no reshaping. Its expectations come from the fixture, with non-empty guards. Mutations were re-run independently (Phase 2).
- AC4 (before/after, concise and full): four files are present. Before shows 0 / `[]` for all 8 sources. After shows counts that match the probe (4, 2, 6, 6, 0, 4, 2, 3), and the evidence contains no ids or secrets.
- Tasks 1.1 to 4.6 are all done and match the diff. There is no scope creep: no frontend, backend production code or schema file changed. The spec delta matches the implemented behaviour.
- Standing constraint C1 is honoured. The fixture is the paged envelope `{items,total,offset,limit}` built as `PagedResult(sources.map(DataSourceResponse.fromDomain), …)`. That is the same expression as `DataSourceRoutes.scala:141`, serialised through `PaginationProtocol`'s paged format via the `JsonProtocols` mixin. It is not `DataSourcesResponse`. The helio-mcp side substitutes placeholders only.
- The red run could not be committed separately because the hook runs jest. It is committed as `red-seam-test.txt` inside the fix commit and also kept in evidence, which lane C12 allows.

### Phase 2: Code Review — PASS
Gates, all fresh runs in WORKTREE_PATH:
- `npm run lint`: exit 0.
- `npm run format:check`: exit 0.
- helio-mcp `npm run typecheck`: exit 0.
- Root `npx jest --maxWorkers=3` (includes helio-mcp): 94 suites and 1029 tests passed.
- Backend: `sbt -J-Xmx3g "testOnly *InferredSchemaSeamSpec *PagingSeamSpec"` passed 8/8, and InferredSchemaSeamSpec's 3 cases ran. I used testOnly instead of the full `testFull` because lane C5 forbids an unsharded testFull. The only backend change is this new test spec, with no production code.
- `node scripts/check-scala-quality.mjs`: clean (soft warnings only, all in existing files).
- No frontend file changed, so the frontend gates are not triggered.

I re-ran the mutations myself in a throwaway detached worktree at ea58c858, since removed. Each one is red:
- M1, reading `.fields` again (a type-clean cast): seam test 2 failed (full, concise).
- M2, fixture `inferredSchema` emptied: 3 failed.
- M3, dropping the `{name,type}` `.map`: seam test full mode failed, plus the existing context.test case.
- M4, an extra one I added (fixture rewritten into the create-envelope `{fields}` shape): 4 failed.

The executor's `mutation-transcript.txt` agrees with my results.

Drift detection on the backend side: the spec compares the committed fixture with the live output of the real formatters as parsed JSON (`fx shouldBe produced`). Any change to the list wire shape, such as `fromDomain` or the paged format starting to emit an object, therefore fails the server half. The client half fails on any change in how helio-mcp reads the field. Each item is also validated against `sources/data-source.schema.json`.

Domain-object fidelity: the sources are built in memory (`CsvSource`, `DatasetSource`, `TextSource`), not through the repository. Design Decision 4 explicitly allows this construction. It goes through the same `fromDomain` the route uses, and the array shape it pins is the same as the live probe's. Two field values differ from what the probe saw on a newly created source; neither affects the shape this seam pins. See the suggestions.

Code quality: the `context.ts` change is one line. The types are split, not merged, as Decision 2 requires. The doc comments are corrected. The defensive `?? []` is documented and covered by a test. I found no dead code, no TODO, and no inline FQNs.

Issues: none blocking.

### Phase 3: UI Review — N/A
No file under `frontend/**`, `ApiRoutes.scala`, `schemas/**` or `openspec/specs/**` changed. The spec delta is under the change directory.

### Overall: PASS

### Change Requests
none

### Non-blocking Suggestions
- `InferredSchemaSeamSpec.scala`, CsvSource fields: they use `SchemaField(name, type)` with `nullable = None`. That takes the CSV legacy default (`legacyNullable = true`), so the fixture shows `nullable: true`. A newly created CSV source records `nullable` and listed `false` in the probe. Setting `nullable = Some(false)` on these fields would make the fixture mirror current writers. Either way the shape is unchanged.
- The fixture's `dataset` source declares `goal: integer`. The probe showed a declared integer column listing as `float`, which is already a follow-up candidate. That is fine for a shape seam, but the fixture does not exactly match what the dataset create path yields.
- Tasks 2.1 and design Decision 4 say the comparison is "byte for byte". The spec actually compares parsed JSON, and its doc comment says to run prettier after regenerating. This is enough to catch drift, but the wording in the artifacts is slightly stronger than what the spec does.
- The seam fixture has no `rest_api` item. All variants share the `Vector[InferredFieldResponse]` type, and the live probe covered rest_api.
- `helio-mcp/src/context.test.ts` was already 989 lines before this change, well past the ~400-line split threshold (+14 here).
